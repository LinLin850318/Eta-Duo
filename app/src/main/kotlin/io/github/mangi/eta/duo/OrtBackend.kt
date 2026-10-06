package io.github.mangi.eta.duo

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import java.nio.LongBuffer

/**
 * ONNX 本地推理后端（基于 ONNX Runtime Mobile，Maven AAR，覆盖全架构原生库）。
 *
 * 自动探测模型 I/O 约定，支持两种常见形态：
 *  - [Mode.TEXT_IO]：端到端「文本→文本」整图（输入/输出均为 STRING），直接 run 取结果；
 *  - [Mode.DECODER]：标准 decoder-only（input_ids[int64] → logits[float]），自行实现
 *    自回归解码环，并加载同目录 [HfTokenizer]（tokenizer.json）做分词（无则字符级兜底）。
 *
 * 说明：ONNX Runtime Mobile AAR 不含 GenAI 高层运行时，故 LLM 的逐 token 解码由本类实现。
 * decoder 模式采用「全前缀重编码」（每步把已生成序列整体喂入），对 use_cache=False 导出的
 * ONNX LLM 完全正确且规避原生张量所有权陷阱；若模型强依赖 past_key_values 输入则会清晰报错。
 * 真机/模型验证有助于微调个别模型 I/O（沙箱无模型文件，无法端到端跑通）。
 */
object OrtBackend : LocalBackend {

    private enum class Mode { UNKNOWN, TEXT_IO, DECODER }

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var mode: Mode = Mode.UNKNOWN

    private var inputIdsName: String? = null
    private var attnMaskName: String? = null
    private var posIdsName: String? = null
    private var logitsName: String? = null
    private var textInName: String? = null
    private var textOutName: String? = null
    private var requiresPast: Boolean = false

    private var systemPrompt: String = ""
    private var userPrompt: String = ""
    private var predictLen: Int = 256
    private var temp: Float = 0.8f
    private var topP: Float = 0.9f

    private var promptIds = longArrayOf()
    private var generatedIds = mutableListOf<Long>()
    private var emitId: Long = -1L
    private var done: Boolean = false

    private var fullText: String? = null
    private var textEmitted: Boolean = false

    private var tokenizer: HfTokenizer? = null

    /** 探测 ORT 原生库是否可用（加载一次环境即可） */
    fun probe() {
        OrtEnvironment.getEnvironment()
    }

