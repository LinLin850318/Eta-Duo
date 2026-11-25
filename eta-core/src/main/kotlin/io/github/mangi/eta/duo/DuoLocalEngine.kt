package io.github.mangi.eta.duo

import io.github.mangi.eta.duo.DuoLogger

/**
 * Eta Duo · 本地推理引擎门面（多后端分发，P0）。
 *
 * 按模型格式把请求分派给具体 [LocalBackend] 实现：
 *  - **GGUF** → [LlamaBackend]（llama.cpp，libduogguf 原生库，从源码交叉编译）；
 *  - **ONNX** → [OrtBackend]（ONNX Runtime Mobile，Maven AAR，覆盖全架构原生库）；
 *  - **safetensors** → [SafetensorsBackend]（自研 Llama 前向引擎，libsafetensors 原生库，直读 .safetensors 免转换端上即跑）。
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

    /** safetensors 后端是否可用（libsafetensors 已成功加载） */
    var safetensorsAvailable: Boolean = false
        private set

    /** 任一后端可用即为 true */
    val isAvailable: Boolean get() = ggufAvailable || ortAvailable || safetensorsAvailable

    /** 当前已加载模型所属后端；未加载为 null */
    private var currentBackend: LocalBackend? = null

    /** 最近一次加载/推理失败的人类可读原因（调用方在 load!=0 后可读取，用于 UI 提示） */
    var lastErrorMsg: String = ""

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
        // safetensors 后端：加载自研 Llama 前向引擎原生库（失败则不可用，不影响其它后端）
        safetensorsAvailable = try {
            System.loadLibrary("safetensors")
            DuoLogger.i("DuoLocalEngine", "safetensors 原生推理库 libsafetensors 已加载")
            true
        } catch (t: Throwable) {
            DuoLogger.w("DuoLocalEngine", "safetensors 原生库未集成（libsafetensors 缺失）：${t.message}")
            false
        }
        DuoLogger.i("DuoLocalEngine", "本地推理引擎初始化：gguf=$ggufAvailable, ort=$ortAvailable, safetensors=$safetensorsAvailable")
    }

    /** 按扩展名取格式（小写，不含点） */
    private fun formatOf(modelPath: String): String =
        modelPath.substringAfterLast('.', "").lowercase()

    /**
     * 按内容嗅探真实格式（覆盖导入文件扩展名不规范的情况）：
     *  - GGUF：文件头 4 字节为 "GGUF"；
     *  - safetensors：前 8 字节小端 uint64 头长度，其后 JSON 以 '{' 开头；
     *  - ONNX：protobuf 无可靠魔数，回退到扩展名 .onnx；
     * 扩展名已知（gguf/onnx/safetensors）直接返回，避免无谓 I/O。
     */
    fun sniffFormat(modelPath: String): String {
        val ext = formatOf(modelPath)
        if (ext in setOf("gguf", "onnx", "safetensors")) return ext
        runCatching {
            val f = java.io.RandomAccessFile(modelPath, "r")
            try {
                val head = ByteArray(8)
                val n = f.read(head)
                if (n >= 4 && head[0] == 'G'.code.toByte() && head[1] == 'G'.code.toByte() &&
                    head[2] == 'U'.code.toByte() && head[3] == 'F'.code.toByte()
                ) return "gguf"
                if (n >= 8) {
                    var hl: Long = 0
                    for (i in 0..7) hl = hl or (head[i].toUByte().toLong() shl (8 * i))
                    if (hl in 1..(50L * 1024 * 1024)) {
                        val hdr = ByteArray(hl.toInt())
                        if (f.read(hdr) == hl.toInt()) {
                            val first = hdr.dropWhile {
                                it == ' '.code.toByte() || it == '\n'.code.toByte() ||
                                    it == '\r'.code.toByte() || it == '\t'.code.toByte()
                            }.firstOrNull()
                            if (first == '{'.code.toByte()) return "safetensors"
                        }
                    }
                }
            } finally { f.close() }
        }
        return ext
    }

    /** 该文件是否可本地运行（GGUF 需 gguf 后端；ONNX 需 ort 后端；safetensors 需 safetensors 后端） */
    fun supportsFile(modelPath: String): Boolean = when (sniffFormat(modelPath)) {
        "gguf" -> ggufAvailable
        "onnx" -> ortAvailable
        "safetensors" -> safetensorsAvailable
        else -> false
    }

    /** 初始化引擎，nativeLibDir 为 native 库所在目录（通常为应用 lib 路径） */
    fun init(nativeLibDir: String): Int {
        // 后端各自的全局状态在 load 时惰性建立；此处仅做原生库加载兜底
        if (!ggufAvailable) {
            ggufAvailable = try {
                System.loadLibrary("duogguf"); true
            } catch (_: Throwable) { false }
        }
        if (!safetensorsAvailable) {
            safetensorsAvailable = try {
                System.loadLibrary("safetensors"); true
            } catch (_: Throwable) { false }
        }
        // GGUF 后端必须显式初始化（llama.cpp 要求加载模型前 llama_backend_init，
        // 内部 ggml_backend_load_all；漏掉会导致所有 GGUF load 失败）。
        // C++ 侧 load 已加幂等 ensureBackend 兜底，此处显式调用以匹配官方范式并确保 Ready。
        if (ggufAvailable) {
            runCatching { LlamaJni.init(nativeLibDir) }
                .onFailure { DuoLogger.w("DuoLocalEngine", "GGUF 后端初始化异常（load 时惰性重试）：${it.message}") }
        }
        return 0
    }

    /** 加载模型，按格式（扩展名或内容嗅探）分派后端；返回 0 表示成功，非 0 时 [lastError] 给出原因 */
    fun load(modelPath: String): Int {
        val fmt = sniffFormat(modelPath)
        val backend: LocalBackend = when (fmt) {
            "gguf" -> LlamaBackend
            "onnx" -> OrtBackend
            "safetensors" -> SafetensorsBackend
            else -> {
                lastErrorMsg = "不支持的本地模型格式：${fmt.ifBlank { "未知" }}（引擎仅支持 GGUF / ONNX / safetensors）"
                DuoLogger.w("DuoLocalEngine", lastErrorMsg)
                return -1
            }
        }
        if (!supportsFile(modelPath)) {
            lastErrorMsg = when (fmt) {
                "gguf" -> "GGUF 后端未集成（libduogguf 原生库缺失），无法加载"
                "onnx" -> "ONNX 后端未集成（ONNX Runtime 不可用），无法加载"
                "safetensors" -> "safetensors 后端未集成（libsafetensors 原生库缺失），无法加载"
                else -> "对应后端不可用，无法加载：$modelPath"
            }
            DuoLogger.w("DuoLocalEngine", lastErrorMsg)
            return -1
        }
        val rc = backend.load(modelPath)
        if (rc != 0) {
            lastErrorMsg = when (backend) {
                is OrtBackend -> OrtBackend.lastError.ifBlank { "ONNX 模型加载失败" }
                is LlamaBackend -> LlamaBackend.lastError.ifBlank { "GGUF 模型加载失败" }
                is SafetensorsBackend -> SafetensorsBackend.lastError.ifBlank { "safetensors 模型加载失败" }
                else -> "模型加载失败"
            }
            DuoLogger.w("DuoLocalEngine", "模型加载失败：$lastErrorMsg")
        } else {
            lastErrorMsg = ""
            currentBackend = backend
        }
        currentBackend = if (rc == 0) backend else null
        return rc
    }

    /** 读取最近一次失败原因（用于 UI 精确提示，避免笼统的「模型加载失败」） */
    fun lastError(): String = lastErrorMsg

    fun prepare(): Int = currentBackend?.prepare() ?: -1
    fun setParams(temp: Float, topP: Float) = currentBackend?.setParams(temp, topP)
    fun processSystemPrompt(systemPrompt: String): Int = currentBackend?.processSystemPrompt(systemPrompt) ?: -1
    fun processUserPrompt(userPrompt: String, predictLength: Int): Int =
        currentBackend?.processUserPrompt(userPrompt, predictLength) ?: -1

    fun generateNextToken(): String? = currentBackend?.generateNextToken()

    /** v0.1.30：多轮对话入口（按家族模板整体渲染）；不支持的后端自动回退单轮路径 */
    fun processConversation(historyBlob: String, userPrompt: String, predictLength: Int): Int =
        currentBackend?.processConversation(historyBlob, userPrompt, predictLength) ?: -1

    /** 清空对话历史 */
    fun resetConversation(): Int = currentBackend?.resetConversation() ?: 0

    /** 当前模型家族标识（deepseek/qwen/kimi/gpt/generic），未加载为空串 */
    fun familyInfo(): String = currentBackend?.familyInfo() ?: ""

    fun unload(): Int {
        val rc = currentBackend?.unload() ?: 0
        currentBackend = null
        return rc
    }

    fun shutdown(): Int {
        runCatching { LlamaBackend.shutdown() }
        runCatching { OrtBackend.shutdown() }
        runCatching { SafetensorsBackend.shutdown() }
        currentBackend = null
        return 0
    }
}
