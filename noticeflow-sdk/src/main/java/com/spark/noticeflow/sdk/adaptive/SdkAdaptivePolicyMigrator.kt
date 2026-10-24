package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkJson

/**
 * 策略迁移器：把旧版本的自适应策略 JSON 迁移到当前版本结构。
 * 处理字段改名/新增字段/类型变化，保证升级不丢策略。
 */
class SdkAdaptivePolicyMigrator {

    /** 迁移结果。 */
    data class MigrationResult(
        val migrated: Boolean,
        val version: Int,
        val json: String,
    )

    /** 当前策略版本。 */
    val CURRENT_VERSION: Int get() = COMPANION_CURRENT_VERSION

    /**
     * 迁移策略 JSON；返回迁移后的 JSON。
     *
     * @param json 旧策略 JSON。
     * @return 迁移结果（migrated=false 表示无需迁移或解析失败）。
     */
    fun migrate(json: String): MigrationResult {
        val root = runCatching { SdkJson.decode(json) as? Map<*, *> }.getOrNull()
            ?: return MigrationResult(false, CURRENT_VERSION, json)

        val version = (root["version"] as? Number)?.toInt() ?: 1
        if (version >= CURRENT_VERSION) {
            return MigrationResult(false, version, json)
        }

        var migrated = linkedMapOf<String, Any?>()
        when (version) {
            1 -> {
                // v1 → v2：字段改名 + 新增字段
                migrated = linkedMapOf(
                    "version" to 2,
                    "whitelist" to (root["whitelist"] as? List<*> ?: emptyList<Any?>()),
                    "blacklist" to (root["blacklist"] as? List<*> ?: emptyList<Any?>()),
                    "categoryRules" to (root["categoryRules"] as? Map<*, *> ?: emptyMap<Any?, Any?>()),
                    "foregroundOnly" to ((root["foregroundOnly"] as? Boolean) ?: true),
                    "maxIslands" to ((root["maxIslands"] as? Number)?.toInt() ?: 3),
                    "learnedDismissCounts" to linkedMapOf<String, Any?>(),
                )
            }
            else -> {
                // 未知旧版本：保留原结构，仅补版本号
                val preserved = LinkedHashMap<String, Any?>()
                root.forEach { (k, v) -> preserved[k.toString()] = v }
                preserved["version"] = COMPANION_CURRENT_VERSION
                migrated = preserved
            }
        }
        return MigrationResult(true, CURRENT_VERSION, SdkJson.encode(migrated))
    }

    /** 新用户初始策略 JSON（当前版本）。 */
    fun initialJson(): String = SdkJson.encode(
        linkedMapOf(
            "version" to COMPANION_CURRENT_VERSION,
            "whitelist" to emptyList<String>(),
            "blacklist" to emptyList<String>(),
            "categoryRules" to linkedMapOf("SOCIAL" to false, "OTHER" to false),
            "foregroundOnly" to true,
            "maxIslands" to 3,
            "learnedDismissCounts" to linkedMapOf<String, Any?>(),
        ),
    )

    companion object {
        /** 当前策略版本（供迁移判断使用）。 */
        private const val COMPANION_CURRENT_VERSION = 2
    }
}
