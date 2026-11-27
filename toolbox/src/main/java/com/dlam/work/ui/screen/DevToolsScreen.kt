package com.dlam.work.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.moyun.ui.component.MoyunCard
import com.moyun.ui.component.MoyunPillButton
import com.moyun.ui.component.SectionHeader
import com.moyun.ui.theme.MoyunTheme
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 开发者小工具集合：Base64 编解码、文本哈希、JSON 格式化 / 压缩、
 * 时间戳互转、进制互转。全部本地纯计算，不发起网络请求。
 */
@Composable
fun DevToolsScreen(padding: PaddingValues) {
    val ctx = LocalContext.current
    val colors = MoyunTheme.colors
    val tabs = listOf("Base64", "哈希", "JSON", "时间戳", "进制")
    var tab by remember { mutableIntStateOf(0) }
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }

    fun copy(text: String) {
        if (text.isBlank()) return
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("toolbox", text))
        android.widget.Toast.makeText(ctx, "已复制", android.widget.Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp)
            .padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding())
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader("开发者工具", subtitle = "本地计算 · 不外传数据")

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEachIndexed { i, name ->
                MoyunPillButton(text = name, filled = i == tab, onClick = { tab = i; output = "" })
            }
        }

        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            shape = RoundedCornerShape(16.dp),
            placeholder = { Text(placeholderFor(tab), style = MaterialTheme.typography.bodyMedium) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.accent,
                unfocusedBorderColor = colors.divider,
                focusedContainerColor = colors.card,
                unfocusedContainerColor = colors.card,
            ),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            actionButtons(tab = tab, input = input, onResult = { output = it })
        }

        if (output.isNotBlank()) {
            MoyunCard {
                Text(
                    output,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.labelPrimary,
                )
                Spacer(Modifier.height(10.dp))
                MoyunPillButton(text = "复制结果", filled = false, onClick = { copy(output) })
            }
        }
    }
}

private fun placeholderFor(tab: Int): String = when (tab) {
    0 -> "输入需要编码 / 解码的文本"
    1 -> "输入需要计算哈希的文本"
    2 -> "粘贴 JSON 文本"
    3 -> "输入秒级 / 毫秒级时间戳，或点击「现在」"
    else -> "输入十进制数字"
}

@Composable
private fun RowScope.actionButtons(tab: Int, input: String, onResult: (String) -> Unit) {
    when (tab) {
        0 -> {
            MoyunPillButton(text = "编码", filled = true, onClick = {
                onResult(runCatching {
                    Base64.encodeToString(input.toByteArray(), Base64.NO_WRAP)
                }.getOrElse { "编码失败：${it.message}" })
            })
            MoyunPillButton(text = "解码", filled = false, onClick = {
                onResult(runCatching {
                    String(Base64.decode(input.trim(), Base64.DEFAULT), Charsets.UTF_8)
                }.getOrElse { "解码失败：${it.message}" })
            })
        }
        1 -> {
            listOf("MD5", "SHA-1", "SHA-256").forEachIndexed { i, alg ->
                MoyunPillButton(
                    text = alg,
                    filled = i == 0,
                    onClick = {
                        onResult(runCatching {
                            val digest = MessageDigest.getInstance(alg)
                            digest.digest(input.toByteArray()).joinToString("") {
                                "%02x".format(it)
                            }
                        }.getOrElse { "计算失败：${it.message}" })
                    },
                )
            }
        }
        2 -> {
            MoyunPillButton(text = "格式化", filled = true, onClick = {
                onResult(runCatching {
                    val trimmed = input.trim()
                    val any = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
                    when (any) {
                        is JSONObject -> any.toString(2)
                        else -> (any as JSONArray).toString(2)
                    }
                }.getOrElse { "JSON 解析失败：${it.message}" })
            })
            MoyunPillButton(text = "压缩", filled = false, onClick = {
                onResult(runCatching {
                    val trimmed = input.trim()
                    val any = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
                    any.toString()
                }.getOrElse { "JSON 解析失败：${it.message}" })
            })
        }
        3 -> {
            MoyunPillButton(text = "时间戳 → 日期", filled = true, onClick = {
                onResult(runCatching {
                    val n = input.trim().toLong()
                    val sec = if (n > 1_000_000_000_000L) n / 1000 else n
                    val instant = Instant.ofEpochSecond(sec)
                    val dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                        .withZone(ZoneId.systemDefault())
                    dtf.format(instant)
                }.getOrElse { "无法解析时间戳：${it.message}" })
            })
            MoyunPillButton(text = "现在", filled = false, onClick = {
                val dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                    .withZone(ZoneId.systemDefault())
                onResult(
                    "now = ${Instant.now().epochSecond}（秒）\n" +
                        "now = ${Instant.now().toEpochMilli()}（毫秒）\n" +
                        dtf.format(Instant.now())
                )
            })
        }
        else -> {
            MoyunPillButton(text = "进制互转", filled = true, onClick = {
                onResult(runCatching {
                    val n = input.trim().toLong()
                    buildString {
                        appendLine("十进制：$n")
                        appendLine("十六进制：0x${n.toString(16).uppercase()}")
                        appendLine("八进制：0o${n.toString(8)}")
                        appendLine("二进制：0b${n.toString(2)}")
                    }
                }.getOrElse { "请输入合法十进制整数：${it.message}" })
            })
        }
    }
}
