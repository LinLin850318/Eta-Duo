package io.github.mangi.eta.ui.voice

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.mangi.eta.agent.voice.SpeechDeviceDetection
import io.github.mangi.eta.ui.components.EtaPreference
import io.github.mangi.eta.ui.components.EtaPreferenceGroup
import io.github.mangi.eta.ui.components.EtaPreferenceGroupTitle

/**
 * 设备服务检测分组：列出设备上实际存在的语音识别服务 / TTS 引擎及默认项。
 * 让用户在选择「系统」识别/合成前，能确认设备是否提供对应服务与语言模型。
 */
@Composable
internal fun SpeechDeviceSection(recognition: Boolean) {
    val context = LocalContext.current
    val detection = remember { SpeechDeviceDetection.detect(context) }
    val title = if (recognition) "设备识别服务检测" else "设备 TTS 引擎检测"
    Column {
        EtaPreferenceGroupTitle(title)
        EtaPreferenceGroup {
            if (recognition) {
                EtaPreference(
                    title = "默认识别服务",
                    summary = detection.defaultRecognition,
                    enabled = false,
                )
                EtaPreference(
                    title = "离线识别（on-device）",
                    summary = if (detection.onDeviceRecognitionAvailable)
                        "可用（设备已安装离线语言模型）"
                    else
                        "不可用（设备未提供离线识别语言模型）",
                    enabled = false,
                )
                if (detection.recognitionServices.isEmpty()) {
                    EtaPreference(
                        title = "未检测到识别服务",
                        summary = "设备未安装任何语音识别服务，建议选择云端识别或安装语音识别引擎",
                        enabled = false,
                    )
                } else {
                    detection.recognitionServices.forEach { entry ->
                        EtaPreference(
                            title = entry.label + if (entry.isDefault) "（默认）" else "",
                            summary = entry.component + if (entry.isSystem) " · 系统" else "",
                            enabled = false,
                        )
                    }
                }
            } else {
                EtaPreference(
                    title = "默认 TTS 引擎",
                    summary = detection.defaultTts,
                    enabled = false,
                )
                if (detection.ttsEngines.isEmpty()) {
                    EtaPreference(
                        title = "未检测到 TTS 引擎",
                        summary = "设备未安装任何语音合成引擎，建议选择云端合成或安装 TTS 引擎",
                        enabled = false,
                    )
                } else {
                    detection.ttsEngines.forEach { entry ->
                        EtaPreference(
                            title = entry.label + if (entry.isDefault) "（默认）" else "",
                            summary = entry.component + if (entry.isSystem) " · 系统" else "",
                            enabled = false,
                        )
                    }
                }
            }
        }
        SpeechNote(
            if (recognition)
                "仅列出设备上已安装并导出的识别服务；「离线识别」可用表示设备已下载离线语言模型。"
            else
                "仅列出设备上已安装并导出的 TTS 引擎；具体语言包可在系统 TTS 设置中下载。"
        )
    }
}
