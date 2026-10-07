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
 * Eta Duo · 多源开源模型检索仓库（v0.1.9）。
 *
 * 数据源与回退策略：
 * - HUGGINGFACE：huggingface.co 不可达时自动回退 hf-mirror.com（国内镜像）；
 * - MODELSCOPE：PUT /api/v1/dolphin/models 搜索 + repo/files 文件列表（国内直连）；
 *   注意：dolphin 返回的 `Path` 仅含组织名、`Id` 为数字，真实仓库路径 = `Path/Name`，
 *   旧代码误用 `Path` 当 repoId 导致文件列表 404 → “未发现可下载模型文件”，现已修正；
 * - OLLAMA：ollama.com/library 已改为客户端渲染 SPA，HTML 正则抓取必然为空，
 *   改为内置精选模型目录 + registry.ollama.ai manifest 解析真实大小与 GGUF blob 直链；
 * - GITEE_AI：ai.gitee.com OpenAI 兼容模型目录（在线 MaaS，平台不提供权重下载 API，标注不可下载）；
 * - MOYUN：墨云模型库（Xie-2010 两个公开仓库 MoYun-AI-Models / -v2 的 models.json 索引）。
 *   模型以低于 10MB 一卷分卷存放（model_int8.onnx.part00 … partNN），下载时按序拼接还原为单文件，
 *   并一并拉取 tokenizer.json（存为 `{mergedName}.tokenizer.json` 供 ONNX 后端复用）。
 *
 * 下载链路对任意直链 URL 通用（Range 续传由 ModelDownloadManager 负责）；MoYun 分卷由
 * [moyunChunkUrls] 给出有序直链列表，[ModelDownloadManager.enqueueChunks] 负责拼接落库。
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
        /** MoYun 分卷数：0/1 = 单文件，>1 = 需按序拼接 N 卷 */
        val chunks: Int = 0,
        /** MoYun 分词器直链（合并模型后一并下载，命名 {mergedName}.tokenizer.json） */
        val tokenizerUrl: String? = null,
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
            // dolphin 返回：Path 仅含组织名（如 "Qwen"），Id 为数字，真实仓库路径 = Path/Name。
            // 旧代码误用 Path 当 repoId → 文件列表 404 → “未发现可下载模型文件”。
            val org = o.optString("Path").ifBlank { "" }
            val nameField = o.optString("Name").ifBlank { o.optString("Id") }
            val repoPath = if (org.isNotBlank() && !org.contains("/")) {
                "$org/$nameField"
            } else {
                org.ifBlank { nameField }
            }
            if (repoPath.isBlank()) continue
            val (author, name) = repoPath.split("/", limit = 2).let {
                (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: repoPath)
            }
            out += ModelItem(
                repoId = repoPath,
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

    // ── Ollama Library（精选目录 + registry manifest 解析）────────────────────

    /**
     * ollama.com/library 已为客户端渲染 SPA，初始 HTML 不再含模型链接，
     * 正则抓取必然返回空 → “无模型”。改为内置精选目录（覆盖主流模型家族），
     * 下载时经 registry.ollama.ai manifest 解析真实大小与 GGUF blob 直链。
     */
    private suspend fun searchOllama(query: String, limit: Int): List<ModelItem> {
        val q = query.lowercase().takeIf { it != "llama" } ?: ""
        return OLLAMA_CATALOG.filter { q.isBlank() || it.contains(q) }
            .take(limit)
            .map { name ->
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
                note = "在线服务模型，请在网页直聊/工具中使用（平台不提供权重下载）",
            )
        }
        return out
    }

    // ── 墨云模型库（Xie-2010/MoYun-AI-Models 与 v2，分卷存放）────────────────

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
                val chunks = m.optInt("chunkCount", 0)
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
                    tokenizerUrl = m.optString("tokenizerUrl").takeIf { it.isNotBlank() },
                    chunks = chunks,
                    note = if (chunks > 1) {
                        "墨云模型库（分卷模型，自动合并 $chunks 卷）"
                    } else {
                        "墨云模型库"
                    },
                )
            }
        }
        return out
    }

    /**
     * 列出墨云某模型仓库的分卷文件（含合并所需的 .partNN 分卷；若目录 API 不可用则返回空）。
     * 真实分卷名从 Gitee 目录 API 读取，避免零填充位数猜测。
     */
    private suspend fun listMoyunChunks(repoId: String): List<ModelFile> {
        val parts = repoId.split("/")
        if (parts.size < 3) return emptyList()
        val repo = "${parts[0]}/${parts[1]}"
        val modelDir = parts.drop(2).joinToString("/")
        val json = httpGet("https://gitee.com/api/v5/repos/$repo/contents/$modelDir") ?: return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<ModelFile>()
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            val name = f.optString("Name").ifBlank { f.optString("Path") }
            if (name.isBlank()) continue
            // 仅保留权重分卷与模型主文件，过滤 tokenizer.json / 说明等
            val lower = name.lowercase()
            val isWeight = lower.endsWith(".onnx") || lower.endsWith(".gguf") || lower.endsWith(".safetensors") ||
                lower.contains(".part")
            if (!isWeight) continue
            out += ModelFile(
                path = name,
                size = f.optLong("Size", 0),
                isLfs = false,
            )
        }
        return out.sortedBy { it.path }
    }

    /**
     * 给出墨云分卷模型的有序直链列表（供 [ModelDownloadManager.enqueueChunks] 顺序下载拼接）。
     * 优先用目录 API 取真实分卷文件名 + download_url；失败则回退为零填充猜测。
     */
    fun moyunChunkUrls(item: ModelItem): List<String> {
        val base = item.directUrl ?: return emptyList()
        val parts = item.repoId.split("/")
        if (parts.size < 3) return emptyList()
        val repo = "${parts[0]}/${parts[1]}"
        val modelDir = parts.drop(2).joinToString("/")
        val baseName = base.substringAfterLast('/')
        val listing = runCatching {
            JSONArray(httpGet("https://gitee.com/api/v5/repos/$repo/contents/$modelDir") ?: "")
        }.getOrNull()
        if (listing != null) {
            val urls = ArrayList<String>()
            for (i in 0 until listing.length()) {
                val f = listing.optJSONObject(i) ?: continue
                val n = f.optString("Name").ifBlank { f.optString("Path") }
                // 匹配 baseName.part00 / baseName.part001 等分卷命名
                if (n.startsWith("$baseName.part") && n.length > baseName.length + 5) {
                    f.optString("download_url").takeIf { it.isNotBlank() }?.let { urls.add(it) }
                }
            }
            if (urls.isNotEmpty()) return urls.sortedBy { it }
        }
        // 回退：零填充 .part00 .. part{chunks-1}
        val dir = base.substringBeforeLast('/')
        val count = if (item.chunks > 1) item.chunks else 1
        return (0 until count).map { i -> "$dir/$baseName.part${String.format("%02d", i)}" }
    }

    // ── 统一入口 ─────────────────────────────────────────────────────────────

    suspend fun listFiles(source: ModelSource, repoId: String): List<ModelFile> = withIO {
        when (source) {
            ModelSource.HUGGINGFACE -> listHfFiles(repoId)
            ModelSource.MODELSCOPE -> listModelScopeFiles(repoId)
            ModelSource.OLLAMA -> listOllamaFiles(repoId)
            ModelSource.GITEE_AI -> emptyList()
            ModelSource.MOYUN -> listMoyunChunks(repoId)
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
                // 单文件回退：repoId 形如 "Xie-2010/MoYun-AI-Models/qwen1.5-0.5b"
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

        /**
         * Ollama Library 精选目录（主流模型家族）。
         * ollama.com/library 已客户端渲染，无法抓 HTML；registry manifest 仍能解析真实权重直链。
         */
        val OLLAMA_CATALOG = listOf(
            "llama3.2", "llama3.2-vision", "llama3.1", "llama3.1-text", "llama3", "llama2",
            "llama3.2:1b", "llama3.2:3b", "llama3.1:8b", "llama3.1:70b", "llama3:8b", "llama3:70b",
            "qwen2.5", "qwen2.5:0.5b", "qwen2.5:1.5b", "qwen2.5:3b", "qwen2.5:7b", "qwen2.5:14b",
            "qwen2.5:32b", "qwen2.5:72b", "qwen2.5-coder", "qwen2.5-coder:0.5b", "qwen2.5-coder:1.5b",
            "qwen2.5-coder:3b", "qwen2.5-coder:7b", "qwen2.5-coder:14b", "qwen2.5-coder:32b",
            "qwen2.5-math", "qwen2.5-vl", "qwen2", "qwen2:0.5b", "qwen2:1.5b", "qwen2:7b", "qwen2:72b",
            "qwen3", "qwen3:0.6b", "qwen3:1.7b", "qwen3:4b", "qwen3:8b", "qwen3:14b", "qwen3:32b",
            "qwen3:30b-a3b", "qwen3:235b-a22b", "qwen3-coder", "qwen2.5vl", "qwq", "qwq:32b",
            "gemma2", "gemma2:2b", "gemma2:9b", "gemma2:27b", "gemma", "gemma:2b", "gemma:7b",
            "gemma3", "gemma3:1b", "gemma3:4b", "gemma3:12b", "gemma3:27b",
            "mistral", "mistral:7b", "mistral-small", "mistral-nemo", "mixtral", "mixtral:8x7b",
            "mixtral:8x22b", "open-mixtral-8x7b", "open-mistral-7b",
            "deepseek-r1", "deepseek-r1:1.5b", "deepseek-r1:7b", "deepseek-r1:8b", "deepseek-r1:14b",
            "deepseek-r1:32b", "deepseek-r1:70b", "deepseek-r1:671b", "deepseek-v2", "deepseek-v2:16b",
            "deepseek-v2:236b", "deepseek-coder", "deepseek-coder:1.3b", "deepseek-coder:6.7b",
            "deepseek-llm", "deepseek-llm:7b",
            "phi3", "phi3:mini", "phi3:medium", "phi3.5", "phi4", "phi4:14b", "phi",
            "codellama", "codellama:7b", "codellama:13b", "codellama:34b", "codegemma", "codegeex4",
            "dolphin-mistral", "dolphin-llama3", "dolphin-mixtral", "dolphin-phi",
            "llava", "llava:7b", "llava:13b", "bakllava", "moondream", "moondream2",
            "neural-chat", "neural-chat:7b", "starling-lm", "openchat", "openchat:7b",
            "zephyr", "zephyr:7b", "wizard-vicuna-uncensored", "wizard-math", "wizard-coder",
            "smollm", "smollm:135m", "smollm:360m", "smollm:1.7b", "smollm2", "smollm2:135m",
            "smollm2:360m", "smollm2:1.7b",
            "tinyllama", "tinyllama:1.1b", "stablelm2", "stablelm-zephyr", "orca-mini", "orca2",
            "wizardlm2", "wizardlm2:7b", "wizardlm2:8x22b", "dolphin", "dolphin3", "llama3-groq-tool-use",
            "command-r", "command-r:35b", "command-r-plus", "aya", "aya:8b", "aya:23b",
            "falcon", "falcon:7b", "falcon:40b", "falcon2", "falcon3",
            "solar", "solar:10.7b", "solar-pro", "exaone", "exaone:8b", "exaone-deep",
            "yi", "yi:6b", "yi:34b", "yi1.5", "glm4", "glm4:9b", "glm4:32b", "glmate",
            "vicuna", "vicuna:7b", "vicuna:13b", "wizard-vicuna", "nous-hermes2", "nous-hermes3",
            "wizardcoder", "sqlcoder", "defog-sqlcoder", "deepseek-coder-v2", "deepcoder",
            "reflection", "reflection:70b", "mamba-codestral", "codestral", "codestral:22b",
            "bge-m3", "nomic-embed-text", "mxbai-embed-large", "snowflake-arctic-embed",
            "reader-lm", "olmo", "olmo2", "granite", "granite3", "granite-code",
        )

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
