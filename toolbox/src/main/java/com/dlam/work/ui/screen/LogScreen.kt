package com.dlam.work.ui.screen

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.moyun.ui.component.EmptyState
import com.moyun.ui.component.MoyunCard
import com.moyun.ui.component.MoyunPillButton
import com.moyun.ui.core.log.MoyunLog
import com.moyun.ui.theme.MoyunTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 运行日志：展示墨云统一日志（内存环形缓冲），支持过滤 / 导出 / 清空。
 */
@Composable
fun LogScreen(padding: PaddingValues) {
    val ctx = LocalContext.current
    val colors = MoyunTheme.colors
    val entries by MoyunLog.entries.collectAsState()
    var onlyErrors by remember { mutableStateOf(false) }

    val shown = remember(entries, onlyErrors) {
        if (onlyErrors) entries.filter {
            it.level == MoyunLog.Level.ERROR || it.level == MoyunLog.Level.CRASH
        } else entries
    }.reversed()

    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding())) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                MoyunPillButton(
                    text = if (onlyErrors) "只看异常" else "全部日志",
                    filled = onlyErrors,
                    onClick = { onlyErrors = !onlyErrors }
                )
                MoyunPillButton(
                    text = "导出",
                    filled = false,
                    onClick = {
                        val text = MoyunLog.export()
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "墨云工具箱日志")
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        ctx.startActivity(Intent.createChooser(share, "分享日志").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                )
                MoyunPillButton(
                    text = "清空",
                    filled = false,
                    onClick = {
                        MoyunLog.clear()
                        Toast.makeText(ctx, "日志已清空", Toast.LENGTH_SHORT).show()
                    }
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "${shown.size} 条",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.labelTertiary
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        if (shown.isEmpty()) {
            EmptyState("暂无日志", subtitle = "应用运行、崩溃与系统事件会自动记录在此")
        } else {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = padding.calculateBottomPadding()
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(shown) { entry ->
                    val tint = when (entry.level) {
                        MoyunLog.Level.ERROR, MoyunLog.Level.CRASH -> colors.danger
                        MoyunLog.Level.WARN -> colors.warning
                        else -> colors.labelSecondary
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.card)
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    fmt.format(Date(entry.time)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.labelTertiary,
                                    fontFamily = FontFamily.Monospace
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${entry.level.name}/${entry.tag}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tint
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                entry.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.labelPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}
