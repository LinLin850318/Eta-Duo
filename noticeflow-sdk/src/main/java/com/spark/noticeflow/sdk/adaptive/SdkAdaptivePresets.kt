package com.spark.noticeflow.sdk.adaptive

/**
 * 预置建议表：内置的「推荐参与无感调用」的应用清单与建议策略。
 * 新用户无需配置即可获得合理默认；用户可在管理页覆盖。
 */
object SdkAdaptivePresets {

    /** 预置推荐应用（包名 → 推荐说明）。 */
    val RECOMMENDED: Map<String, String> = linkedMapOf(
        "com.spotify.music" to "音乐播放进度",
        "com.netease.cloudmusic" to "音乐播放进度",
        "com.tencent.qqmusic" to "音乐播放进度",
        "com.kugou.android" to "音乐播放进度",
        "com.kwai.music" to "音乐播放进度",
        "com.ximalaya.ting.android" to "播客播放进度",
        "com.tencent.qqlive" to "视频播放进度",
        "com.bilibili.app.blue" to "视频播放进度",
    )

    /** 预置黑名单（默认不参与，避免打扰）。 */
    val PRESET_BLACKLIST: Set<String> = setOf(
        "com.tencent.mm",   // 微信
        "com.tencent.mobileqq", // QQ
        "com.sina.weibo",
        "com.ss.android.ugc.aweme", // 抖音
        "com.zhihu.android",
    )

    /** 预置分类规则（分类名 → 是否允许）。 */
    val PRESET_CATEGORY_RULES: Map<String, Boolean> = mapOf(
        "SOCIAL" to false,
        "OTHER" to false,
        "MEDIA" to true,
        "TIMER" to true,
        "UTILITY" to true,
        "GAME" to true,
    )

    /** 把预置策略应用到控制器（仅当控制器为空时）。 */
    fun applyIfEmpty(controller: SdkPolicyController): Boolean {
        if (controller.snapshot()["whitelist"]?.let { (it as List<*>).isNotEmpty() } == true) {
            return false
        }
        RECOMMENDED.keys.forEach { controller.addWhitelist(it) }
        PRESET_BLACKLIST.forEach { controller.addBlacklist(it) }
        PRESET_CATEGORY_RULES.forEach { (cat, allow) -> controller.setCategoryRule(cat, allow) }
        return true
    }
}
