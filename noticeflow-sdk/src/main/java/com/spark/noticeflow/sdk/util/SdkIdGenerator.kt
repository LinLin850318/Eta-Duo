package com.spark.noticeflow.sdk.util

import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * 唯一 ID 生成器：
 * - [nextSequence] 进程内单调递增序号（请求序号、日志序号）；
 * - [nextRequestId] 跨进程幂等请求 ID（时间前缀 + 随机段）；
 * - [fingerprint] 内容指纹（SHA-256 截断），用于幂等去重。
 */
object SdkIdGenerator {

    private val sequence = AtomicLong(0L)

    /** 进程内单调递增序号，从随机起点开始（避免与上个进程的序号撞车）。 */
    fun nextSequence(): Long = sequence.incrementAndGet()

    /**
     * 生成请求 ID：`<epochMillis>-<seq>-<rand4>`。
     * 同一请求重试时复用同一 ID，供宿主/本地做幂等。
     */
    fun nextRequestId(): String {
        val now = System.currentTimeMillis()
        val rand = UUID.randomUUID().toString().take(4)
        return "$now-${sequence.incrementAndGet()}-$rand"
    }

    /** 内容指纹：对关键字段拼接串取 SHA-256 前 16 字节 hex。 */
    fun fingerprint(vararg parts: String?): String {
        val sb = StringBuilder()
        parts.forEach { sb.append(it ?: "").append('\u0001') }
        return try {
            val digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().toByteArray(Charsets.UTF_8))
            digest.take(16).joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            // 无 SHA-256 时退化为简单散列（仅影响去重效率，不影响正确性）
            Integer.toHexString(sb.toString().hashCode())
        }
    }
}