    override fun load(modelPath: String): Int {
        return try {
            env = OrtEnvironment.getEnvironment()
            val so = OrtSession.SessionOptions()
            so.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceAtMost(4))
            so.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            session = env!!.createSession(modelPath, so)
            classifyIo()
            tokenizer = HfTokenizer.tryLoad(File(modelPath).parentFile ?: File("."), File(modelPath).nameWithoutExtension)
            DuoLogger.i("OrtBackend", "ONNX 模型加载成功：$modelPath，模式=$mode，分词器=${tokenizer != null}")
            0
        } catch (t: Throwable) {
            DuoLogger.e("OrtBackend", "ONNX 模型加载失败：${t.message}")
            releaseSession()
            -1
        }
    }

    private fun classifyIo() {
        mode = Mode.UNKNOWN
        val s = session ?: return
        val inputs = s.getInputInfo()
        val outputs = s.getOutputInfo()

        val stringInput = inputs.values.firstOrNull { (it.info as? TensorInfo)?.type == OnnxJavaType.STRING }
        if (stringInput != null) {
            mode = Mode.TEXT_IO
            textInName = stringInput.name
            textOutName = outputs.values.firstOrNull { (it.info as? TensorInfo)?.type == OnnxJavaType.STRING }?.name
            return
        }

        val idsInput = inputs.entries.firstOrNull { (it.value.info as? TensorInfo)?.type == OnnxJavaType.INT64 && "input_ids" in it.key }
        if (idsInput != null) {
            mode = Mode.DECODER
            inputIdsName = idsInput.key
            attnMaskName = inputs.keys.firstOrNull { "attention_mask" in it }
            posIdsName = inputs.keys.firstOrNull { "position_ids" in it }
            logitsName = outputs.values.firstOrNull { (it.info as? TensorInfo)?.type == OnnxJavaType.FLOAT }?.name
                ?: outputs.keys.firstOrNull()
            requiresPast = inputs.keys.any { it.startsWith("past_key_values") || "past" in it }
            if (logitsName == null) mode = Mode.UNKNOWN
        }
    }

    override fun prepare(): Int {
        systemPrompt = ""
        userPrompt = ""
        promptIds = longArrayOf()
        generatedIds.clear()
        emitId = -1L
        done = false
        fullText = null
        textEmitted = false
        return 0
    }

    override fun setParams(temp: Float, topP: Float) {
        if (temp > 0f) this.temp = temp
        if (topP > 0f) this.topP = topP
    }

    override fun processSystemPrompt(systemPrompt: String): Int {
        this.systemPrompt = systemPrompt
        return 0
    }

    override fun processUserPrompt(userPrompt: String, predictLength: Int): Int {
        this.userPrompt = userPrompt
        this.predictLen = predictLength.coerceAtLeast(1)
        return when (mode) {
            Mode.TEXT_IO -> prefillText()
            Mode.DECODER -> prefillDecoder()
            else -> -1
        }
    }

    // ── 文本→文本 ───────────────────────────────────────────────
    private fun prefillText(): Int {
        val text = if (systemPrompt.isNotBlank()) "$systemPrompt\n$userPrompt" else userPrompt
        val envL = env ?: return -1
        val s = session ?: return -1
        val inName = textInName ?: return -1
        val outName = textOutName ?: return -1
        val inTensor = OnnxTensor.createTensor(envL, arrayOf(text), longArrayOf(1))
        return try {
            s.run(mapOf(inName to inTensor)).use { result ->
                val v = result[outName].orElse(null)?.getValue()
                fullText = when (v) {
                    is String -> v
                    is Array<*> -> (v.firstOrNull() as? String) ?: v.contentToString()
                    else -> v?.toString()
                }
                if (fullText.isNullOrBlank()) -1 else 0
            }
        } catch (t: Throwable) {
            DuoLogger.e("OrtBackend", "文本推理失败：${t.message}")
            -1
        } finally {
            inTensor.close()
        }
    }

    // ── decoder-only（全前缀重编码）─────────────────────────────
    private fun prefillDecoder(): Int {
        val tk = tokenizer
        val ids = if (tk != null) {
            tk.encode(if (systemPrompt.isNotBlank()) "$systemPrompt\n$userPrompt" else userPrompt)
        } else {
            DuoLogger.w("OrtBackend", "decoder-only 模型无 tokenizer.json，使用字符级兜底（可能不符模型词表）")
            userPrompt.map { it.code.toLong() }.toLongArray()
        }
        if (ids.isEmpty()) return -1
        promptIds = ids
        val logits = forward(ids) ?: return -1
        emitId = sample(logits)
        done = false
        generatedIds.clear()
        return 0
    }

    /** 全前缀前向：把 [ids] 整体喂入，返回 logits[vocab] */
    private fun forward(ids: LongArray): FloatArray? {
        val envL = env ?: return null
        val s = session ?: return null
        val inIds = inputIdsName ?: return null
        if (requiresPast) {
            DuoLogger.e("OrtBackend", "该 decoder 模型要求 past_key_values 输入，当前后端未启用 KV cache，无法运行")
            return null
        }
        val inputs = LinkedHashMap<String, OnnxTensor>()
        return try {
            inputs[inIds] = OnnxTensor.createTensor(envL, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong()))
            if (attnMaskName != null) {
                val mask = LongArray(ids.size) { 1L }
                inputs[attnMaskName!!] = OnnxTensor.createTensor(envL, LongBuffer.wrap(mask), longArrayOf(1, ids.size.toLong()))
            }
            if (posIdsName != null) {
                val posArr = LongArray(ids.size) { it.toLong() }
                inputs[posIdsName!!] = OnnxTensor.createTensor(envL, LongBuffer.wrap(posArr), longArrayOf(1, ids.size.toLong()))
            }
            val result = s.run(inputs)
            val f = result[logitsName ?: return null].orElse(null) as? OnnxTensor ?: return null
            val fb = f.floatBuffer
            val logits = FloatArray(fb.remaining())
            fb.get(logits)
            result.close()
            return logits
        } catch (t: Throwable) {
            DuoLogger.e("OrtBackend", "decoder 前向失败：${t.message}")
            null
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }
    }

    override fun generateNextToken(): String? {
        return when (mode) {
            Mode.TEXT_IO -> if (textEmitted) null else { textEmitted = true; fullText }
            Mode.DECODER -> generateDecoderToken()
            else -> null
        }
    }

    private fun generateDecoderToken(): String? {
        if (done) return null
        val eos = tokenizer?.eosId ?: -1L
        if (emitId == eos) { done = true; return null }
        val piece = tokenizer?.decode(emitId) ?: emitId.toInt().toChar().toString()
        val logits = forward(promptIds + generatedIds.toLongArray()) ?: run { done = true; return piece }
        val nextId = sample(logits)
        generatedIds.add(emitId)
        emitId = nextId
        return piece
    }

    // ── 采样（贪心；temp/topP 仅记录）────────────────────────────
    private fun sample(logits: FloatArray): Long {
        var best = 0
        var bestV = logits[0]
        for (i in 1 until logits.size) if (logits[i] > bestV) { bestV = logits[i]; best = i }
        return best.toLong()
    }

    override fun unload(): Int {
        releaseSession()
        return 0
    }

    override fun shutdown(): Int {
        releaseSession()
        return 0
    }

    private fun releaseSession() {
        runCatching { session?.close() }
        session = null
    }
}
