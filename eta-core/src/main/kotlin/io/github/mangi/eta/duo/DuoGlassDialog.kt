package io.github.mangi.eta.duo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 全局磨砂毛玻璃弹窗 —— Eta Duo 统一弹窗外壳。
 *
 * - 任意 Composable 内容均可放入；
 * - 半透明遮罩 + 点击外部消失（可关闭）；
 * - 弹窗本体使用 [duoGlass] + [duoGlassSpecular] 渲染液态玻璃质感，
 *   跟随明暗主题自动切换磨砂底色与高光描边。
 *
 * 全局配置：在应用根处提供 [LocalDuoHazeState] 后，所有 Eta Duo 新功能
 * （公告 / 更新 / 模型下载 / 通知测试）的弹窗统一走此组件，保证一致的磨砂质感。
 */
@Composable
fun DuoGlassDialog(
    onDismissRequest: () -> Unit,
    title: String,
    content: @Composable () -> Unit,
    confirmText: String = "确定",
    onConfirm: (() -> Unit)? = null,
    dismissText: String? = "取消",
    onDismiss: (() -> Unit)? = null,
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
) {
    val scroll = rememberScrollState()
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { if (dismissOnClickOutside) onDismissRequest() },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .duoGlass()
                    .duoGlassSpecular(RoundedCornerShape(28.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* 拦截点击穿透，阻止冒泡到外层关闭 */ }
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scroll),
                ) { content() }
                if (onConfirm != null || onDismiss != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onDismiss != null && dismissText != null) {
                            TextButton(onClick = { onDismiss(); onDismissRequest() }) {
                                Text(dismissText, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (onConfirm != null) {
                            TextButton(onClick = { onConfirm(); onDismissRequest() }) {
                                Text(confirmText, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}
