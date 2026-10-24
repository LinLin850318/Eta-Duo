package com.spark.noticeflow.sdk.adaptive

/**
 * 应用分类器：把包名映射到内容类型分类，供策略控制与内容映射决策。
 *
 * 分类维度：
 * - MEDIA：音乐/视频/播客（适合进度类实况）；
 * - TIMER：计时/番茄钟/闹钟；
 * - UTILITY：工具类（下载/安装/传输）；
 * - SOCIAL：社交/IM（一般不适合长期驻留）；
 * - GAME：游戏（适合部分状态展示）；
 * - OTHER：其他。
 */
class SdkAppClassifier {

    enum class Category { MEDIA, TIMER, UTILITY, SOCIAL, GAME, OTHER }

    /** 已知应用分类表（内置，可被动态覆盖覆盖）。 */
    private val builtin = mapOf(
        // 音乐/媒体
        "com.spotify.music" to Category.MEDIA,
        "com.netease.cloudmusic" to Category.MEDIA,
        "com.tencent.qqmusic" to Category.MEDIA,
        "com.kugou.android" to Category.MEDIA,
        "com.kwai.music" to Category.MEDIA,
        "com.ximalaya.ting.android" to Category.MEDIA,
        "com.tencent.qqlive" to Category.MEDIA,
        "com.bilibili.app.blue" to Category.MEDIA,
        // 计时/工具
        "com.tencent.tim" to Category.UTILITY,
        "com.tencent.mm" to Category.SOCIAL,
        "com.tencent.mobileqq" to Category.SOCIAL,
        "com.ss.android.ugc.aweme" to Category.SOCIAL,
        "com.sina.weibo" to Category.SOCIAL,
        "com.zhihu.android" to Category.SOCIAL,
        // 游戏
        "com.tencent.tmgp.sgame" to Category.GAME,
        "com.miHoYo.Yuanshen" to Category.GAME,
    )

    /** 动态覆盖表（用户在设置页可调整）。 */
    private val overrides = HashMap<String, Category>()

    /** 分类一个应用（优先动态覆盖，其次内置表，最后按包名启发式）。 */
    fun classify(packageName: String): Category {
        overrides[packageName]?.let { return it }
        builtin[packageName]?.let { return it }
        return heuristic(packageName)
    }

    /** 设置动态覆盖。 */
    fun setCategory(packageName: String, category: Category) {
        overrides[packageName] = category
    }

    fun clearOverrides() = overrides.clear()

    /** 该分类是否适合无感上岛（策略层最终判定）。 */
    fun isSuitableForIsland(category: Category): Boolean = when (category) {
        Category.MEDIA, Category.TIMER, Category.UTILITY -> true
        Category.GAME -> true
        Category.SOCIAL -> false
        Category.OTHER -> false
    }

    /** 分类名（诊断用）。 */
    fun describe(packageName: String): String = classify(packageName).name

    private fun heuristic(packageName: String): Category = when {
        packageName.contains("music") || packageName.contains("audio") ||
            packageName.contains("player") || packageName.contains("radio") -> Category.MEDIA

        packageName.contains("timer") || packageName.contains("clock") ||
            packageName.contains("pomodoro") || packageName.contains("alarm") -> Category.TIMER

        packageName.contains("download") || packageName.contains("install") ||
            packageName.contains("file") || packageName.contains("transfer") -> Category.UTILITY

        packageName.contains("chat") || packageName.contains("im") ||
            packageName.contains("social") || packageName.contains("message") -> Category.SOCIAL

        packageName.contains("game") || packageName.contains("com.miHoYo") ||
            packageName.contains("tmgp") -> Category.GAME

        else -> Category.OTHER
    }
}
