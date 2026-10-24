package com.spark.noticeflow.sdk.adaptive

import com.spark.noticeflow.sdk.util.SdkJson

/**
 * 策略持久化：把自适应策略（白名单/黑名单/分类规则/开关）序列化为
 * JSON 字符串，由宿主注入存储回调后落盘；也支持纯内存模式（测试用）。
 */
class SdkCapturePolicyStore {

    interface Storage {
        fun read(): String?
        fun write(json: String)
    }

    private var storage: Storage? = null

    /** 注入存储（宿主用 SharedPreferences 等实现）。 */
    fun attachStorage(storage: Storage) {
        this.storage = storage
    }

    /** 从存储加载策略到 [SdkPolicyController]。 */
    fun loadInto(controller: SdkPolicyController) {
        val json = storage?.read() ?: return
        val root = runCatching { SdkJson.decode(json) as? Map<*, *> }.getOrNull() ?: return

        (root["whitelist"] as? List<*>)?.forEach {
            (it as? String)?.let { pkg -> controller.addWhitelist(pkg) }
        }
        (root["blacklist"] as? List<*>)?.forEach {
            (it as? String)?.let { pkg -> controller.addBlacklist(pkg) }
        }
        (root["categoryRules"] as? Map<*, *>)?.forEach { (k, v) ->
            (k as? String)?.let { cat ->
                (v as? Boolean)?.let { allow -> controller.setCategoryRule(cat, allow) }
            }
        }
        (root["foregroundOnly"] as? Boolean)?.let { controller.setForegroundOnly(it) }
        (root["maxIslands"] as? Number)?.let { controller.setMaxIslands(it.toInt()) }
    }

    /** 把控制器策略保存到存储。 */
    fun saveFrom(controller: SdkPolicyController) {
        val json = SdkJson.encode(controller.snapshot())
        storage?.write(json)
    }

    /** 生成默认策略 JSON（新用户初始化用）。 */
    fun defaultPolicyJson(): String = SdkJson.encode(
        linkedMapOf(
            "whitelist" to emptyList<String>(),
            "blacklist" to emptyList<String>(),
            "categoryRules" to linkedMapOf(
                "SOCIAL" to false,
                "OTHER" to false,
            ),
            "foregroundOnly" to true,
            "maxIslands" to 3,
        ),
    )
}
