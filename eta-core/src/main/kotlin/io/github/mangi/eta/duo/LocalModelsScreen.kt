package io.github.mangi.eta.duo

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
fun LocalModelsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 用 refreshTick 触发导入后重新扫描；v0.1.5 起扫描统一模型库
    // （公共目录 Download/EtaDuo/models + 旧版本私有目录，兼容历史下载）
    var refreshTick by remember { mutableIntStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    // v0.1.6：展示全部本地模型（GGUF / ONNX 等），不再仅限 GGUF；
    // 非 GGUF 仍列出但标注「本地推理引擎（GGUF）暂不支持该格式」，避免「因格式不对无法选择」。
    val allModels = remember(refreshTick) {
        runCatching { DuoModelStore.listAll(context) }
            .onFailure { DuoLogger.e("LocalModels", "扫描本地模型失败：${it.message}") }
            .getOrDefault(emptyList())
    }

    /** 取模型扩展名（小写，不含点） */
    fun modelExt(name: String): String = name.substringAfterLast('.', "").lowercase()

    // SAF 多选导入：用 */* 让用户从任意位置（下载/文件管理器等）选择，按扩展名过滤。
    // v0.1.16：放开全格式——接受 GGUF / ONNX / safetensors 等模型文件，以及同目录的
    // config.json / tokenizer.json 等伴随文件（多选后统一落公共目录，使 safetensors 端上直跑可找到 config）。
    // 导入失败回退为旧私有目录，绝不丢文件。
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            importing = true
            scope.launch(Dispatchers.IO) {
                var imported = 0
                var skipped = 0
                uris.forEach { uri ->
                    val rawName = runCatching {
                        uri.lastPathSegment?.substringAfterLast('/')?.let { Uri.decode(it) }
                    }.getOrNull()
                    val baseName = rawName?.substringBefore('?')?.substringAfterLast('/')?.trim()
                    val name = if (baseName.isNullOrBlank()) "imported_$imported" else baseName
                    val lower = name.lowercase()
                    val isModel = lower.endsWith(".gguf") || lower.endsWith(".onnx") ||
                        lower.endsWith(".safetensors") || lower.endsWith(".pt") ||
                        lower.endsWith(".bin") || lower.endsWith(".pth") || lower.endsWith(".ckpt")
                    val isCompanion = lower.endsWith(".json")
                    if (!isModel && !isCompanion) {
                        skipped++
                        DuoLogger.w("LocalModels", "跳过非模型文件：$name")
                        return@forEach
                    }
                    try {
                        val ok = context.contentResolver.openInputStream(uri)?.use { input ->
                            DuoModelStore.insertFromStream(context, input, name) != null
                        } ?: false
                        if (!ok) {
                            // 回退：写入旧私有目录
                            val dest = File(DuoModelStore.legacyDir(context), name)
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                dest.outputStream().use { out -> input.copyTo(out) }
                            }
                        }
                        imported++
                        DuoLogger.i("LocalModels", "已导入：$name")
                    } catch (e: Exception) {
                        skipped++
                        DuoLogger.e("LocalModels", "导入失败 $name：${e.message}")
                    }
                }
                DuoLogger.i("LocalModels", "本地导入完成：成功 $imported，跳过 $skipped")
                withContext(Dispatchers.Main) {
                    importing = false
                    refreshTick++
                }
            }
        }
    }

    var selectedModel by remember { mutableStateOf<DuoModelStore.LocalModel?>(null) }
    var systemPrompt by remember { mutableStateOf("你是一个运行在设备端的本地助手，回答简洁准确。") }
    var temperature by remember { mutableFloatStateOf(0.7f) }
    var topP by remember { mutableFloatStateOf(0.9f) }
    var maxTokens by remember { mutableFloatStateOf(512f) }
    var input by remember { mutableStateOf("") }
    var response by remember { mutableStateOf("") }
    var isGenerating by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val dockBottomSpace = rememberDuoDockBottomSpace()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .imePadding(),
    ) {
        DuoPageHeader(title = "本地推理", modifier = Modifier.padding(horizontal = 0.dp))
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
                Text(
                    text = "本地模型（${allModels.size}）",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = {
                    importing = true
                    importLauncher.launch(arrayOf("*/*"))
                },
                enabled = !importing,
            ) {
                if (importing) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(end = 6.dp).then(Modifier.size(16.dp)),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        Icons.Rounded.FileUpload,
                        null,
                        modifier = Modifier.size(18.dp).padding(end = 4.dp),
                    )
                }
                Text("导入模型")
            }
        }
        if (allModels.isEmpty()) {
            EtaCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "暂无本地模型（已扫描公共目录 ${DuoModelStore.RELATIVE_DIR} 与历史私有目录）。" +
                        "可前往「模型」页下载，或点右上角「导入模型」从本机任意位置选择 GGUF / ONNX / safetensors 等模型（含 config.json / tokenizer.json 伴随文件一并导入）。",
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
                allModels.forEach { model ->
                    val selected = selectedModel == model
                    val runnable = io.github.mangi.eta.duo.DuoLocalEngine.supportsFile(model.fileName)
                    val ext = modelExt(model.fileName)
                    EtaCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedModel = model },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = model.fileName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    Text(
                                        text = buildString {
                                            append(DuoNotifications.formatBytes(model.sizeBytes))
                                            append(" · ")
                                            append(if (runnable) "${model.formatLabel}（可本地推理）" else "${ext.uppercase()}（引擎暂不支持）")
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (runnable) {
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                        } else {
                                            MaterialTheme.colorScheme.error
                                        },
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
                    if (!DuoLocalEngine.isAvailable) {
                        errorMsg = "本地推理引擎尚未集成（libduogguf 未打包），无法进行离线推理；请在后续版本体验。"
                        return@TextButton
                    }
                    if (prompt.isEmpty() || model == null || isGenerating) return@TextButton
                    errorMsg = null
                    response = ""
                    isGenerating = true
                    val maxTok = maxTokens.toInt()
                    scope.launch(Dispatchers.IO) {
                        try {
                            val libDir = context.applicationInfo.nativeLibraryDir
                            DuoLocalEngine.init(libDir)
                            // v0.1.5：公共库/私有目录统一解析为可读路径（必要时拷贝到 cache），再交给引擎
                            val resolved = DuoModelStore.resolveReadableFile(context, model)
                                ?: throw RuntimeException("模型文件不可读：${model.fileName}")
                            // v0.1.16：内容嗅探真实格式（导入的非常规扩展名也能正确路由）
                            if (!io.github.mangi.eta.duo.DuoLocalEngine.supportsFile(resolved.absolutePath)) {
                                val fmt = model.formatExt.uppercase().ifBlank { "未知" }
                                throw RuntimeException(
                                    when {
                                        model.isGguf -> "GGUF 后端未集成，无法加载；请在后续版本体验。"
                                        model.isOnnx -> "ONNX 后端未集成，无法加载；请在后续版本体验。"
                                        model.isSafetensors -> "Safetensors 端上直跑引擎未集成，无法加载；请在后续版本体验。"
                                        else -> "当前引擎暂不支持 $fmt 格式，无法加载。"
                                    }
                                )
                            }
                            if (DuoLocalEngine.load(resolved.absolutePath) != 0) throw RuntimeException("模型加载失败：${DuoLocalEngine.lastError()}")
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
                                DuoLogger.e("DuoLocal", "推理异常：${t.message}\n${t.stackTraceToString()}")
                            }
                        } finally {
                            withContext(Dispatchers.Main) { isGenerating = false }
                        }
                    }
                },
                enabled = !isGenerating && DuoLocalEngine.isAvailable && selectedModel != null &&
                    io.github.mangi.eta.duo.DuoLocalEngine.supportsFile(selectedModel!!.fileName) && input.isNotBlank(),
            ) {
                if (isGenerating) {
                    CircularProgressIndicator(modifier = Modifier.padding(8.dp), strokeWidth = 2.dp)
                } else {
                    Text("发送")
                }
            }
        }
        // 底部占位，避免悬浮 Dock 遮挡输入区
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = dockBottomSpace),
        )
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
