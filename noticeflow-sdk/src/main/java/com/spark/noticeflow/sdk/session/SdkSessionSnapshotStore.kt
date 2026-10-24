package com.spark.noticeflow.sdk.session

import com.spark.noticeflow.sdk.util.SdkJson

/**
 * 会话快照存储：把活跃会话的元数据序列化为 JSON 字符串（内存/磁盘），
 * 支持：导出诊断快照、进程重建后的会话恢复（通知关闭后重建岛）。
 *
 * 数据格式（SdkJson 编码的 Map）：
 * ```
 * {"sessions":[{"sessionId":"...","hostSessionId":"...","title":"...","createdAtMillis":...,"updatedAtMillis":...}]}
 * ```
 */
class SdkSessionSnapshotStore {

    /** 编码一个会话摘要为 JSON 对象（Map）。 */
    fun encodeSummary(summary: SdkSessionPool.SessionSummary): Map<String, Any?> = linkedMapOf(
        "sessionId" to summary.sessionId,
        "hostSessionId" to summary.hostSessionId,
        "title" to summary.title,
        "createdAtMillis" to summary.createdAtMillis,
        "updatedAtMillis" to summary.updatedAtMillis,
        "callCount" to summary.callCount,
    )

    /** 编码整个会话池为 JSON 字符串。 */
    fun encodePool(pool: SdkSessionPool): String {
        val sessions = pool.snapshot().map { encodeSummary(it) }
        return SdkJson.encode(linkedMapOf("sessions" to sessions))
    }

    /** 解码 JSON 字符串为会话摘要列表（容错：坏数据返回空列表）。 */
    fun decodeSessions(json: String): List<SdkSessionPool.SessionSummary> {
        val root = runCatching { SdkJson.decode(json) as? Map<*, *> }.getOrNull() ?: return emptyList()
        val sessions = root["sessions"] as? List<*> ?: return emptyList()
        val result = ArrayList<SdkSessionPool.SessionSummary>(sessions.size)
        for (item in sessions) {
            val map = item as? Map<*, *> ?: continue
            result.add(
                SdkSessionPool.SessionSummary(
                    sessionId = SdkJson.asString(map["sessionId"]),
                    hostSessionId = SdkJson.asString(map["hostSessionId"]),
                    title = SdkJson.asString(map["title"]),
                    createdAtMillis = SdkJson.asLong(map["createdAtMillis"]),
                    updatedAtMillis = SdkJson.asLong(map["updatedAtMillis"]),
                    callCount = SdkJson.asInt(map["callCount"]),
                ),
            )
        }
        return result
    }

    /** 把解码结果写回会话池（进程重建恢复用）。 */
    fun restoreInto(pool: SdkSessionPool, json: String) {
        decodeSessions(json).forEach { pool.put(it) }
    }
}
