// Adapted from SideKey / Kyant Backdrop for ShizukuNext; modified namespace and compatibility.
package com.moyun.ui.liquid.backdrop.effects

import androidx.compose.ui.graphics.RenderEffect
import com.moyun.ui.liquid.backdrop.BackdropEffectScope
import com.moyun.ui.liquid.backdrop.RuntimeShader
import com.moyun.ui.liquid.backdrop.internal.RuntimeShaderEffect
import com.moyun.ui.liquid.backdrop.internal.chain
import com.moyun.ui.liquid.backdrop.isRenderEffectSupported
import com.moyun.ui.liquid.backdrop.isRuntimeShaderSupported
import org.intellij.lang.annotations.Language
import kotlin.contracts.ExperimentalContracts

fun BackdropEffectScope.effect(effect: RenderEffect) {
    if (!isRenderEffectSupported()) return

    renderEffect = renderEffect.chain(effect)
}

@OptIn(ExperimentalContracts::class)
fun BackdropEffectScope.runtimeShaderEffect(
    key: String,
    @Language("AGSL") shaderString: String,
    uniformShaderName: String,
    block: RuntimeShader.() -> Unit
) {
    if (!isRuntimeShaderSupported()) return

    val effect =
        RuntimeShaderEffect(
            runtimeShader = obtainRuntimeShader(key, shaderString).apply(block),
            uniformShaderName = uniformShaderName
        )
    renderEffect = renderEffect.chain(effect)
}
