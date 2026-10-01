package io.github.mangi.eta.duo

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.components.EtaCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Eta Duo · GGUF 本地推理页（P0）。
 *
 * - 扫描下载目录下的 *.gguf 模型，用户选择后本地推理；
 * - 支持系统提示词 / 温度 / top-p / 最大生成长度调节；
 * - 推理过程通过安卓实时活动（上岛）通知呈现「AI 思考/回复」；
 * - 若原生推理引擎未集成，明确提示并禁用发送，不阻断其它功能。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalModelsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val modelsDir = remember { File(context.getExternalFilesDir(null), "models") }
    val ggufFiles = remember(modelsDir) {
        (modelsDir.listFiles()?.filter { it.extension.lowercase() == "gguf" } ?: emptyList())
            .sortedBy { it.name.lowercase() }
    }

    var selectedModel by remember { mutableStateOf<File?>(null) }
    var systemPrompt by remember { mutableStateOf("你是一个运行在设备端的本地助手，回答简洁准确。") }
    var temperature by remember { mutableFloatStateOf(0.7f) }
    var topP by remember { mutableFloatStateOf(0.9f) }
    var maxTokens by remember { mutableFloatStateOf(512f) }
    var input by remember { mutableStateOf("") }
    var response by remember { mutableStateOf("") }
    var isGenerating by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = true, onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .imePadding(),
    ) {
        // 引擎状态条
        EtaCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = if (DuoLocalEngine.isAvailable) "本地推理引擎：已就绪" else "本地推理引擎：未集成",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (DuoLocalEngine.isAvailable) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
                Text(
                    text = if (DuoLocalEngine.isAvailable) {
                        "已选择模型后将完全离线推理，不上传任何数据。"
                    } else {
                        "当前版本尚未打包原生推理库（libduogguf）。模型下载与管理可用，端侧推理将在后续迭代接入。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        // 模型选择
        Text(
            text = "本地模型（${ggufFiles.size}）",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        )
        if (ggufFiles.isEmpty()) {
            EtaCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "下载目录（${modelsDir.absolutePath}）下暂无 .gguf 模型。可前往「模型」页下载 GGUF 格式模型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ggufFiles.forEach { file ->
                    val selected = selectedModel == file
                    EtaCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedModel = file },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                val sizeMb = file.length() / 1024f / 1024f
                                Text(
                                    text = "%.1f MB".format(sizeMb),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                )
                            }
                            if (selected) {
                                Text(
                                    text = "已选",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 推理参数
        Text(text = "推理参数", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
        EtaCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text("系统提示词") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
                ParamSlider(label = "温度", value = temperature, range = 0f..2f, onValue = { temperature = it })
                ParamSlider(label = "Top-P", value = topP, range = 0.05f..1f, onValue = { topP = it })
                ParamSlider(label = "最大生成长度", value = maxTokens, range = 64f..2048f, onValue = { maxTokens = it }, step = 64f)
            }
        }

        // 回复展示
        if (response.isNotEmpty()) {
            Text(text = "回复", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            EtaCard(modifier = Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Text(
                        text = response,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }

        errorMsg?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        // 输入区
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("输入消息") },
                modifier = Modifier.weight(1f),
                enabled = !isGenerating,
                minLines = 1,
                maxLines = 4,
            )
            TextButton(
                onClick = {
                    val prompt = input.trim()
                    val model = selectedModel
                    if (prompt.isEmpty() || model == null || !DuoLocalEngine.isAvailable || isGenerating) return@TextButton
                    errorMsg = null
                    response = ""
                    isGenerating = true
                    val maxTok = maxTokens.toInt()
                    scope.launch(Dispatchers.IO) {
                        try {
                            val libDir = context.applicationInfo.nativeLibraryDir
                            DuoLocalEngine.init(libDir)
                            if (DuoLocalEngine.load(model.absolutePath) != 0) throw RuntimeException("模型加载失败")
                            DuoLocalEngine.setParams(temperature, topP)
                            if (DuoLocalEngine.prepare() != 0) throw RuntimeException("上下文准备失败")
                            DuoLocalEngine.processSystemPrompt(systemPrompt)
                            DuoLocalEngine.processUserPrompt(prompt, maxTok)
                            DuoNotifications.showAiLive(context, "AI 正在思考…", "本地推理中")
                            val sb = StringBuilder()
                            var token: String?
                            var count = 0
                            do {
                                token = DuoLocalEngine.generateNextToken()
                                if (token != null) {
                                    sb.append(token)
                                    count++
                                    if (count % 8 == 0) {
                                        val text = sb.toString()
                                        withContext(Dispatchers.Main) { response = text }
                                        DuoNotifications.showAiLive(context, "AI 回复中", "已生成 $count tokens")
                                    }
                                }
                            } while (token != null && count < maxTok)
                            DuoLocalEngine.unload()
                            DuoNotifications.cancelAiLive(context)
                            withContext(Dispatchers.Main) { response = sb.toString() }
                            DuoLogger.i("DuoLocal", "本地推理完成：$count tokens")
                        } catch (t: Throwable) {
                            DuoNotifications.cancelAiLive(context)
                            DuoLocalEngine.unload()
                            withContext(Dispatchers.Main) {
                                errorMsg = "推理失败：${t.message}"
                                DuoLogger.e("DuoLocal", "推理异常：${t.message}")
                            }
                        } finally {
                            withContext(Dispatchers.Main) { isGenerating = false }
                        }
                    }
                },
                enabled = !isGenerating && DuoLocalEngine.isAvailable && selectedModel != null && input.isNotBlank(),
            ) {
                if (isGenerating) {
                    CircularProgressIndicator(modifier = Modifier.padding(8.dp), strokeWidth = 2.dp)
                } else {
                    Text("发送")
                }
            }
        }
    }
}

@Composable
private fun ParamSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValue: (Float) -> Unit,
    step: Float = 0.01f,
) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = label, style = MaterialTheme.typography.bodySmall)
            Text(
                text = if (step >= 1f) value.toInt().toString() else "%.2f".format(value),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(value = value, onValueChange = onValue, valueRange = range, steps = ((range.endInclusive - range.start) / step).toInt() - 1)
    }
}
