package com.moyun.engine

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 墨云统一服务引擎。
 *
 * 定位：跨应用的能力网关与事件/数据总线，不提供 UI。各 App 启动时由
 * [MoyunEngineInitProvider] 触发 [install]，业务侧只依赖本类的 API：
 *
 *  - [check]：按「应用 × 能力 × 作用域 × 档位」查询策略（[CapabilityCatalog] / [PolicyMatrix]），
 *    返回是否授予、是否需要用户确认、审计级别；
 *  - [grant]/[revoke]：用户确认后的授予结果持久化到本 App 私有存储（引擎不自建数据库）；
 *  - [publish]/[subscribe]：带 schema 白名单与幂等键校验的本地事件总线，事件可按保留期回放；
 *  - [seal]/[open]：基于 Android Keystore 的 AES-GCM 封装，供桥接与云同步共用；
 *  - [audit]：统一审计流水，落盘为环形缓冲，供「引擎审计」页读取。
 *
 * 设计约束：
 *  - 不依赖 Binder：跨应用调用由 MoYun-Bridge 负责，本引擎只做策略与数据面；
 *  - 任何能力默认拒绝，未在目录中出现的 capability 一律按 high 风险处理；
 *  - 初始化失败不崩溃，降级为「全部拒绝 + 本地事件仍可用」。
 */
object MoyunServiceEngine {

    const val VERSION = "1.0.0"
    private const val TAG = "MoyunEngine"

    private var installed = false
    private lateinit var appContext: Context

    /** 平台内唯一的应用标识，用于能力目录查询。 */
    @Volatile
    var appKey: String = "unknown"
        private set

    private val grants = ConcurrentHashMap<String, Boolean>()
    private val listeners = CopyOnWriteArrayList<Pair<String, (EngineEvent) -> Unit>>()
    private val auditLog = ArrayDeque<String>()
    private val idempotency = ConcurrentHashMap<String, Long>()

    data class Decision(
        val granted: Boolean,
        val needsPrompt: Boolean,
        val risk: String,
        val audit: String,
        val reason: String,
    )

    /**
     * 安装引擎。重复调用安全；失败时保持未安装状态，[check] 返回拒绝。
     *
     * @param key 当前 App 在能力目录中的标识（workbox/notebook/literature/weather/log/console/eta/noticeflow）
     */
    fun install(context: Context, key: String): Boolean {
        if (installed) return true
        return runCatching {
            appContext = context.applicationContext
            appKey = key
            EngineStore.open(appContext)
            installed = true
            audit("engine.install", "app=$key version=$VERSION cap=${CapabilityCatalog.COUNT}")
            Log.i(TAG, "installed: $key, capabilities=${CapabilityCatalog.COUNT}")
            true
        }.getOrElse {
            Log.w(TAG, "install failed: ${it.message}")
            false
        }
    }

    val isInstalled: Boolean get() = installed

    /**
     * 查询能力是否可用。
     *
     * 判定顺序：目录 → 用户授予 → 策略矩阵。目录不存在的 capability 直接拒绝，
     * 避免拼写错误被当成“可用”。
     */
    fun check(capability: String, scope: String = "self", profile: String = "default", level: String = "standard"): Decision {
        if (!installed) return Decision(false, false, "high", "normal", "engine-not-installed")
        val entry = CapabilityCatalog.find(appKey, capability, scope, profile, level)
            ?: return Decision(false, false, "high", "high", "capability-not-registered")
        val rule = PolicyMatrix.rules.firstOrNull {
            it.app == appKey && it.capability == capability && it.profile == profile
        }
        val user = grants[keyOf(capability, scope, profile)]
        val granted = when {
            user == true -> true
            user == false -> false
            rule?.decision == PolicyMatrix.Decision.GRANTED -> entry.defaultGranted || rule.risk == "low"
            else -> false
        }
        val needsPrompt = !granted && (rule?.decision == PolicyMatrix.Decision.PROMPT || entry.risk == "high" || entry.risk == "critical")
        return Decision(granted, needsPrompt, entry.risk, rule?.audit ?: "normal",
            if (granted) "granted" else if (needsPrompt) "needs-user-confirm" else "denied")
    }

    /** 记录用户确认结果（true 授予 / false 拒绝）。 */
    fun grant(capability: String, scope: String = "self", profile: String = "default", allowed: Boolean) {
        val key = keyOf(capability, scope, profile)
        grants[key] = allowed
        EngineStore.putBoolean("grant.$key", allowed)
        audit("policy.grant", "cap=$capability scope=$scope allowed=$allowed")
    }

    /** 发布事件：校验 schema 与幂等键，异步分发给订阅者并写入回放缓冲。 */
    fun publish(event: String, payload: JSONObject, consumer: String? = null): Boolean {
        if (!installed) return false
        val schema = EventSchemas.all.firstOrNull {
            it.event == event && it.producer == appKey
        } ?: run {
            audit("event.reject", "event=$event reason=schema-missing")
            return false
        }
        val eventId = payload.optString("eventId").ifBlank {
            "$event-${System.currentTimeMillis()}-${payload.hashCode()}"
        }
        val now = System.currentTimeMillis()
        val last = idempotency[eventId]
        if (last != null && now - last < 10 * 60_000) {
            audit("event.skip", "event=$event id=$eventId reason=duplicate")
            return false
        }
        idempotency[eventId] = now
        val allowed = schema.fields.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val illegal = payload.keys().asSequence().filter { it !in allowed && it != "eventId" }.toList()
        if (illegal.isNotEmpty()) {
            audit("event.reject", "event=$event illegal=$illegal")
            return false
        }
        val ev = EngineEvent(event, appKey, consumer, eventId, now, payload.toString())
        EngineStore.appendEvent(ev, schema.retentionHours)
        listeners.filter { it.first == event || it.first == "*" }.forEach { (_, fn) ->
            runCatching { fn(ev) }
        }
        audit("event.publish", "event=$event id=$eventId")
        return true
    }

    /** 订阅事件（"*" 订阅全部）。返回取消函数。 */
    fun subscribe(event: String, listener: (EngineEvent) -> Unit): () -> Unit {
        val pair = event to listener
        listeners.add(pair)
        return { listeners.remove(pair) }
    }

    /** 读取保留期内的事件（供「引擎审计 / 事件回放」页）。 */
    fun replay(event: String? = null, limit: Int = 200): List<EngineEvent> =
        EngineStore.events(limit).filter { event == null || it.name == event }

    /** 用 Keystore 封装敏感数据（跨 App 桥接 / 云同步共用）。 */
    fun seal(plain: ByteArray, aad: String = "moyun-engine"): ByteArray? =
        EngineStore.seal(plain, aad)

    fun open(cipher: ByteArray, aad: String = "moyun-engine"): ByteArray? =
        EngineStore.open(cipher, aad)

    /** 引擎审计流水（最近 [limit] 条）。 */
    fun auditTrail(limit: Int = 100): List<String> = synchronized(auditLog) {
        auditLog.takeLast(limit)
    }

    fun audit(action: String, detail: String) {
        val line = "${System.currentTimeMillis()} $action $detail"
        synchronized(auditLog) {
            if (auditLog.size >= 500) auditLog.removeFirst()
            auditLog.addLast(line)
        }
        runCatching { Log.i(TAG, "$action $detail") }
    }

    private fun keyOf(capability: String, scope: String, profile: String) = "$capability|$scope|$profile"
}

/** 统一事件结构。 */
data class EngineEvent(
    val name: String,
    val producer: String,
    val consumer: String?,
    val id: String,
    val timestamp: Long,
    val payload: String,
)
