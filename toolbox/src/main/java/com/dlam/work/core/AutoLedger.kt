package com.dlam.work.core

import android.content.Context
import com.moyun.ui.core.log.MoyunLog
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 通知自动记账（参考安装包「自动记账」能力整合）。
 *
 * 原理：复用已授权的通知监听服务，从支付/银行类通知文本里解析金额与方向（支出/收入），
 * 落本地账本（SharedPreferences JSON），完全离线、不上传任何账单数据。
 *
 * 识别范围：微信支付、支付宝、云闪付、各大银行短信/通知中常见的「¥12.34」「支付成功」等文本。
 */
object AutoLedger {

    data class Entry(
        val time: Long,
        val amount: Double,
        val expense: Boolean,
        val source: String,
        val raw: String
    ) {
        val timeText: String
            get() = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(time))
    }

    private const val PREFS = "moyun_autoledger"
    private const val KEY_ITEMS = "items"
    private const val MAX_ITEMS = 500

    private val amountRegex = Regex("""(?:¥|￥|RMB|CNY)?\s*([0-9]{1,7}(?:\.[0-9]{1,2})?)\s*(?:元|块)?""")
    private val incomeWords = listOf("收款", "收入", "到账", "退款", "转入", "入账", "红包已领取")
    private val sourceWords = mapOf(
        "微信" to "微信支付",
        "支付宝" to "支付宝",
        "云闪付" to "云闪付",
        "银行" to "银行"
    )

    /** 从一条通知里尝试解析账目；解析不出返回 null。 */
    fun tryParse(context: Context, appLabel: String, title: String, text: String): Entry? {
        val content = "$title $text"
        if (content.isBlank()) return null

        val isPayment = listOf("支付成功", "付款成功", "已支付", "消费", "扣款", "账单", "交易", "到账", "收款", "入账", "退款")
            .any { content.contains(it) }
        if (!isPayment) return null

        val match = amountRegex.find(content) ?: return null
        val amount = match.groupValues[1].toDoubleOrNull() ?: return null
        if (amount <= 0 || amount > 1_000_000) return null

        val expense = incomeWords.none { content.contains(it) }
        val source = sourceWords.entries.firstOrNull { content.contains(it.key) }?.value ?: appLabel.ifBlank { "通知" }

        val entry = Entry(
            time = System.currentTimeMillis(),
            amount = amount,
            expense = expense,
            source = source,
            raw = content.take(120)
        )
        // 10 秒内同金额同来源视为重复通知，避免重复记账
        val recent = list(context).firstOrNull()
        if (recent != null &&
            kotlin.math.abs(recent.time - entry.time) < 10_000 &&
            recent.amount == entry.amount && recent.source == entry.source
        ) {
            return null
        }
        save(context, entry)
        MoyunLog.i("AutoLedger", "记录${if (expense) "支出" else "收入"} ${entry.amount} 元（${entry.source}）")
        return entry
    }

    fun list(context: Context): List<Entry> = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ITEMS, "[]") ?: "[]"
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Entry(
                time = o.optLong("time"),
                amount = o.optDouble("amount"),
                expense = o.optBoolean("expense", true),
                source = o.optString("source"),
                raw = o.optString("raw")
            )
        }
    }.getOrDefault(emptyList())

    private fun save(context: Context, entry: Entry) {
        runCatching {
            val all = (listOf(entry) + list(context)).take(MAX_ITEMS)
            val arr = JSONArray()
            all.forEach {
                arr.put(
                    JSONObject()
                        .put("time", it.time)
                        .put("amount", it.amount)
                        .put("expense", it.expense)
                        .put("source", it.source)
                        .put("raw", it.raw)
                )
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ITEMS, arr.toString()).apply()
        }.onFailure { MoyunLog.w("AutoLedger", "保存失败：${it.message}") }
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_ITEMS).apply()
    }

    /** 今日与本月支出合计（元） */
    fun summary(context: Context): Pair<Double, Double> {
        val now = System.currentTimeMillis()
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0); cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0)
        val todayStart = cal.timeInMillis
        cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
        val monthStart = cal.timeInMillis
        var today = 0.0
        var month = 0.0
        list(context).forEach { e ->
            if (!e.expense) return@forEach
            if (e.time >= monthStart) month += e.amount
            if (e.time >= todayStart && e.time <= now) today += e.amount
        }
        return today to month
    }
}
