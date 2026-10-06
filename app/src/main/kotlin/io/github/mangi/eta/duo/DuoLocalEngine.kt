package io.github.mangi.eta.duo

import io.github.mangi.eta.duo.DuoLogger

/**
 * Eta Duo · 本地推理引擎门面（多后端分发，P0）。
 *
 * 按模型格式把请求分派给具体 [LocalBackend] 实现：
 *  - **GGUF** → [LlamaBackend]（llama.cpp，libduogguf 原生库，从源码交叉编译）；
 *  - **ONNX** → [OrtBackend]（ONNX Runtime Mobile，Maven AAR，覆盖全架构原生库）；
 *  - **safetensors** → 暂需先转换为 GGUF/ONNX（端上无免转换即跑的运行时），[supportsFile] 返回 false。
 *
 * 对话页只依赖本门面暴露的方法（init/load/prepare/processXxx/generateNextToken/unload/shutdown），
 * 与具体后端解耦；[isAvailable] 在任一后端可用时即为 true，[supportsFile] 用于 UI 判定某文件能否本地运行。
 *
 * 容错：原生库缺失 / ORT 不可用 / 模型格式不支持时，不会触发 [UnsatisfiedLinkError]，
 * 仅返回失败码或 false，由上层 UI 给出明确提示。
 */
object DuoLocalEngine {

    /** GGUF 后端是否可用（libduogguf 已成功加载） */
    var ggufAvailable: Boolean = false
        private set

    /** ONNX 后端是否可用（ONNX Runtime 原生库已加载） */
    var ortAvailable: Boolean = false
        private set

    /** 任一后端可用即为 true */
    val isAvailable: Boolean get() = ggufAvailable || ortAvailable

    /** 当前已加载模型所属后端；未加载为 null */
    private var currentBackend: LocalBackend? = null

    init {
        // GGUF 后端：加载原生库（失败则 gguf 不可用，但不影响 ONNX）
        ggufAvailable = try {
            System.loadLibrary("duogguf")
            DuoLogger.i("DuoLocalEngine", "GGUF 原生推理库 libduogguf 已加载")
            true
        } catch (t: Throwable) {
            DuoLogger.w("DuoLocalEngine", "GGUF 原生库未集成（libduogguf 缺失）：${t.message}")
            false
        }
        // ONNX 后端：探测 ORT 原生环境
        ortAvailable = runCatching { OrtBackend.probe() }.fold(
            onSuccess = { DuoLogger.i("DuoLocalEngine", "ONNX 推理库（ONNX Runtime）可用"); true },
            onFailure = { DuoLogger.w("DuoLocalEngine", "ONNX 推理库不可用：${it.message}"); false },
        )
        DuoLogger.i("DuoLocalEngine", "本地推理引擎初始化：gguf=$ggufAvailable, ort=$ortAvailable")
    }

    /** 按扩展名判定模型格式 */
    private fun formatOf(modelPath: String): String =
        modelPath.substringAfterLast('.', "").lowercase()

    /** 该文件是否可本地运行（GGUF 需 gguf 后端；ONNX 需 ort 后端；safetensors 暂不支持） */
    fun supportsFile(modelPath: String): Boolean = when (formatOf(modelPath)) {
        "gguf" -> ggufAvailable
        "onnx" -> ortAvailable
        else -> false
    }

    /** 初始化引擎，nativeLibDir 为 native 库所在目录（通常为应用 lib 路径） */
    fun init(nativeLibDir: String): Int {
        // 后端各自的全局状态在 load 时惰性建立；此处仅做一次 libduogguf 加载兜底
        if (!ggufAvailable) {
            ggufAvailable = try {
                System.loadLibrary("duogguf"); true
            } catch (_: Throwable) { false }
        }
        return 0
    }

    /** 加载模型，按格式分派后端；返回 0 表示成功 */
    fun load(modelPath: String): Int {
        val backend = when (formatOf(modelPath)) {
            "gguf" -> LlamaBackend
            "onnx" -> OrtBackend
            else -> {
                DuoLogger.w("DuoLocalEngine", "不支持的本地模型格式：$modelPath")
                return -1
            }
        }
        if (!supportsFile(modelPath)) {
            DuoLogger.w("DuoLocalEngine", "对应后端不可用，无法加载：$modelPath")
            return -1
        }
        val rc = backend.load(modelPath)
        currentBackend = if (rc == 0) backend else null
        return rc
    }

    fun prepare(): Int = currentBackend?.prepare() ?: -1
    fun setParams(temp: Float, topP: Float) = currentBackend?.setParams(temp, topP)
    fun processSystemPrompt(systemPrompt: String): Int = currentBackend?.processSystemPrompt(systemPrompt) ?: -1
    fun processUserPrompt(userPrompt: String, predictLength: Int): Int =
        currentBackend?.processUserPrompt(userPrompt, predictLength) ?: -1

    fun generateNextToken(): String? = currentBackend?.generateNextToken()

    fun unload(): Int {
        val rc = currentBackend?.unload() ?: 0
        currentBackend = null
        return rc
    }

    fun shutdown(): Int {
        runCatching { LlamaBackend.shutdown() }
        runCatching { OrtBackend.shutdown() }
        currentBackend = null
        return 0
    }
}
