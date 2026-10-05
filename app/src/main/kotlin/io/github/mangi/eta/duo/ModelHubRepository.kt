package io.github.mangi.eta.duo

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import io.github.mangi.eta.BuildConfig
import java.util.concurrent.TimeUnit

/**
 * Eta Duo · 多源开源模型检索仓库（v0.0.2）。
 *
 * 数据源与回退策略：
 * - HUGGINGFACE：huggingface.co 不可达时自动回退 hf-mirror.com（国内镜像）；
 * - MODELSCOPE：PUT /api/v1/dolphin/models 搜索 + repo/files 文件列表（国内直连）；
 * - OLLAMA：ollama.com/library 检索 + registry.ollama.ai manifest 解析出模型 blob 直链；
 * - GITEE_AI：ai.gitee.com OpenAI 兼容模型目录（在线 MaaS，标注不可下载）；
 * - MOYUN：墨云自有模型库（Xie-2010/MoYun-AI-Models 与 -v2 的 models.json 索引，含直链）。
 *
 * 下载链路对任意直链 URL 通用（Range 续传由 ModelDownloadManager 负责）。
 */
class ModelHubRepository(
    private val client: OkHttpClient = defaultClient(),
) {

    enum class ModelSource(val label: String, val downloadable: Boolean) {
        HUGGINGFACE("Hugging Face", true),
        MODELSCOPE("ModelScope 魔搭", true),
        OLLAMA("Ollama Library", true),
        GITEE_AI("Gitee AI 工具模型", false),
        MOYUN("墨云模型库", true),
    }

    data class ModelItem(
        val repoId: String,
        val author: String,
        val name: String,
        val downloads: Long,
        val likes: Int,
        val tags: List<String>,
        val pipeline: String?,
        val lastModified: String,
        val sizeMb: Long = 0L,
        val directUrl: String? = null,
        val note: String = "",
    )

    data class ModelFile(
        val path: String,
        val size: Long,
        val isLfs: Boolean,
    )

    // ── 检索 ────────────────────────────────────────────────────────────────

    suspend fun search(source: ModelSource, query: String, limit: Int = 40): List<ModelItem> = withIO {
        val q = query.trim().ifBlank { "llama" }
        when (source) {
            ModelSource.HUGGINGFACE -> searchHf(q, limit)
            ModelSource.MODELSCOPE -> searchModelScope(q, limit)
            ModelSource.OLLAMA -> searchOllama(q, limit)
            ModelSource.GITEE_AI -> listGiteeAi(q)
            ModelSource.MOYUN -> searchMoyun(q)
        }
    }

    // ── Hugging Face（镜像 → 主站自动回退）───────────────────────────────────

    private suspend fun searchHf(query: String, limit: Int): List<ModelItem> {
        for (host in HF_HOSTS) {
            val url = "$host/api/models?search=${query.encodePath()}&limit=$limit&full=false&sort=downloads"
            val json = httpGet(url) ?: continue
            val arr = runCatching { JSONArray(json) }.getOrNull() ?: continue
            val out = ArrayList<ModelItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                // 门控仓库（gated = "auto"/"manual"）需登录授权，匿名下载必 403，
                // 直接从结果中过滤，避免「能搜到却永远下不动」（如 meta-llama 系列）。
                val gated = when (val g = o.opt("gated")) {
                    null, JSONObject.NULL, false -> false
                    else -> true
                }
                if (gated) continue
                val (author, name) = id.split("/", limit = 2).let {
                    (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "")
                }
                out += ModelItem(
                    repoId = id,
                    author = author,
                    name = name,
                    downloads = o.optLong("downloads", 0),
                    likes = o.optInt("likes", 0),
                    tags = o.optJSONArray("tags").toStringList(),
                    pipeline = o.optString("pipeline_tag").takeIf { it.isNotBlank() },
                    lastModified = o.optString("lastModified"),
                )
            }
            return out.sortedByDescending { it.downloads }
        }
        return emptyList()
    }

    private suspend fun listHfFiles(repoId: String): List<ModelFile> {
        for (host in HF_HOSTS) {
            // blobs=true 使 siblings 携带 size / lfs 信息
            val json = httpGet("$host/api/models/${repoId.encodePath()}?blobs=true") ?: continue
            val obj = runCatching { JSONObject(json) }.getOrNull() ?: continue
            val siblings = obj.optJSONArray("siblings") ?: continue
            val out = ArrayList<ModelFile>(siblings.length())
            for (i in 0 until siblings.length()) {
                val f = siblings.optJSONObject(i) ?: continue
                val path = f.optString("rfilename").ifBlank { f.optString("path") }
                if (path.isBlank()) continue
                val lfsObj = f.optJSONObject("lfs")
                out += ModelFile(
                    path = path,
                    size = lfsObj?.optLong("size", 0) ?: f.optLong("size", 0),
                    isLfs = lfsObj != null || f.optBoolean("isLfs", false),
                )
            }
            return out
        }
        return emptyList()
    }

    private fun resolveHfUrl(repoId: String, filePath: String): String =
        "${hfHost()}/${repoId}/${RESOLVE_PATH}/${filePath.encodePath()}"

    /** 当前可用的 HF 主机：优先镜像（国内可达），失败回退主站 */
    private fun hfHost(): String = if (hfMirrorReachable) HF_MIRROR else HF_MAIN

    // ── ModelScope 魔搭 ─────────────────────────────────────────────────────

    private suspend fun searchModelScope(query: String, limit: Int): List<ModelItem> {
        val body = JSONObject()
            .put("Name", query)
            .put("PageSize", limit)
            .put("PageNumber", 1)
            .toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val json = httpGet(
            "https://modelscope.cn/api/v1/dolphin/models",
            method = "PUT",
            body = body,
        ) ?: return emptyList()
        val models = runCatching {
            JSONObject(json).optJSONObject("Data")
                ?.optJSONObject("Model")?.optJSONArray("Models")
        }.getOrNull() ?: return emptyList()
        val out = ArrayList<ModelItem>(models.length())
        for (i in 0 until models.length()) {
            val o = models.optJSONObject(i) ?: continue
            val path = o.optString("Path").ifBlank { o.optString("Name") }
            if (path.isBlank()) continue
            val (author, name) = path.split("/", limit = 2).let {
                (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: path)
            }
            out += ModelItem(
                repoId = path,
                author = author,
                name = name,
                downloads = o.optLong("Downloads", 0),
                likes = o.optInt("Star", 0) + o.optInt("Stars", 0),
                tags = o.optJSONArray("Tags").toStringList(),
                pipeline = o.optJSONArray("Pipelines")?.optString(0),
                lastModified = o.optString("LastModifiedTime"),
            )
        }
        return out
    }

    private suspend fun listModelScopeFiles(repoId: String): List<ModelFile> {
        val json = httpGet(
            "https://modelscope.cn/api/v1/models/${repoId.encodePath()}/repo/files?Revision=master&Root="
        ) ?: return emptyList()
        val files = runCatching {
            JSONObject(json).optJSONObject("Data")?.optJSONArray("Files")
        }.getOrNull() ?: return emptyList()
        val out = ArrayList<ModelFile>(files.length())
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val path = f.optString("Path").ifBlank { f.optString("Name") }
            if (path.isBlank()) continue
            out += ModelFile(
                path = path,
                size = f.optLong("Size", 0),
                isLfs = f.optBoolean("IsLFS", false),
            )
        }
        return out
    }

    private fun resolveModelScopeUrl(repoId: String, filePath: String): String =
        "https://modelscope.cn/models/${repoId}/resolve/master/${filePath.encodePath()}"

    // ── Ollama Library ──────────────────────────────────────────────────────

    private suspend fun searchOllama(query: String, limit: Int): List<ModelItem> {
        val html = httpGet("https://ollama.com/library?q=${query.encodePath()}") ?: return emptyList()
        val seen = LinkedHashSet<String>()
        LINK_PATTERN.findAll(html).forEach { m ->
            if (seen.size < limit) seen.add(m.groupValues[1])
        }
        return seen.map { name ->
            ModelItem(
                repoId = name,
                author = "ollama",
                name = name,
                downloads = 0,
                likes = 0,
                tags = listOf("gguf"),
                pipeline = "Ollama 模型",
                lastModified = "",
                note = "经 Ollama Registry 下载模型层",
            )
        }
    }

    /** Ollama：解析 registry manifest，列出 model 层 */
    private suspend fun listOllamaFiles(modelName: String, tag: String = "latest"): List<ModelFile> {
        val manifest = httpGet("https://registry.ollama.ai/v2/library/${modelName.encodePath()}/manifests/$tag")
            ?: return emptyList()
        val layers = runCatching {
            JSONObject(manifest).optJSONArray("layers")
        }.getOrNull() ?: return emptyList()
        val out = ArrayList<ModelFile>()
        for (i in 0 until layers.length()) {
            val l = layers.optJSONObject(i) ?: continue
            if (l.optString("mediaType") != "application/vnd.ollama.image.model") continue
            out += ModelFile(
                path = "$modelName:$tag",
                size = l.optLong("size", 0),
                isLfs = false,
            )
        }
        return out
    }

    /** Ollama：模型层 blob 直链（取最大的 model 层 gguf 权重） */
    private suspend fun resolveOllamaUrl(modelName: String, tag: String = "latest"): String? {
        val manifest = httpGet("https://registry.ollama.ai/v2/library/${modelName.encodePath()}/manifests/$tag")
            ?: return null
        val layers = runCatching {
            JSONObject(manifest).optJSONArray("layers")
        }.getOrNull() ?: return null
        var best: JSONObject? = null
        for (i in 0 until layers.length()) {
            val l = layers.optJSONObject(i) ?: continue
            if (l.optString("mediaType") != "application/vnd.ollama.image.model") continue
            if (best == null || l.optLong("size", 0) > best.optLong("size", 0)) best = l
        }
        val digest = best?.optString("digest")?.takeIf { it.isNotBlank() } ?: return null
        return "https://registry.ollama.ai/v2/library/${modelName.encodePath()}/blobs/$digest"
    }

    // ── Gitee AI（在线 MaaS 目录，仅检索展示）────────────────────────────────

    private suspend fun listGiteeAi(query: String): List<ModelItem> {
        val json = httpGet("https://ai.gitee.com/api/v1/models") ?: return emptyList()
        val data = runCatching {
            JSONObject(json).optJSONArray("data")
        }.getOrNull() ?: return emptyList()
        val q = query.lowercase()
        val out = ArrayList<ModelItem>()
        for (i in 0 until data.length()) {
            val o = data.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            if (q != "llama" && !id.lowercase().contains(q)) continue
            out += ModelItem(
                repoId = id,
                author = "gitee-ai",
                name = id,
                downloads = 0,
                likes = 0,
                tags = listOf("MaaS", "在线"),
                pipeline = "云端 API 模型",
                lastModified = "",
                note = "在线服务模型，请在网页直聊/工具中使用",
            )
        }
        return out
    }

    // ── 墨云模型库（Xie-2010/MoYun-AI-Models 与 v2）──────────────────────────

    private suspend fun searchMoyun(query: String): List<ModelItem> {
        val q = query.lowercase().takeIf { it != "llama" } ?: ""
        val out = ArrayList<ModelItem>()
        for (repo in MOYUN_REPOS) {
            val json = httpGet("https://gitee.com/${repo}/raw/master/models.json") ?: continue
            val models = runCatching {
                JSONObject(json).optJSONArray("models")
            }.getOrNull() ?: continue
            for (i in 0 until models.length()) {
                val m = models.optJSONObject(i) ?: continue
                val id = m.optString("id")
                if (id.isBlank()) continue
                if (q.isNotBlank() &&
                    !id.lowercase().contains(q) &&
                    !m.optString("name").lowercase().contains(q)
                ) continue
                out += ModelItem(
                    repoId = "${repo}/${m.optString("id")}",
                    author = "Xie-2010",
                    name = m.optString("name").ifBlank { id },
                    downloads = 0,
                    likes = 0,
                    tags = listOfNotNull(
                        m.optString("type").takeIf { it.isNotBlank() },
                        m.optString("category").takeIf { it.isNotBlank() },
                    ),
                    pipeline = m.optString("desc").takeIf { it.isNotBlank() },
                    lastModified = m.optString("updated"),
                    sizeMb = m.optLong("sizeMb", 0),
                    directUrl = m.optString("modelUrl").takeIf { it.isNotBlank() },
                    note = "墨云模型库（备用补充源）",
                )
            }
        }
        return out
    }

    // ── 统一入口 ─────────────────────────────────────────────────────────────

    suspend fun listFiles(source: ModelSource, repoId: String): List<ModelFile> = withIO {
        when (source) {
            ModelSource.HUGGINGFACE -> listHfFiles(repoId)
            ModelSource.MODELSCOPE -> listModelScopeFiles(repoId)
            ModelSource.OLLAMA -> listOllamaFiles(repoId)
            ModelSource.GITEE_AI -> emptyList()
            ModelSource.MOYUN -> emptyList() // MoYun 走 directUrl，无需文件列表
        }
    }

    /** 解析可下载直链；null 表示该源不支持直接下载 */
    suspend fun resolveUrl(source: ModelSource, repoId: String, filePath: String): String? = withIO {
        when (source) {
            ModelSource.HUGGINGFACE -> resolveHfUrl(repoId, filePath)
            ModelSource.MODELSCOPE -> resolveModelScopeUrl(repoId, filePath)
            ModelSource.OLLAMA -> resolveOllamaUrl(repoId)
            ModelSource.GITEE_AI -> null
            ModelSource.MOYUN -> {
                // repoId 形如 "Xie-2010/MoYun-AI-Models/qwen1.5-0.5b"
                val parts = repoId.split("/")
                if (parts.size >= 3) {
                    "https://gitee.com/${parts[0]}/${parts[1]}/raw/master/${parts.drop(2).joinToString("/")}"
                } else null
            }
        }
    }

    // ── 基础设施 ─────────────────────────────────────────────────────────────

    private fun JSONArray?.toStringList(): List<String> = buildList {
        this@toStringList?.let { arr -> for (i in 0 until arr.length()) add(arr.optString(i)) }
    }.filter { it.isNotBlank() }

    private fun String.encodePath(): String =
        split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8") }

    private fun httpGet(url: String, method: String = "GET", body: okhttp3.RequestBody? = null): String? =
        runCatching {
            val builder = Request.Builder().url(url)
                .header("User-Agent", "EtaDuo/${BuildConfig.VERSION_NAME}")
            when (method) {
                "PUT" -> builder.put(body!!)
                else -> builder.get()
            }
            client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string()
            }
        }.getOrNull()

    companion object {
        const val RESOLVE_PATH = "resolve/main"
        const val HF_MAIN = "https://huggingface.co"
        const val HF_MIRROR = "https://hf-mirror.com"
        val HF_HOSTS = listOf(HF_MIRROR, HF_MAIN) // 国内优先镜像，自动回退主站

        val MOYUN_REPOS = listOf(
            "Xie-2010/MoYun-AI-Models",
            "Xie-2010/MoYun-AI-Models-v2",
        )

        private val LINK_PATTERN = Regex("""href="/library/([a-z0-9][a-z0-9.\-_]{0,60})"""")

        /** 启动时探测镜像可达性（IO 线程调用一次即可） */
        @Volatile
        var hfMirrorReachable: Boolean = true
            private set

        suspend fun probeMirror(client: OkHttpClient = defaultClient()) = withIO {
            hfMirrorReachable = runCatching {
                client.newCall(
                    Request.Builder().url("$HF_MIRROR/api/models?limit=1").head().build()
                ).execute().use { it.isSuccessful }
            }.getOrDefault(false) || runCatching {
                client.newCall(
                    Request.Builder().url("$HF_MAIN/api/models?limit=1").head().build()
                ).execute().use { it.isSuccessful }
            }.getOrDefault(false)
        }

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}

/** 简易 IO 上下文适配（不引入新依赖，复用现有协程） */
private suspend fun <T> withIO(block: suspend () -> T): T =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }
