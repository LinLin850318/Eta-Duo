package com.spark.noticeflow.sdk.session

/**
 * 会话生命周期状态机：把会话生命周期建模为
 * CREATED → ACTIVE ⇄ UPDATED → EXPIRED/CLOSED，并记录状态迁移历史。
 *
 * 用途：
 * - 会话池管理（[SdkSessionPool] 只存元数据，本状态机管生命周期）；
 * - 过期驱逐（超时未更新的会话标记 EXPIRED）；
 * - 诊断（状态迁移历史可导出）。
 */
class SdkSessionLifecycle {

    enum class State { CREATED, ACTIVE, UPDATED, EXPIRED, CLOSED }

    data class Transition(
        val sessionId: String,
        val from: State,
        val to: State,
        val atMillis: Long,
        val reason: String,
    )

    private class SessionState(@Volatile var state: State, @Volatile var updatedAtMillis: Long)

    private val sessions = HashMap<String, SessionState>()
    private val history = ArrayDeque<Transition>()
    private val maxHistory = 512

    @Synchronized
    fun create(sessionId: String) {
        sessions[sessionId] = SessionState(State.CREATED, System.currentTimeMillis())
        record(sessionId, State.CREATED, State.CREATED, "created")
    }

    @Synchronized
    fun activate(sessionId: String, reason: String = "submitted") {
        val s = sessions[sessionId] ?: run {
            create(sessionId)
            return
        }
        val from = s.state
        s.state = State.ACTIVE
        s.updatedAtMillis = System.currentTimeMillis()
        record(sessionId, from, State.ACTIVE, reason)
    }

    @Synchronized
    fun update(sessionId: String, reason: String = "updated") {
        val s = sessions[sessionId] ?: return
        val from = s.state
        s.state = State.UPDATED
        s.updatedAtMillis = System.currentTimeMillis()
        record(sessionId, from, State.UPDATED, reason)
    }

    @Synchronized
    fun expire(sessionId: String, reason: String = "timeout") {
        val s = sessions[sessionId] ?: return
        val from = s.state
        s.state = State.EXPIRED
        record(sessionId, from, State.EXPIRED, reason)
    }

    @Synchronized
    fun close(sessionId: String, reason: String = "dismissed") {
        val s = sessions[sessionId] ?: return
        val from = s.state
        s.state = State.CLOSED
        record(sessionId, from, State.CLOSED, reason)
        sessions.remove(sessionId)
    }

    /** 当前状态。 */
    @Synchronized
    fun stateOf(sessionId: String): State? = sessions[sessionId]?.state

    /** 最近一次更新时间。 */
    @Synchronized
    fun updatedAt(sessionId: String): Long? = sessions[sessionId]?.updatedAtMillis

    /** 判断是否已过期（超过 [expireAfterMillis] 未更新）。 */
    @Synchronized
    fun isExpired(sessionId: String, expireAfterMillis: Long): Boolean {
        val s = sessions[sessionId] ?: return true
        return System.currentTimeMillis() - s.updatedAtMillis >= expireAfterMillis
    }

    /** 全部活跃会话（未关闭/未过期）。 */
    @Synchronized
    fun activeSessions(): List<String> =
        sessions.entries.filter { it.value.state == State.ACTIVE || it.value.state == State.UPDATED }
            .map { it.key }

    /** 状态迁移历史（诊断用）。 */
    @Synchronized
    fun transitions(sessionId: String): List<Transition> =
        history.filter { it.sessionId == sessionId }

    @Synchronized
    fun clear() {
        sessions.clear()
        history.clear()
    }

    private fun record(sessionId: String, from: State, to: State, reason: String) {
        history.addLast(Transition(sessionId, from, to, System.currentTimeMillis(), reason))
        while (history.size > maxHistory) history.removeFirst()
    }
}
