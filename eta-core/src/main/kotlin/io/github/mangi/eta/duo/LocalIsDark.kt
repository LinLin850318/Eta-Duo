package io.github.mangi.eta.duo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** 与 MoYunLog 对齐：当前是否为暗色主题，供液态玻璃引擎选择表面色与光效。 */
val LocalIsDark = staticCompositionLocalOf { true }
