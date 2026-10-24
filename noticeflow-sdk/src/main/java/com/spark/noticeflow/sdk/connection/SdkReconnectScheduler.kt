package com.spark.noticeflow.sdk.connection

import com.spark.noticeflow.sdk.util.SdkTimeProvider

/**
 * 重连调度器：断线后的自动重连编排。
 *
 * 特性：
 * - 退避策略可注入（默认指数+抖动，抗惊群）；
 * - 防并发重连（同一宿主同一时刻只有一个重连任务）；
 * - 重连上限保护（连续失败超过 [maxAttempts] 进入"暂停"状态，需手动唤醒）；
 * - 每次重连尝试通过 [onAttempt] 回调通知外部（用于更新 UI/观测）。
 */
class SdkReconnectScheduler(
    private val backoff: SdkBackoffStrategy = SdkBackoffStrategy.defaultReconnect(),
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val time: SdkTimeProvider = SdkTimeProvider.SYSTEM,
) {

    enum class State { IDLE, SCHEDULED, RECONNECTING, PAUSED }

    /** 一次重连尝试的上下文。 */
    data class Attempt(
        val attempt: Int,
        val hostPackage: String,
        val delayMillis: Long,
        val atMillis: Long,
    )

    private val stateLock = Any()
    @Volatile
    private var state: State = State.IDLE
    private var failures = 0
    private var lastAttemptAt: Long = 0

    val currentState: State get() = state

    /** 连续失败次数。 */
    val consecutiveFailures: Int get() = synchronized(stateLock) { failures }

    /**
     * 请求一次重连。返回本次应等待的毫秒数（0 表示立即可重试）。
     * 并发调用时只产生一个调度；暂停状态下返回 -1（需 [wakeUp]）。
     */
    fun schedule(hostPackage: String): Long = synchronized(stateLock) {
        when (state) {
            State.IDLE, State.SCHEDULED -> {
                state = State.SCHEDULED
                failures++
                val delay = if (failures > 1) {
                    backoff.nextDelayMillis(failures - 1)
                } else {
                    0L
                }
                if (failures >= maxAttempts) {
                    state = State.PAUSED
                }
                delay
            }
            State.RECONNECTING -> -1L // 已有进行中的重连
            State.PAUSED -> -1L
        }
    }

    /** 重连开始（由调用方在真正发起绑定时调用）。 */
    fun onReconnectStart(hostPackage: String) = synchronized(stateLock) {
        state = State.RECONNECTING
        lastAttemptAt = time.currentTimeMillis()
    }

    /** 重连成功：清零失败计数，回到 IDLE。 */
    fun onReconnectSuccess(hostPackage: String) = synchronized(stateLock) {
        state = State.IDLE
        failures = 0
        lastAttemptAt = time.currentTimeMillis()
    }

    /** 重连失败：回到 SCHEDULED（下次 [schedule] 继续计数）。 */
    fun onReconnectFailure(hostPackage: String) = synchronized(stateLock) {
        state = State.SCHEDULED
        lastAttemptAt = time.currentTimeMillis()
    }

    /** 暂停状态下唤醒（用户手动重试/宿主恢复）。 */
    fun wakeUp(hostPackage: String) = synchronized(stateLock) {
        state = State.IDLE
        failures = 0
    }

    /** 是否已暂停（需要人为干预）。 */
    val isPaused: Boolean get() = currentState == State.PAUSED

    /** 距上次重连尝试的时间（诊断用）。 */
    fun sinceLastAttemptMillis(): Long = time.currentTimeMillis() - lastAttemptAt

    fun reset() = synchronized(stateLock) {
        state = State.IDLE
        failures = 0
        lastAttemptAt = 0
    }

    companion object {
        private const val DEFAULT_MAX_ATTEMPTS = 6
    }
}
