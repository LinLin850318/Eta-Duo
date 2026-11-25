package io.github.mangi.eta.agent.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

internal object SystemSpeechRecognizer {
    internal data class Source(val component: ComponentName?, val systemDefault: Boolean = false) {
        val label: String
            get() = when {
                component != null -> component.flattenToShortString()
                systemDefault -> "system_default"
                else -> "on_device"
            }
    }

    /** 系统默认识别器标记：不指定 component，由系统解析 voice_recognition_service 默认服务 */
    internal val SYSTEM_DEFAULT = Source(component = null, systemDefault = true)

    internal data class Selection(val recognizer: SpeechRecognizer, val source: Source)

    fun create(context: Context): SpeechRecognizer? = select(context)?.recognizer

    fun select(context: Context): Selection? {
        val appContext = context.applicationContext
        resolveExternalService(appContext)?.let { component ->
            return Selection(SpeechRecognizer.createSpeechRecognizer(appContext, component), Source(component))
        }
        // v0.1.7：设备声明了语音识别能力、但外部服务被过滤条件拒之门外时，
        // 回退到系统默认识别器（由系统解析 voice_recognition_service，兼容各厂商 ROM 的私有实现）。
        // 此前只看 isOnDeviceRecognitionAvailable，导致有服务却报「设备上没有可用的语音识别服务」。
        if (SpeechRecognizer.isRecognitionAvailable(appContext)) {
            return Selection(SpeechRecognizer.createSpeechRecognizer(appContext), SYSTEM_DEFAULT)
        }
        // v0.1.21：部分国产 ROM（无 GMS）会误报 isRecognitionAvailable=false，却仍存在可用默认识别器。
        // 即便布尔为 false 也尝试创建一次；失败由调用方错误回调兜底，不会比直接返回 null 更糟。
        runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull()
            ?.let { return Selection(it, SYSTEM_DEFAULT) }
        // 最后回退到 on-device 识别器（若设备支持）。
        return if (SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
            Selection(SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext), Source(null))
        } else {
            null
        }
    }

    fun create(context: Context, source: Source): SpeechRecognizer =
        when {
            source.component != null ->
                SpeechRecognizer.createSpeechRecognizer(context.applicationContext, source.component)
            source.systemDefault ->
                SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            else ->
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext)
        }

    internal fun resolveExternalService(context: Context): ComponentName? {
        val configured = Settings.Secure.getString(
            context.contentResolver,
            VOICE_RECOGNITION_SERVICE,
        )?.let(ComponentName::unflattenFromString)
        val services = context.packageManager.queryIntentServices(
            Intent(RecognitionService.SERVICE_INTERFACE),
            PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
        )
        return selectExternalService(services, context.packageName, configured)
    }

    internal fun selectExternalService(
        services: List<ResolveInfo>,
        ownPackage: String,
        configured: ComponentName?,
    ): ComponentName? = services
            .asSequence()
            .mapNotNull { it.serviceInfo }
            // v0.1.7：受 BIND_SPEECH_RECOGNITION_SERVICE 权限保护的厂商服务常以 exported=false
            // 声明（由系统进程绑定，权限门禁即安全边界），不再因 exported 误杀；
            // 仅凭 voice_recognition_service 配置选中的服务仍要求 exported=true。
            .filter {
                it.packageName != ownPackage && it.enabled &&
                    it.applicationInfo?.enabled != false
            }
            .filter {
                val component = ComponentName(it.packageName, it.name)
                val hasBindPermission =
                    it.permission == "android.permission.BIND_SPEECH_RECOGNITION_SERVICE"
                when {
                    hasBindPermission -> true
                    component == configured -> it.exported
                    // v0.1.29：部分国产 ROM 的私有识别服务未声明 BIND 权限、但 exported=true
                    // 且随 ROM 预置（系统应用或更新的系统应用）。此前这类服务被整体滤掉，
                    // 表现为「设备有语音识别却提示无服务」；这里按系统应用放行。
                    it.exported && it.applicationInfo.isSystemApp() -> true
                    else -> false
                }
            }
            .sortedWith(
                compareByDescending<android.content.pm.ServiceInfo> {
                    ComponentName(it.packageName, it.name) == configured
                }.thenByDescending {
                    (it.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0
                },
            )
            .map { ComponentName(it.packageName, it.name) }
            .firstOrNull()

    private const val VOICE_RECOGNITION_SERVICE = "voice_recognition_service"

    /** 系统预置应用（含被 OTA 更新过的系统应用）。 */
    private fun ApplicationInfo?.isSystemApp(): Boolean {
        if (this == null) return false
        val flags = flags
        return flags and ApplicationInfo.FLAG_SYSTEM != 0 ||
            flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
    }
}
