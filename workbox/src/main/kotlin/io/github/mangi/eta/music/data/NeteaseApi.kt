package io.github.mangi.eta.music.data

import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 网易云 weapi 加密（与 MusicLake 桌面端 `@suen/music-api` 的 netease/instance/base 完全同源）：
 * 1. AES-128-CBC（presetKey + 固定 IV）加密 JSON，取 Base64；
 * 2. 再用随机 16 位 base62 密钥二次 AES 加密，Base64 作为 params；
 * 3. 该随机密钥倒序补零后 RSA(NoPadding) 输出 hex 作为 encSecKey。
 */
internal object WeApiCrypto {
    private const val PRESET_KEY = "0CoJUm6Qyw8W8jud"
    private const val IV = "0102030405060708"
    private const val BASE62 = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private const val PUBLIC_KEY =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDgtQn2JZ34ZC28NWYpAUd98iZ37BUrX/aKzmFbt7clFSs6sXqHauqKWqdtLkF2KexO40H1YTX8z2lSgBBOAxLsvaklV8k4cBFK9snQXE9/DDaFt6Rr7iVZMldczhC0JNgTz+SHXT6CBHuX3e9SdB1Ua44oncaTWz7OBGLbCiK45wIDAQAB"

    private val random = SecureRandom()

    fun encrypt(payload: String): Pair<String, String> {
        val preset = aes(payload, PRESET_KEY)
        val secretChars = CharArray(16) { BASE62[random.nextInt(62)] }
        val secretKey = String(secretChars)
        val params = aes(preset, secretKey)
        val reversed = secretKey.reversed().toByteArray(Charsets.UTF_8)
        val block = ByteArray(128)
        System.arraycopy(reversed, 0, block, 128 - reversed.size, reversed.size)
        val rsa = Cipher.getInstance("RSA/ECB/NoPadding")
        val key = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(Base64.decode(PUBLIC_KEY, Base64.DEFAULT)))
        rsa.init(Cipher.ENCRYPT_MODE, key)
        val encSecKey = rsa.doFinal(block).joinToString("") { byte ->
            "%02x".format(byte)
        }
        return params to encSecKey
    }

    private fun aes(plain: String, key: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(IV.toByteArray(Charsets.UTF_8)),
        )
        return Base64.encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }
}

/** 歌曲（跨平台统一模型，vendor 恒为 netease，保留字段以兼容 MusicLake 的歌单/导出格式）。 */
data class MusicSong(
    val id: Long,
    val name: String,
    val artist: String,
    val album: String,
    val coverUrl: String,
    val durationMs: Long,
    val vendor: String = "netease",
) {
    val key: String get() = "$vendor:$id"
}

/** 歌单 / 排行榜。 */
data class MusicPlaylist(
    val id: Long,
    val name: String,
    val coverUrl: String,
    val trackCount: Int,
    val playCount: Long = 0,
    val isRank: Boolean = false,
)

/** 一句歌词。 */
data class LyricLine(val timeMs: Long, val text: String)

/**
 * 网易云音乐客户端（MusicLake 能力原生移植）。
 *
 * 覆盖桌面端实际使用的接口：搜索、歌单详情、排行榜、推荐歌单、歌曲直链、歌词。
 */
