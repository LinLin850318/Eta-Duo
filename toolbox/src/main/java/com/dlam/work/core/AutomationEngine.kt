package com.dlam.work.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import com.dlam.work.live.LiveNotificationManager

/**
 * 自动化规则引擎（墨云原生实现，对应参考包中的自动化 / 规则类能力）。
 * 规则 = 触发器 → 动作，持久化于私有 SharedPreferences。
 * 触发器：app_launch(包名) / charging(布尔) / battery(阈值)
 * 动作：live(标题,文本) 发布实况 / shell(命令) 经 提权通道执行
 */
object AutomationEngine {

    private const val SP = "moyun_automation"
    private const val KEY = "rules"

    data class Rule(
        val id: String,
        val trigger: String,
        val param: String,
        val action: String,
        val actionArg: String,
        val enabled: Boolean,
    )

    private fun sp(ctx: Context) = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun list(ctx: Context): List<Rule> = runCatching {
        val arr = JSONArray(sp(ctx).getString(KEY, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Rule(
                o.getString("id"), o.getString("trigger"), o.getString("param"),
                o.getString("action"), o.getString("actionArg"), o.optBoolean("enabled", true),
            )
        }
    }.getOrDefault(emptyList())

    fun add(ctx: Context, rule: Rule) {
        val all = list(ctx).toMutableList().apply { add(rule) }
        save(ctx, all)
    }

    fun remove(ctx: Context, id: String) {
        save(ctx, list(ctx).filter { it.id != id })
    }

    private fun save(ctx: Context, rules: List<Rule>) {
        val arr = JSONArray()
        rules.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id); put("trigger", it.trigger); put("param", it.param)
                put("action", it.action); put("actionArg", it.actionArg); put("enabled", it.enabled)
            })
        }
        sp(ctx).edit { putString(KEY, arr.toString()) }
    }

    /** 评估某触发器是否匹配已启用规则，并执行其动作。 */
    suspend fun fire(ctx: Context, trigger: String, param: String) = withContext(Dispatchers.IO) {
        list(ctx).filter { it.enabled && it.trigger == trigger && (it.param == "*" || it.param == param) }
            .forEach { rule ->
                when (rule.action) {
                    "live" -> LiveNotificationManager.publish(
                        title = "自动化", text = rule.actionArg.ifBlank { rule.param }, source = "automation:${rule.id}",
                    )
                    "shell" -> if (rule.actionArg.isNotBlank()) PermissionBridge.runShell(rule.actionArg)
                }
            }
    }
}
