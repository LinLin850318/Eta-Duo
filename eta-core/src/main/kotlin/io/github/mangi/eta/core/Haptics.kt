package io.github.mangi.eta.core

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * 原生震感波形封装（免鉴权，系统 API）。
 *
 * 基础点击/双击/重按与自定义波形、单次脉冲均走 [VibrationEffect]；
 * API 26 以下自动回退（不振动）。厂商高级波形（小米 MiHaptic、OPPO HyperBoost 等）
 * 需各自鉴权 SDK，不在本封装范围。需 Manifest 声明 `VIBRATE` 权限。
 */
object Haptics {

    private fun vibrator(context: Context): Vibrator? {
        val app = context.applicationContext
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    fun click(context: Context) = predefined(context, VibrationEffect.EFFECT_CLICK)
    fun doubleClick(context: Context) = predefined(context, VibrationEffect.EFFECT_DOUBLE_CLICK)
    fun heavy(context: Context) = predefined(context, VibrationEffect.EFFECT_HEAVY_CLICK)

    private fun predefined(context: Context, effectId: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val v = vibrator(context) ?: return
        runCatching { v.vibrate(VibrationEffect.createPredefined(effectId)) }
    }

    /**
     * 自定义波形。
     * @param timings    交替启停时长（ms），偶数位关、奇数位开
     * @param amplitudes 与 timings 等长，幅度 0..255
     * @param repeat     重复下标，-1 表示不循环
     */
    fun waveform(context: Context, timings: LongArray, amplitudes: IntArray, repeat: Int = -1) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val v = vibrator(context) ?: return
        runCatching { v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, repeat)) }
    }

    /** 单次脉冲。 */
    fun oneShot(context: Context, durationMs: Long, amplitude: Int = VibrationEffect.DEFAULT_AMPLITUDE) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val v = vibrator(context) ?: return
        runCatching { v.vibrate(VibrationEffect.createOneShot(durationMs, amplitude)) }
    }

    /** 视图自带的低开销触感反馈（走 View 机制，不要求 VIBRATE 权限）。 */
    fun viewClick(view: View) {
        runCatching { view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }
    }
}