class NeteaseApi(
    private val client: OkHttpClient = defaultClient(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private var cookie: String = GUEST_COOKIE

    fun updateCookie(value: String?) {
        if (!value.isNullOrBlank()) cookie = value
    }

    suspend fun searchSongs(keyword: String, offset: Int = 0, limit: Int = 30): List<MusicSong> {
        // 桌面端用 cloudsearch，但游客态该接口返回 50000005；先走老搜索接口，再回退 cloudsearch
        val legacyBody = mapOf(
            "s" to keyword,
            "type" to 1,
            "limit" to limit,
            "offset" to offset,
            "csrf_token" to "",
        )
        val cloudBody = mapOf(
            "s" to keyword,
            "type" to 1,
            "limit" to limit,
            "offset" to offset,
            "total" to true,
            "csrf_token" to "",
        )
        val root = post("/weapi/search/get", legacyBody)
            ?: post("/weapi/cloudsearch/get/web", cloudBody)
            ?: return emptyList()
        val songs = root["result"]?.jsonObject?.get("songs") as? JsonArray ?: return emptyList()
        return songs.mapNotNull { it.toSong() }
    }

    suspend fun playlistDetail(id: Long): Pair<MusicPlaylist, List<MusicSong>>? {
        val body = mapOf("id" to id, "n" to 1000, "s" to 8, "csrf_token" to "")
        val root = post("/weapi/v6/playlist/detail", body) ?: return null
        val playlist = root["playlist"]?.jsonObject ?: return null
        val songs = (playlist["tracks"] as? JsonArray)?.mapNotNull { it.toSong() } ?: emptyList()
        val model = MusicPlaylist(
            id = id,
            name = playlist.str("name"),
            coverUrl = playlist.str("coverImgUrl"),
            trackCount = playlist["trackCount"]?.jsonPrimitive?.intOrNull ?: songs.size,
            playCount = playlist["playCount"]?.jsonPrimitive?.longOrNull ?: 0,
        )
        return model to songs
    }

    suspend fun personalizedPlaylists(limit: Int = 12): List<MusicPlaylist> {
        val body = mapOf("limit" to limit, "offset" to 0, "total" to true, "n" to 1000, "csrf_token" to "")
        val root = post("/weapi/personalized/playlist", body) ?: return emptyList()
        val array = root["result"] as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            MusicPlaylist(
                id = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null,
                name = obj.str("name"),
                coverUrl = obj.str("picUrl"),
                trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0,
                playCount = obj["playCount"]?.jsonPrimitive?.longOrNull ?: 0,
            )
        }
    }

    suspend fun topLists(): List<MusicPlaylist> {
        val root = post("/weapi/toplist", emptyMap()) ?: return emptyList()
        val array = root["list"] as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            MusicPlaylist(
                id = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null,
                name = obj.str("name"),
                coverUrl = obj.str("coverImgUrl"),
                trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0,
                playCount = obj["playCount"]?.jsonPrimitive?.longOrNull ?: 0,
                isRank = true,
            )
        }
    }

    /** 歌曲直链；版权/会员受限时返回 null（与桌面端 `cp` 标记语义一致）。 */
    suspend fun songUrl(id: Long, br: Int = 320000): String? {
        val body = mapOf(
            "ids" to "[$id]",
            "br" to br,
            "csrf_token" to "",
            // 桌面端同款：带真实 IP 规避海外区域限制
            "realIP" to "116.25.146.177",
        )
        val root = post("/weapi/song/enhance/player/url", body) ?: return null
        val array = root["data"] as? JsonArray ?: return null
        val first = array.firstOrNull() as? JsonObject ?: return null
        val url = first.str("url")
        return url.ifBlank { null }
    }

    suspend fun lyric(id: Long): List<LyricLine> {
        val body = mapOf("id" to id, "lv" to -1, "kv" to -1, "tv" to -1, "csrf_token" to "")
        val root = post("/weapi/song/lyric", body) ?: return emptyList()
        val raw = root["lrc"]?.jsonObject?.str("lyric").orEmpty()
        return parseLrc(raw)
    }

    private fun post(path: String, payload: Map<String, Any>): JsonObject? {
        val bodyJson = json.encodeToString(
            kotlinx.serialization.json.JsonObject.serializer(),
            buildJson(payload),
        )
        val (params, encSecKey) = WeApiCrypto.encrypt(bodyJson)
        val request = Request.Builder()
            .url("https://music.163.com$path")
            .header("Referer", "https://music.163.com")
            .header("User-Agent", USER_AGENT)
            .header("Cookie", cookie)
            .header("Accept", "*/*")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .post(
                FormBody.Builder()
                    .add("params", params)
                    .add("encSecKey", encSecKey)
                    .build(),
            )
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (text.isBlank()) return@use null
                val root = json.parseToJsonElement(text) as? JsonObject ?: return@use null
                if (root["code"]?.jsonPrimitive?.intOrNull == 200) root else null
            }
        }.getOrNull()
    }

    private fun buildJson(payload: Map<String, Any>): JsonObject =
        JsonObject(payload.mapValues { (_, value) ->
            when (value) {
                is Int -> kotlinx.serialization.json.JsonPrimitive(value)
                is Long -> kotlinx.serialization.json.JsonPrimitive(value)
                is Boolean -> kotlinx.serialization.json.JsonPrimitive(value)
                else -> kotlinx.serialization.json.JsonPrimitive(value.toString())
            }
        })

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

        // 免登录设备 Cookie：与桌面端 completeCookie() 等价的最小集
        private const val GUEST_COOKIE =
            "os=pc; appver=2.10.6; osver=Microsoft-Windows-10-Professional-build-19045-64bit; deviceId=musicLakeAndroid; __csrf="

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        /** 解析 LRC：`[mm:ss.xxx]文本` 或 `[mm:ss:xxx]`（网易云偶有三段式）。 */
        fun parseLrc(raw: String): List<LyricLine> {
            if (raw.isBlank()) return emptyList()
            val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
            return raw.lineSequence().mapNotNull { line ->
                val matches = timeTag.findAll(line).toList()
                if (matches.isEmpty()) return@mapNotNull null
                val text = line.substring(matches.last().range.last + 1).trim()
                matches.map { match ->
                    val minute = match.groupValues[1].toLongOrNull() ?: 0
                    val second = match.groupValues[2].toLongOrNull() ?: 0
                    val fraction = match.groupValues[3].padEnd(3, '0').toLongOrNull() ?: 0
                    LyricLine(minute * 60_000 + second * 1_000 + fraction, text)
                }
            }.flatten().filter { it.text.isNotEmpty() }.sortedBy { it.timeMs }.toList()
        }
    }
}

private fun JsonObject.str(key: String): String =
    this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

private fun kotlinx.serialization.json.JsonElement.toSong(): MusicSong? {
    val obj = this as? JsonObject ?: return null
    val id = obj["id"]?.jsonPrimitive?.longOrNull ?: return null
    val artists = (obj["ar"] as? JsonArray)?.mapNotNull {
        (it as? JsonObject)?.str("name")?.takeIf { name -> name.isNotBlank() }
    }.orEmpty().ifEmpty {
        listOfNotNull((obj["artists"] as? JsonArray)?.firstOrNull()?.jsonObject?.str("name"))
    }
    val album = (obj["al"] as? JsonObject) ?: (obj["album"] as? JsonObject)
    return MusicSong(
        id = id,
        name = obj.str("name"),
        artist = artists.joinToString(" / ").ifBlank { "未知歌手" },
        album = album?.str("name").orEmpty(),
        coverUrl = album?.str("picUrl").orEmpty(),
        durationMs = obj["dt"]?.jsonPrimitive?.longOrNull
            ?: obj["duration"]?.jsonPrimitive?.longOrNull
            ?: 0L,
    )
}
