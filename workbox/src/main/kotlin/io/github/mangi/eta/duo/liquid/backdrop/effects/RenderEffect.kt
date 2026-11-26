// Adapted from SideKey / Kyant Backdrop for ShizukuNext; modified namespace and compatibility.
package io.github.mangi.eta.duo.liquid.backdrop.effects

import androidx.compose.ui.graphics.RenderEffect
import io.github.mangi.eta.duo.liquid.backdrop.BackdropEffectScope
import io.github.mangi.eta.duo.liquid.backdrop.RuntimeShader
import io.github.mangi.eta.duo.liquid.backdrop.internal.RuntimeShaderEffect
import io.github.mangi.eta.duo.liquid.backdrop.internal.chain
import io.github.mangi.eta.duo.liquid.backdrop.isRenderEffectSupported
import io.github.mangi.eta.duo.liquid.backdrop.isRuntimeShaderSupported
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
