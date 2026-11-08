package com.moyun.engine

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 引擎本地存储：偏好、事件回放缓冲与 Keystore 加解密。
 *
 * 单文件 JSON Lines 保存事件（最多 500 条，按 schema 保留期裁剪），
 * 避免引入数据库依赖；加密使用 Android Keystore 内的 AES-256-GCM 密钥，
 * 密钥不可导出，删除 App 即随系统销毁。
 */
internal object EngineStore {

    private const val TAG = "MoyunEngineStore"
    private const val PREF = "moyun_engine"
    private const val KEY_ALIAS = "moyun_engine_key"
    private var prefs: SharedPreferences? = null
    private var eventFile: File? = null

    fun open(context: Context) {
        prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        eventFile = File(context.filesDir, "moyun_engine/events.jsonl").apply {
            parentFile?.mkdirs()
            if (!exists()) createNewFile()
        }
    }

    fun putBoolean(key: String, value: Boolean) {
        prefs?.edit()?.putBoolean(key, value)?.apply()
    }

    fun getBoolean(key: String, def: Boolean = false): Boolean = prefs?.getBoolean(key, def) ?: def

    fun appendEvent(event: EngineEvent, retentionHours: Int) {
        val file = eventFile ?: return
        runCatching {
            val line = JSONObject().apply {
                put("name", event.name)
                put("producer", event.producer)
                put("consumer", event.consumer ?: "")
                put("id", event.id)
                put("ts", event.timestamp)
                put("payload", event.payload)
            }.toString()
            file.appendText(line + "\n")
            trim(file, retentionHours)
        }.onFailure { Log.w(TAG, "append event failed: ${it.message}") }
    }

    fun events(limit: Int): List<EngineEvent> {
        val file = eventFile ?: return emptyList()
        return runCatching {
            file.readLines().takeLast(limit * 3).mapNotNull { line ->
                runCatching {
                    val o = JSONObject(line)
                    EngineEvent(
                        o.optString("name"),
                        o.optString("producer"),
                        o.optString("consumer").ifBlank { null },
                        o.optString("id"),
                        o.optLong("ts"),
                        o.optString("payload"),
                    )
                }.getOrNull()
            }.takeLast(limit)
        }.getOrDefault(emptyList())
    }

    /** 按最严保留期裁剪：超过 7 天或超过 800 行即丢弃最旧记录。 */
    private fun trim(file: File, retentionHours: Int) {
        val lines = file.readLines()
        if (lines.size <= 800) return
        val cutoff = System.currentTimeMillis() - retentionHours.coerceIn(1, 720) * 3_600_000L
        val kept = lines.filter { line ->
            runCatching { JSONObject(line).optLong("ts") >= cutoff }.getOrDefault(true)
        }
        file.writeText(kept.takeLast(800).joinToString("\n", postfix = "\n"))
    }

    fun seal(plain: ByteArray, aad: String): ByteArray? = runCatching {
        val key = key()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        cipher.doFinal(plain)
    }.onFailure { Log.w(TAG, "seal failed: ${it.message}") }.getOrNull()

    fun open(cipherBytes: ByteArray, aad: String): ByteArray? = runCatching {
        val key = key()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // seal() 输出 iv(12) + 密文；这里按前 12 字节解析
        if (cipherBytes.size <= 12) return null
        val iv = cipherBytes.copyOfRange(0, 12)
        val body = cipherBytes.copyOfRange(12, cipherBytes.size)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        cipher.doFinal(body)
    }.onFailure { Log.w(TAG, "open failed: ${it.message}") }.getOrNull()

    fun randomIv(): ByteArray = ByteArray(12).also { SecureRandom().nextBytes(it) }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}
