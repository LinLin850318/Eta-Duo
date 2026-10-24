package com.spark.noticeflow.sdk.adaptive

/**
 * 策略控制器：决定「哪些应用的通知可以无感转为实况岛」。
 *
 * 策略维度：
 * - 白名单（明确允许）优先于黑名单（明确禁止）；
 * - 分类策略（[SdkAppClassifier.Category] 级允许/禁止）；
 * - 前台优先（前台应用的捕获更可信）；
 * - 最大同时上岛数限制（与宿主配额联动）。
 */
class SdkPolicyController {

    /** 判定结果。 */
    data class PolicyDecision(
        val allow: Boolean,
        val reason: String,
        val priority: Int,
    )

    private val whitelist = HashSet<String>()
    private val blacklist = HashSet<String>()
    private val categoryRules = HashMap<String, Boolean>() // categoryName → allow
    private var foregroundOnly = true
    private var maxIslands = DEFAULT_MAX_ISLANDS

    // ── 配置 ──────────────────────────────────────────────────────────────

    fun addWhitelist(packageName: String) {
        whitelist.add(packageName)
        blacklist.remove(packageName)
    }

    fun addBlacklist(packageName: String) {
        blacklist.add(packageName)
        whitelist.remove(packageName)
    }

    fun removeList(packageName: String) {
        whitelist.remove(packageName)
        blacklist.remove(packageName)
    }

    fun setCategoryRule(categoryName: String, allow: Boolean) {
        categoryRules[categoryName] = allow
    }

    fun setForegroundOnly(value: Boolean) {
        foregroundOnly = value
    }

    fun setMaxIslands(value: Int) {
        maxIslands = value.coerceAtLeast(1)
    }

    val maxIslandsValue: Int get() = maxIslands
    val isForegroundOnly: Boolean get() = foregroundOnly

    // ── 判定 ──────────────────────────────────────────────────────────────

    /**
     * 判定一个应用是否允许无感上岛。
     *
     * @param packageName 应用包名。
     * @param category 应用分类名。
     * @param isForeground 是否前台。
     * @param currentIslands 当前已上岛数。
     */
    fun decide(
        packageName: String,
        category: String,
        isForeground: Boolean,
        currentIslands: Int,
    ): PolicyDecision {
        // 黑名单一票否决
        if (packageName in blacklist) {
            return PolicyDecision(false, "blacklisted", 0)
        }
        // 白名单放行
        if (packageName in whitelist) {
            return PolicyDecision(true, "whitelisted", PRIORITY_WHITELIST)
        }
        // 分类规则
        categoryRules[category]?.let { allow ->
            return PolicyDecision(
                allow,
                if (allow) "category=$category allowed" else "category=$category blocked",
                PRIORITY_CATEGORY,
            )
        }
        // 前台要求
        if (foregroundOnly && !isForeground) {
            return PolicyDecision(false, "not foreground", 0)
        }
        // 容量限制
        if (currentIslands >= maxIslands) {
            return PolicyDecision(false, "island capacity reached ($maxIslands)", 0)
        }
        return PolicyDecision(true, "default allow", PRIORITY_DEFAULT)
    }

    // ── 查询 ──────────────────────────────────────────────────────────────

    fun isWhitelisted(packageName: String): Boolean = packageName in whitelist
    fun isBlacklisted(packageName: String): Boolean = packageName in blacklist

    /** 策略快照（诊断/持久化用）。 */
    fun snapshot(): Map<String, Any> {
        val result = LinkedHashMap<String, Any>()
        result["whitelist"] = whitelist.toList()
        result["blacklist"] = blacklist.toList()
        result["categoryRules"] = categoryRules.toMap()
        result["foregroundOnly"] = foregroundOnly
        result["maxIslands"] = maxIslands
        return result
    }

    fun clear() {
        whitelist.clear()
        blacklist.clear()
        categoryRules.clear()
        foregroundOnly = true
        maxIslands = DEFAULT_MAX_ISLANDS
    }

    companion object {
        private const val DEFAULT_MAX_ISLANDS = 3
        private const val PRIORITY_WHITELIST = 100
        private const val PRIORITY_CATEGORY = 60
        private const val PRIORITY_DEFAULT = 30
    }
}
