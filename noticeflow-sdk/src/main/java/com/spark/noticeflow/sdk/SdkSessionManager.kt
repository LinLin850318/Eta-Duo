package com.spark.noticeflow.sdk

/**
 * 客户端本地会话管理器：跟踪本应用通过 SDK 发布/更新/关闭的会话，
 * 提供本地快照、批量关闭、过期清理，与宿主侧状态解耦。
 *
 * 用途：
 * - 无需每次向宿主查询即可知晓「我发过哪些岛、进度到哪了」；
 * - [dismissAllLocal] 可在 unbind 前快速撤回本地记录；
 * - 配合 [SdkSessionStatus] 状态流转，方便接入方 UI 绑定。
 *
 * 纯 JVM 逻辑，可在单元测试中直接验证。
 */
class SdkSessionManager {

    /** 会话快照表：sessionId → 状态。 */
    private val sessions = LinkedHashMap<String, SdkSessionStatus>()

    /** 会话事件监听器。 */
    private val listeners = mutableListOf<(SdkSessionStatus) -> Unit>()

    /** 记录一次提交（postCustom 发起前）。 */
    fun onSubmitted(request: SdkPostRequest) {
        synchronized(this) {
            sessions[request.sessionId] = SdkSessionStatus(
                sessionId = request.sessionId,
                state = SessionState.PENDING,
                title = request.title,
                text = request.text,
                progress = request.progress,
                progressMax = request.progressMax,
                createdAtMillis = System.currentTimeMillis(),
                lastUpdatedMillis = System.currentTimeMillis(),
            )
        }
        notify(request.sessionId)
    }

    /** 记录提交结果（postCustom 返回后）。 */
    fun onPostedResult(result: SdkPostResult) {
        val sessionId = result.sessionId ?: return
        synchronized(this) {
            val prev = sessions[sessionId] ?: return
            val state = if (result.code == SdkConstants.CODE_OK) {
                SessionState.POSTED
            } else {
                SessionState.FAILED
            }
            sessions[sessionId] = prev.copy(
                state = state,
                lastUpdatedMillis = System.currentTimeMillis(),
                lastErrorCode = if (result.code == SdkConstants.CODE_OK) null else result.code,
                lastErrorMessage = if (result.code == SdkConstants.CODE_OK) null else result.message,
            )
        }
        notify(sessionId)
    }

    /** 记录一次更新（update 发起前）。 */
    fun onUpdateSubmitted(request: SdkPostRequest) {
        synchronized(this) {
            val prev = sessions[request.sessionId] ?: return
            sessions[request.sessionId] = prev.copy(
                title = request.title,
                text = request.text,
                progress = request.progress,
                progressMax = request.progressMax,
                state = SessionState.UPDATED,
                lastUpdatedMillis = System.currentTimeMillis(),
            )
        }
        notify(request.sessionId)
    }

    /** 记录关闭成功（dismiss 返回 OK）。 */
    fun onDismissed(sessionId: String) {
        synchronized(this) {
            val prev = sessions[sessionId] ?: return
            sessions[sessionId] = prev.copy(
                state = SessionState.DISMISSED,
                lastUpdatedMillis = System.currentTimeMillis(),
            )
        }
        notify(sessionId)
    }

    /** 记录一次失败（未授权/无效内容等）。 */
    fun onFailure(sessionId: String, code: Int, message: String?) {
        synchronized(this) {
            val prev = sessions[sessionId] ?: return
            sessions[sessionId] = prev.copy(
                state = SessionState.FAILED,
                lastUpdatedMillis = System.currentTimeMillis(),
                lastErrorCode = code,
                lastErrorMessage = message,
            )
        }
        notify(sessionId)
    }

    /** 查询单个会话状态；不存在返回 null。 */
    fun get(sessionId: String): SdkSessionStatus? = synchronized(this) { sessions[sessionId] }

    /** 全部会话快照（按创建顺序）。 */
    fun getAll(): List<SdkSessionStatus> = synchronized(this) { sessions.values.toList() }

    /** 活跃会话（PENDING / POSTED / UPDATED）。 */
    fun getActive(): List<SdkSessionStatus> =
        synchronized(this) {
            sessions.values.filter {
                it.state == SessionState.PENDING ||
                    it.state == SessionState.POSTED ||
                    it.state == SessionState.UPDATED
            }
        }

    /** 活跃会话数。 */
    fun activeCount(): Int = getActive().size

    /** 本地批量关闭（只改本地快照，不调宿主；真正的撤岛走 [NoticeFlowClient.dismissAll]）。 */
    fun dismissAllLocal() {
        val ids: List<String>
        synchronized(this) {
            ids = getActive().map { it.sessionId }
            ids.forEach { id ->
                sessions[id]?.let {
                    sessions[id] = it.copy(
                        state = SessionState.DISMISSED,
                        lastUpdatedMillis = System.currentTimeMillis(),
                    )
                }
            }
        }
        ids.forEach(::notify)
    }

    /** 清空全部本地记录。 */
    fun clear() = synchronized(this) { sessions.clear() }

    /** 移除过期会话（lastUpdatedMillis 超过 maxAgeMillis）。 */
    fun pruneStale(maxAgeMillis: Long): Int {
        val cutoff = System.currentTimeMillis() - maxAgeMillis
        val staleIds: List<String>
        synchronized(this) {
            staleIds = sessions.filterValues { it.lastUpdatedMillis < cutoff }.keys.toList()
            staleIds.forEach { sessions.remove(it) }
        }
        staleIds.forEach(::notify)
        return staleIds.size
    }

    /** 注册会话事件监听；返回移除函数。 */
    fun addListener(listener: (SdkSessionStatus) -> Unit): () -> Unit {
        synchronized(listeners) { listeners.add(listener) }
        return { synchronized(listeners) { listeners.remove(listener) } }
    }

    private fun notify(sessionId: String) {
        val snapshot = get(sessionId) ?: return
        val snapshotListeners: List<(SdkSessionStatus) -> Unit>
        synchronized(listeners) { snapshotListeners = listeners.toList() }
        snapshotListeners.forEach { it(snapshot) }
    }
}
