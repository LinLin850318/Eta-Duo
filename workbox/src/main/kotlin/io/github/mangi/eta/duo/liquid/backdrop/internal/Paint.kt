// Adapted from SideKey / Kyant Backdrop for ShizukuNext; modified namespace and compatibility.
package io.github.mangi.eta.duo.liquid.backdrop.internal

import android.graphics.BlurMaskFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.nativePaint
import io.github.mangi.eta.duo.liquid.backdrop.RuntimeShader
import io.github.mangi.eta.duo.liquid.backdrop.asAndroidRuntimeShader

internal fun Paint.blur(radius: Float) {
    this.nativePaint.maskFilter =
        if (radius > 0f) BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)
        else null
}

internal fun Paint.setRuntimeShader(runtimeShader: RuntimeShader?) {
    this.nativePaint.shader = runtimeShader?.asAndroidRuntimeShader()
}
