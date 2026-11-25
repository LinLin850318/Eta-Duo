package io.github.mangi.eta.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.duo.duoEdgeGlow
import io.github.mangi.eta.duo.duoGlass
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardColors
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.utils.PressFeedbackType

internal object EtaCardDefaults {
    val CornerRadius = 24.dp
}

/**
 * Eta Duo 玻璃开关：true 时卡片渲染为液态玻璃 + 边缘质感光效（MoYun Weather 同款）。
 *
 * 渲染策略（修复"玻璃卡片内容不可见/被裁切"问题）：
 * - 外层 [Box] 负责玻璃模糊(duoGlass) 与边缘光(duoEdgeGlow)，并裁剪到圆角；
 * - 内层 [Card] 使用透明底色，仅承载内容与点击反馈，确保文字/图标始终绘制在玻璃之上；
 * - 两个重载（普通 / 可点击）共用同一套玻璃外壳，避免一级/二级页卡片风格不一致。
 */
internal var EtaCardGlassEnabled: Boolean = true

/** 玻璃外壳：包裹任意内容，统一处理模糊 + 圆角裁剪 + 边缘光 */
@Composable
private fun EtaGlassShell(
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(EtaCardDefaults.CornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .duoGlass()
            .duoEdgeGlow(shape, intensity = 0.22f),
    ) {
        content()
    }
}

@Composable
internal fun EtaCard(
    modifier: Modifier = Modifier,
    insideMargin: PaddingValues = CardDefaults.InsideMargin,
    colors: CardColors = CardDefaults.defaultColors(),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (EtaCardGlassEnabled) {
        EtaGlassShell(modifier = modifier) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = EtaCardDefaults.CornerRadius,
                insideMargin = insideMargin,
                colors = CardDefaults.defaultColors(color = Color.Transparent),
                content = content,
            )
        }
    } else {
        Card(
            modifier = modifier,
            cornerRadius = EtaCardDefaults.CornerRadius,
            insideMargin = insideMargin,
            colors = colors,
            content = content,
        )
    }
}

@Composable
internal fun EtaCard(
    modifier: Modifier = Modifier,
    insideMargin: PaddingValues = CardDefaults.InsideMargin,
    colors: CardColors = CardDefaults.defaultColors(),
    pressFeedbackType: PressFeedbackType = PressFeedbackType.None,
    showIndication: Boolean = false,
    holdDownState: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (EtaCardGlassEnabled) {
        EtaGlassShell(modifier = modifier) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = EtaCardDefaults.CornerRadius,
                insideMargin = insideMargin,
                colors = CardDefaults.defaultColors(color = Color.Transparent),
                pressFeedbackType = pressFeedbackType,
                showIndication = showIndication,
                holdDownState = holdDownState,
                onClick = onClick,
                onLongPress = onLongPress,
                content = content,
            )
        }
    } else {
        Card(
            modifier = modifier,
            cornerRadius = EtaCardDefaults.CornerRadius,
            insideMargin = insideMargin,
            colors = colors,
            pressFeedbackType = pressFeedbackType,
            showIndication = showIndication,
            holdDownState = holdDownState,
            onClick = onClick,
            onLongPress = onLongPress,
            content = content,
        )
    }
}
