package com.dlam.work.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 实况内容模型：灵动岛胶囊 / 实况通知所展示的数据。
 *
 * @param title   主标题（如「正在冻结」「外卖进度」）
 * @param text    副文本（如应用名 / 进度描述）
 * @param capsule 胶囊小标（如时间、百分比），可空
 * @param progress 进度（0-100），可空表示非进度型
 * @param progressMax 进度上限
 * @param source  来源包名 / 标识
 */
data class LiveContent(
    val title: String,
    val text: String,
    val capsule: String? = null,
    val progress: Int? = null,
    val progressMax: Int = 100,
    val source: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * 实况通知中枢（进程内单例）。
 *
 * 统一收口所有「实况」内容：应用内任务（冻结 / 清理 / 更新下载）、
 * 通知监听采集到的外部通知，都通过 [publish] 进入本中枢。
 * - [IslandOverlayService] 的灵动岛胶囊与常驻实况通知订阅 [content] 实时刷新；
 * - [WorkboxNotificationListener] 采集到的通知也会经此闪现胶囊。
 *
 * 这是「实况通知 / 灵动岛」能力的原生实现核心，不再依赖外部宿主 App。
 */
object LiveNotificationManager {
    private val _content = MutableStateFlow<LiveContent?>(null)
    val content: StateFlow<LiveContent?> = _content.asStateFlow()

    private val _publishedCount = MutableStateFlow(0)
    val publishedCount: StateFlow<Int> = _publishedCount.asStateFlow()

    /** 是否至少发布过一次（用于 UI 展示）。 */
    val hasContent: Boolean get() = _content.value != null

    /**
     * 发布 / 原地更新一条实况内容。
     * 同一调用方建议复用 [source] 作为去重键，避免外部通知刷屏。
     */
    fun publish(
        title: String,
        text: String,
        capsule: String? = null,
        progress: Int? = null,
        progressMax: Int = 100,
        source: String? = null,
    ) {
        _content.value = LiveContent(
            title = title,
            text = text,
            capsule = capsule,
            progress = progress,
            progressMax = progressMax,
            source = source,
        )
        _publishedCount.value += 1
    }

    /** 仅更新进度（title/text 不变时）。 */
    fun updateProgress(progress: Int, progressMax: Int = 100, capsule: String? = null) {
        val cur = _content.value ?: return
        _content.value = cur.copy(
            progress = progress,
            progressMax = progressMax,
            capsule = capsule ?: cur.capsule,
            updatedAt = System.currentTimeMillis(),
        )
    }

    /** 清空当前实况（胶囊回落为默认态）。 */
    fun clear() {
        _content.value = null
    }

    @OptIn(DelicateCoroutinesApi::class)
    private val transientScope = CoroutineScope(Dispatchers.Main + Job())
    private var transientJob: Job? = null

    /**
     * 发布一条「瞬时」实况：经过 [ttlMs] 后自动回落（前提是期间没有被新的内容覆盖）。
     * 用于通知采集的胶囊闪现，避免最新通知长期占用胶囊。
     */
    @OptIn(DelicateCoroutinesApi::class)
    fun publishTransient(
        title: String,
        text: String,
        capsule: String? = null,
        progress: Int? = null,
        progressMax: Int = 100,
        source: String? = null,
        ttlMs: Long = 4000,
    ) {
        publish(title = title, text = text, capsule = capsule, progress = progress, progressMax = progressMax, source = source)
        val stamp = _content.value?.updatedAt ?: return
        transientJob?.cancel()
        transientJob = transientScope.launch {
            delay(ttlMs)
            if (_content.value?.updatedAt == stamp) clear()
        }
    }
}
