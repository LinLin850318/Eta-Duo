package io.github.mangi.eta.agent.voice

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * 设备语音能力检测结果。
 *
 * 供语音识别 / 语音合成页在不进入测试的前提下，直接列出设备上可用的：
 * - 语音识别服务（含系统配置的默认服务、系统服务、本应用服务）；
 * - 离线（on-device）识别能力；
 * - TTS 引擎（系统默认 TTS、各引擎）。
 *
 * 之前的页面只让用户选择「系统/云端」，却不检测设备是否真的存在对应服务与语言模型，
 * 导致选了「系统」却无法识别 / 无法合成。这里统一探测并展示。
 */
internal object SpeechDeviceDetection {

    data class Entry(
        val label: String,
        val packageName: String,
        val component: String,
        val isSystem: Boolean,
        val isDefault: Boolean,
    )

    data class Result(
        val recognitionServices: List<Entry>,
        val defaultRecognition: String,
        val onDeviceRecognitionAvailable: Boolean,
        val ttsEngines: List<Entry>,
        val defaultTts: String,
    ) {
        val hasExternalRecognition: Boolean get() = recognitionServices.isNotEmpty()
    }

    fun detect(context: Context): Result {
        val appContext = context.applicationContext
        val ownPackage = appContext.packageName

        val configuredRecognition = Settings.Secure.getString(
            appContext.contentResolver,
            "voice_recognition_service",
        )?.let { android.content.ComponentName.unflattenFromString(it) }

        val recognitionServices = appContext.packageManager.queryIntentServices(
            Intent(RecognitionService.SERVICE_INTERFACE),
            PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
        ).mapNotNull { resolveInfo ->
            val info = resolveInfo.serviceInfo ?: return@mapNotNull null
            val component = android.content.ComponentName(info.packageName, info.name)
            Entry(
                label = loadLabel(appContext, resolveInfo, info.packageName),
                packageName = info.packageName,
                component = component.flattenToShortString(),
                isSystem = (info.applicationInfo?.flags ?: 0) and
                    android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0,
                isDefault = component == configuredRecognition,
            )
        }.distinctBy { it.component }.sortedByDescending { it.isDefault }

        val defaultTtsComponent = Settings.Secure.getString(
            appContext.contentResolver,
            "tts_default_synth",
        )
        val ttsEngines = appContext.packageManager.queryIntentServices(
            Intent(TTS_SERVICE_ACTION),
            PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
        ).mapNotNull { resolveInfo ->
            val info = resolveInfo.serviceInfo ?: return@mapNotNull null
            val component = android.content.ComponentName(info.packageName, info.name)
            Entry(
                label = loadLabel(appContext, resolveInfo, info.packageName),
                packageName = info.packageName,
                component = component.flattenToShortString(),
                isSystem = (info.applicationInfo?.flags ?: 0) and
                    android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0,
                isDefault = info.packageName == defaultTtsComponent,
            )
        }.distinctBy { it.component }.sortedByDescending { it.isDefault }

        return Result(
            recognitionServices = recognitionServices,
            defaultRecognition = configuredRecognition?.flattenToShortString()
                ?: recognitionServices.firstOrNull { it.isSystem }?.component
                ?: "未配置",
            onDeviceRecognitionAvailable =
                SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext),
            ttsEngines = ttsEngines,
            defaultTts = defaultTtsComponent ?: ttsEngines.firstOrNull { it.isSystem }?.packageName
                ?: "未配置",
        )
    }

    private fun loadLabel(context: Context, resolveInfo: ResolveInfo, fallback: String): String =
        runCatching {
            resolveInfo.loadLabel(context.packageManager)?.toString().orEmpty()
        }.getOrDefault("").ifBlank { fallback }

    private const val TTS_SERVICE_ACTION = "android.intent.action.TTS_SERVICE"
}
