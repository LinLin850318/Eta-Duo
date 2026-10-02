package io.github.mangi.eta.duo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Eta Duo · 运行日志（一级页面，替代原弹窗）。
 *
 * - 实时滚动最新日志（内存环形缓冲 + 文件持久化）；
 * - 头部一键复制 / 系统分享；
 * - 级别着色（D/I/W/E），底部预留悬浮底栏空间，末项不再被遮挡。
 */
@Composable
fun DuoLogScreen() {
    val entries by DuoLogger.entries.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun copyAll() {
        scope.launch {
            val text = DuoLogger.exportText()
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("EtaDuo Logs", text))
        }
    }

    fun shareAll() {
        scope.launch {
            val text = DuoLogger.exportText()
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                putExtra(Intent.EXTRA_TITLE, "Eta Duo 日志导出")
            }
            context.startActivity(Intent.createChooser(send, "分享 Eta Duo 日志"))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        DuoPageHeader(
            title = "运行日志",
            subtitle = "目录：${DuoLogger.logDirPath().ifBlank { "未初始化" }}",
            actions = {
                IconButton(onClick = { copyAll() }) {
                    Icon(Icons.Rounded.ContentCopy, "复制全部", tint = MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = { shareAll() }) {
                    Icon(Icons.Rounded.IosShare, "分享", tint = MaterialTheme.colorScheme.onSurface)
                }
            },
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)),
        ) {
            if (entries.isEmpty()) {
                Text(
                    text = "暂无日志",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    reverseLayout = true,
                    contentPadding = PaddingValues(
                        horizontal = 10.dp,
                        vertical = 10.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(entries.asReversed()) { entry ->
                        Text(
                            text = entry.format(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                            ),
                            color = when (entry.level) {
                                DuoLogger.Level.ERROR -> Color(0xFFFF5A5A)
                                DuoLogger.Level.WARN -> Color(0xFFFFB74D)
                                DuoLogger.Level.DEBUG -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // 底部占位，避免悬浮 Dock 遮挡最后一条日志
                    item {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = DuoDockDims.Reserve),
                        )
                    }
                }
            }
        }
    }
}
