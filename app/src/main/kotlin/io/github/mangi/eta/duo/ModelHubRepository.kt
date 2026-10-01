package io.github.mangi.eta.duo

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Eta Duo · 开源模型站检索仓库。
 *
 * 当前接入 Hugging Face Hub 公共 API（无需鉴权即可检索与下载公共模型）：
 * - 检索：GET https://huggingface.co/api/models?search=...&limit=...
 * - 文件：GET https://huggingface.co/api/models/{repoId}
 * - 下载：GET https://huggingface.co/{repoId}/resolve/main/{filename}（支持 Range 续传）
 *
 * ModelScope API 形态不同（私有鉴权 + 分页结构复杂），暂以 Hugging Face 为主源，
 * 下载链路对任意直链 URL 通用，用户也可手动粘贴模型文件直链下载。
 */
class ModelHubRepository(
    private val client: OkHttpClient = defaultClient(),
) {

    data class ModelItem(
        val repoId: String,
        val author: String,
        val name: String,
        val downloads: Long,
        val likes: Int,
        val tags: List<String>,
        val pipeline: String?,
        val lastModified: String,
    )

    data class ModelFile(
        val path: String,
        val size: Long,
        val isLfs: Boolean,
    )

    suspend fun search(query: String, limit: Int = 40): List<ModelItem> = withIO {
        val url = "https://huggingface.co/api/models?search=" +
            query.trim().ifBlank { "llama" }.encodePath() +
            "&limit=$limit&full=false&sort=downloads"
        val json = httpGet(url) ?: return@withIO emptyList()
        val arr = JSONArray(json)
        val out = ArrayList<ModelItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            val (author, name) = id.split("/", limit = 2).let {
                (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "")
            }
            out += ModelItem(
                repoId = id,
                author = author,
                name = name,
                downloads = o.optLong("downloads", 0),
                likes = o.optInt("likes", 0),
                tags = o.optJSONArray("tags")?.toStringList().orEmpty(),
                pipeline = o.optJSONObject("pipeline_tag")?.optString("tag") ?: o.optString("pipeline_tag").takeIf { it.isNotBlank() },
                lastModified = o.optString("lastModified"),
            )
        }
        out.sortedByDescending { it.downloads }
    }

    suspend fun listFiles(repoId: String): List<ModelFile> = withIO {
        val json = httpGet("https://huggingface.co/api/models/${repoId.encodePath()}") ?: return@withIO emptyList()
        val siblings = JSONObject(json).optJSONArray("siblings") ?: return@withIO emptyList()
        val out = ArrayList<ModelFile>(siblings.length())
        for (i in 0 until siblings.length()) {
            val f = siblings.optJSONObject(i) ?: continue
            val path = f.optString("rfilename") ?: f.optString("path")
            if (path.isBlank()) continue
            out += ModelFile(
                path = path,
                size = f.optLong("size", 0),
                isLfs = f.optBoolean("isLfs", false) || f.optBoolean("isLFS", false),
            )
        }
        out
    }

    /** 构造可直接下载的 resolve URL */
    fun resolveUrl(repoId: String, filePath: String): String =
        "https://huggingface.co/${repoId}/${RESOLVE_PATH}/${filePath.encodePath()}"

    private fun JSONArray.toStringList(): List<String> = buildList {
        for (i in 0 until length()) add(optString(i))
    }

    private fun String.encodePath(): String =
        split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8") }

    private fun httpGet(url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", "EtaDuo/0.0.1").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string()
        }
    }.getOrNull()

    companion object {
        const val RESOLVE_PATH = "resolve/main"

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

