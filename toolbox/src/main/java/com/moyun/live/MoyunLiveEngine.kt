package com.moyun.live

import android.content.Context
import android.util.Log
import com.moyun.engine.EngineEvent
import com.moyun.engine.MoyunServiceEngine
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 实况通知综合调度联动引擎。
 *
 * 与 [MoyunServiceEngine] 联动：实况的生命周期、模板、抢占与去重都在本引擎内决策，
 * 产生的事件（live.push / live.update / live.end）走统一服务引擎的事件总线，
 * 因此其它 App 可以订阅实况状态而不直接依赖通知权限。
 *
 * 对外能力（无 UI，全部为后台调用）：
 *  - [start]/[update]/[end]：发起、更新、结束一条实况，自动套用模板与通道；
 *  - [decide]：按前台类型与场景给出「替换 / 排队 / 静默」；
 *  - [extractCode]：从通知文本里识别取餐码/取件码，返回品牌与置信度；
 *  - [registerPlugin]：第三方接入协议，无需编译期依赖 SDK；
 *  - [history]：本机实况历史，供「通知上岛」设置页回看。
 */
object MoyunLiveEngine {

    const val VERSION = "1.0.0"
    private const val TAG = "MoyunLiveEngine"

    private var installed = false
    private lateinit var appContext: Context

    @Volatile
    var appKey: String = "unknown"
        private set

    private val active = ConcurrentHashMap<String, LiveSession>()
    private val history = ArrayDeque<LiveSession>()
    private val plugins = CopyOnWriteArrayList<LivePlugin>()
    private val renderListeners = CopyOnWriteArrayList<(LiveSession) -> Unit>()

    data class LiveSession(
        val id: String,
        val app: String,
        val scene: String,
        val template: LiveTemplates.Template?,
        val title: String,
        val body: String,
        val priority: Int,
        val createdAt: Long,
        var updatedAt: Long,
        var state: String,
        val extras: MutableMap<String, String> = mutableMapOf(),
    )

    /** 第三方接入协议：实现该接口后无需依赖通知实现细节即可上岛。 */
    interface LivePlugin {
        val id: String
        fun onLive(session: LiveSession)
        fun onEnd(id: String)
    }

    fun install(context: Context, key: String): Boolean {
        if (installed) return true
        return runCatching {
            appContext = context.applicationContext
            appKey = key
            MoyunServiceEngine.install(appContext, key)
            installed = true
            Log.i(TAG, "installed: $key")
            true
        }.getOrElse {
            Log.w(TAG, "install failed: ${it.message}")
            false
        }
    }

    val isInstalled: Boolean get() = installed

    fun registerPlugin(plugin: LivePlugin) {
        plugins.add(plugin)
    }

    fun addRenderListener(listener: (LiveSession) -> Unit) {
        renderListeners.add(listener)
    }

    /**
     * 发起一条实况。
     *
     * @param scene 场景键（delivery/taxi/train/weather_alert/...）
     * @param title/body 文案，可留空由模板填充
     * @param extras 附加字段（如取餐码、车牌、剩余时间）
     */
    fun start(
        scene: String,
        title: String = "",
        body: String = "",
        size: String = "island_medium",
        theme: String = "classic",
        period: String = periodOf(System.currentTimeMillis()),
        extras: Map<String, String> = emptyMap(),
    ): LiveSession? {
        if (!installed) return null
        val tpl = LiveTemplates.find(appKey, scene, period, size, theme)
        val session = LiveSession(
            id = "live-${System.currentTimeMillis()}-${scene.hashCode()}",
            app = appKey,
            scene = scene,
            template = tpl,
            title = title.ifBlank { tpl?.title ?: scene },
            body = body.ifBlank { tpl?.body.orEmpty() },
            priority = tpl?.priority ?: 60,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            state = "active",
            extras = extras.toMutableMap(),
        )
        active[session.id] = session
        notifyRender(session)
        MoyunServiceEngine.publish(
            "live.push",
            JSONObject().apply {
                put("eventId", session.id)
                put("scene", scene)
                put("title", session.title)
                put("priority", session.priority)
            }
        )
        MoyunServiceEngine.audit("live.start", "scene=$scene id=${session.id}")
        return session
    }

    fun update(id: String, title: String? = null, body: String? = null, extras: Map<String, String> = emptyMap()): LiveSession? {
        val s = active[id] ?: return null
        title?.let { s.extras["title"] = it }
        body?.let { s.extras["body"] = it }
        s.extras.putAll(extras)
        s.updatedAt = System.currentTimeMillis()
        notifyRender(s)
        MoyunServiceEngine.publish(
            "live.update",
            JSONObject().apply {
                put("eventId", "$id-${s.updatedAt}")
                put("scene", s.scene)
                put("state", "update")
            }
        )
        return s
    }

    fun end(id: String) {
        val s = active.remove(id) ?: return
        s.state = "ended"
        if (history.size >= 100) history.removeFirst()
        history.addLast(s)
        renderListeners.forEach { runCatching { it(s) } }
        plugins.forEach { runCatching { it.onEnd(id) } }
        MoyunServiceEngine.publish(
            "live.end",
            JSONObject().apply {
                put("eventId", "$id-end")
                put("scene", s.scene)
                put("duration", System.currentTimeMillis() - s.createdAt)
            }
        )
        MoyunServiceEngine.audit("live.end", "scene=${s.scene} id=$id")
    }

    /** 抢占决策：前台类型 + 场景 → 替换/排队/静默。 */
    fun decide(scene: String, foreground: String = "idle"): LivePriorities.Rule? =
        LivePriorities.decide(scene, foreground)

    /** 去重：同场景同 key 在最小间隔内不再重复上岛。 */
    fun shouldSkip(scene: String, key: String, period: String = periodOf(System.currentTimeMillis())): Boolean {
        val rule = LiveDedupe.find(scene, period) ?: return false
        val last = lastSeen[rule.dedupeKey + key]
        val now = System.currentTimeMillis()
        lastSeen[rule.dedupeKey + key] = now
        return last != null && now - last < rule.minIntervalMs
    }

    private val lastSeen = ConcurrentHashMap<String, Long>()

    /**
     * 从通知文本提取取餐码/取件码。
     * 返回 (品牌, 场景, 命中的正则, 原始片段)；未命中返回 null。
     */
    fun extractCode(text: String): Triple<String, String, String>? {
        val rule = LiveCodeRules.match(text) ?: return null
        return Triple(rule.brand, rule.scene, rule.pattern)
    }

    fun active(): List<LiveSession> = active.values.sortedByDescending { it.priority }

    fun history(limit: Int = 50): List<LiveSession> = history.takeLast(limit).reversed()

    /** 时段划分，与服务端的 period 定义一致。 */
    fun periodOf(ts: Long): String {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = ts }
        return when (cal.get(java.util.Calendar.HOUR_OF_DAY)) {
            in 0..5 -> "late"
            in 6..8 -> "dawn"
            in 9..10 -> "forenoon"
            in 11..12 -> "noon"
            in 13..16 -> "afternoon"
            in 17..19 -> "dusk"
            else -> "night"
        }
    }

    private fun notifyRender(session: LiveSession) {
        renderListeners.forEach { runCatching { it(session) } }
        plugins.forEach { runCatching { it.onLive(session) } }
    }
}
