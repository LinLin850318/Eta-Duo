package io.github.mangi.eta.duo

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.NodeInfo
import ai.onnxruntime.TensorInfo
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * ONNX 本地推理后端（基于 ONNX Runtime Mobile，Maven AAR，覆盖全架构原生库）。
 *
 * 自动探测模型 I/O 约定，支持三种常见形态：
 *  - [Mode.TEXT_IO]：端到端「文本→文本」整图（输入/输出均为 STRING），直接 run 取结果；
 *  - [Mode.DECODER]（use_cache=False 导出）：标准 decoder-only（input_ids[int64] → logits[float]），
 *    采用「全前缀重编码」（每步把已生成序列整体喂入）自回归解码；
 *  - [Mode.DECODER]（with_past 导出，[requiresPast]=true）：带 `past_key_values` 输入/输出的
 *    增量式 decoder，本类自行管理 KV cache 自回归（prefill 全前缀一次、后续每步喂 1 token +
 *    历史 KV），加载同目录 [HfTokenizer]（tokenizer.json）做分词（无则字符级兜底）。
 *
 * 说明：ONNX Runtime Mobile AAR 不含 GenAI 高层运行时，故 LLM 的逐 token 解码由本类实现。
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

    /** 是否为带 past_key_values 的增量式（with_past）decoder 模型 */
    private var requiresPast: Boolean = false
    /** optimum 导出模型的 `use_cache_branch` 布尔输入名（存在则需每步显式喂入：false=全前缀重编码，true=走 KV cache 分支） */
    private var useCacheBranchName: String? = null
    /** with_past 模型解析出的层数与 KV 头维度（用于构造空 past 张量） */
    private var numLayers: Int = 0
    private var kvHeads: Int = 0
    private var headDim: Int = 0
    /** past/present 张量名（按层号排序）：past_key_values.{l}.key / .value、present_key_values.{l}.key / .value */
    private var pastKeyIn: List<String> = emptyList()
    private var pastValueIn: List<String> = emptyList()
    private var presentKeyOut: List<String> = emptyList()
    private var presentValueOut: List<String> = emptyList()
    /** 当前持有的 KV cache（每步 own 副本），随生成推进增长 */
    private var pastKey: List<OnnxTensor> = emptyList()
    private var pastValue: List<OnnxTensor> = emptyList()

    private var systemPrompt: String = ""
    private var userPrompt: String = ""
    private var predictLen: Int = 256
    private var temp: Float = 0.8f
    private var topP: Float = 0.9f

    private var promptIds = longArrayOf()
    private var generatedIds = mutableListOf<Long>()
    private var emitId: Long = -1L
    private var done: Boolean = false
    /** 已生成（含 prompt）的序列长度，作为增量步的 position/attention 长度基准 */
    private var curSeq: Int = 0

    private var fullText: String? = null
    private var textEmitted: Boolean = false

    private var tokenizer: HfTokenizer? = null
    /** 词表大小（从 logits 输出末维推断），用于字符级兜底越界保护，避免喂越界 id 致 ORT 崩 */
    private var vocabSize: Int = 0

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
            tokenizer = HfTokenizer.tryLoad(File(modelPath).parentFile ?: File("."), File(modelPath))
            val detail = if (mode == Mode.DECODER) {
                "decoder(${if (requiresPast) "with_past/KV-cache" else "全前缀重编码"})" +
                    if (requiresPast) " layers=$numLayers kvHeads=$kvHeads headDim=$headDim" else ""
            } else "text_io"
            DuoLogger.i("OrtBackend", "ONNX 模型加载成功：$modelPath，模式=$detail，分词器=${tokenizer != null}")
            0
        } catch (t: Throwable) {
            DuoLogger.e("OrtBackend", "ONNX 模型加载失败：${t.message}")
            releaseSession()
            -1
        }
    }

    /** 解析 I/O 约定，并识别 with_past（增量式 KV cache）decoder。 */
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
            requiresPast = inputs.keys.any { it.startsWith("past_key_values") || "past_key" in it }
            if (logitsName == null) { mode = Mode.UNKNOWN; return }
            // 从 logits 输出形状末维（[1, seq, vocab]）推断词表大小，供字符级兜底越界夹紧
            val lshape = (outputs[logitsName]?.info as? TensorInfo)?.shape
            vocabSize = if (lshape != null && lshape.isNotEmpty()) lshape.last().toInt().coerceAtLeast(0) else 0

            // optimum 导出的 decoder 图带 use_cache_branch 条件节点，必须每步显式喂入布尔值
            useCacheBranchName = inputs.entries.firstOrNull {
                (it.value.info as? TensorInfo)?.type == OnnxJavaType.BOOL && "use_cache_branch" in it.key
            }?.key
            if (useCacheBranchName != null) {
                DuoLogger.i("OrtBackend", "检测到 use_cache_branch 输入，将自动喂入（false=全前缀重编码 / true=KV cache 分支）")
            }

            if (requiresPast) parsePastPresent(inputs, outputs)
        }
    }

    /** 解析 with_past 模型的 past 输入 / present 输出名，并推断 KV 头维度。 */
    private fun parsePastPresent(inputs: Map<String, NodeInfo>, outputs: Map<String, NodeInfo>) {
        val keyIn = inputs.keys.filter { it.startsWith("past_key_values") && it.endsWith(".key") }
            .sortedBy { layerOf(it) }
        val valIn = inputs.keys.filter { it.startsWith("past_key_values") && it.endsWith(".value") }
            .sortedBy { layerOf(it) }
        // present 输出命名：optimum 常把 KV 输出「原地复用」为与输入同名的 past_key_values.*，
        // 也可能显式命名为 present_key_values.*；两种约定都识别。
        val isKvOut: (String) -> Boolean = { n ->
            n in keyIn || n in valIn ||
                (n.startsWith("past_key_values") || n.startsWith("present_key_values")) &&
                    (n.endsWith(".key") || n.endsWith(".value"))
        }
        val keyOut = outputs.keys.filter { it.endsWith(".key") && isKvOut(it) }.sortedBy { layerOf(it) }
        val valOut = outputs.keys.filter { it.endsWith(".value") && isKvOut(it) }.sortedBy { layerOf(it) }

        // 始终从 past 输入形状推断 KV 头维（即便无 present 输出、需回退到全前缀重编码，
        // 也必须喂入正确 [1, kvHeads, 0, headDim] 的空 KV）。否则 emptyPast() 会以 [1,0,0,0]
        // 喂入，ORT 按 kvHeads=0/headDim=0 处理 KV 合并/注意力时访问长度=seq 的缓冲下标 seq，
        // 触发 ArrayIndexOutOfBoundsException（日志中反复出现的「length=93; index=93」），导致所有 ONNX 模型崩溃。
        numLayers = keyIn.size
        if (keyIn.isNotEmpty()) {
            val info = (inputs[keyIn.first()]?.info as? TensorInfo)
            val dims = info?.shape
            if (dims != null && dims.size >= 4) {
                kvHeads = dims[1].toInt().coerceAtLeast(1)
                headDim = dims[3].toInt().coerceAtLeast(1)
            }
        }

        if (keyIn.isEmpty() || keyOut.isEmpty() || keyIn.size != keyOut.size) {
            // 无 present 输出：无法做增量式 KV cache。保留 past 输入名（全前缀模式下喂空 past 以满足必需输入），
            // 回退到全前缀重编码（若存在 use_cache_branch 将自动喂 false）。
            pastKeyIn = keyIn; pastValueIn = valIn
            presentKeyOut = emptyList(); presentValueOut = emptyList()
            DuoLogger.d("OrtBackend", "past/present 不符合增量式 KV cache 约定（keyIn=${keyIn.size}, keyOut=${keyOut.size}），回退到全前缀重编码（若存在 use_cache_branch 将自动喂 false），空 KV 形状=[1,$kvHeads,0,$headDim]")
            requiresPast = false
            return
        }
        pastKeyIn = keyIn; pastValueIn = valIn
        presentKeyOut = keyOut; presentValueOut = valOut
        DuoLogger.i("OrtBackend", "解析 with_past：layers=$numLayers kvHeads=$kvHeads headDim=$headDim")
    }

    /** 从 `past_key_values.12.key` 形式提取层号（用于排序）。 */
    private fun layerOf(name: String): Int {
        val m = Regex(""".(\d+).""").find(name) ?: return 0
        return m.groupValues[1].toIntOrNull() ?: 0
    }

    override fun prepare(): Int {
        systemPrompt = ""
        userPrompt = ""
        promptIds = longArrayOf()
        generatedIds.clear()
        emitId = -1L
        done = false
        curSeq = 0
        closePast()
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

    // ── decoder-only 预填充 ─────────────────────────────────────
    private fun prefillDecoder(): Int {
        val tk = tokenizer
        val ids = if (tk != null) {
            tk.encode(if (systemPrompt.isNotBlank()) "$systemPrompt\n$userPrompt" else userPrompt)
        } else {
            DuoLogger.w("OrtBackend", "decoder-only 模型无 tokenizer.json，使用字符级兜底（可能不符模型词表）")
            // 越界夹紧：字符码点超过词表时 clamp 到 [0, vocabSize-1]，避免喂越界 id 致 ORT 崩（如 gpt2 idx=301553）
            val maxId = if (vocabSize > 0) (vocabSize - 1).toLong() else Long.MAX_VALUE
            userPrompt.map { it.code.toLong().coerceAtMost(maxId).coerceAtLeast(0L) }.toLongArray()
        }
        if (ids.isEmpty()) return -1
        promptIds = ids
        return if (requiresPast) prefillPast(ids) else prefillFull(ids)
    }

    /** use_cache=False 模型：全前缀重编码一次取末位 logits。 */
    private fun prefillFull(ids: LongArray): Int {
        val logits = forward(ids) ?: return -1
        emitId = sample(lastPositionLogits(logits))
        done = false
        generatedIds.clear()
        return 0
    }

    /** with_past 模型：prefill 整段 prompt 一次，取末位 logits，缓存初始 KV。 */
    private fun prefillPast(ids: LongArray): Int {
        val (logits, pk, pv) = runStep(ids, IntArray(ids.size) { it }, null, null) ?: return -1
        closePast()
        pastKey = pk; pastValue = pv
        curSeq = ids.size
        val vocab = logits.size / ids.size.coerceAtLeast(1)
        val last = if (vocab > 0 && ids.size > 0) logits.copyOfRange((ids.size - 1) * vocab, ids.size * vocab) else logits
        emitId = sample(last)
        done = false
        generatedIds.clear()
        return 0
    }

    /** 全前缀前向（use_cache=False 模型用）：把 [ids] 整体喂入，返回 logits[vocab] */
    private fun forward(ids: LongArray): FloatArray? {
        val envL = env ?: return null
        val s = session ?: return null
        val inIds = inputIdsName ?: return null
        val inputs = LinkedHashMap<String, OnnxTensor>()
        return try {
            // 越界夹紧：全前缀路径若采样出的 token id 意外越界词表，clamp 到 [0, vocab-1]，
            // 避免把越界 id 喂回 input_ids 触发 ORT 的 Gather/Embedding 越界异常（曾致 length=93; index=93 崩溃）。
            val safeIds = if (vocabSize > 0) {
                LongArray(ids.size) { ids[it].coerceIn(0L, (vocabSize - 1).toLong()) }
            } else ids
            inputs[inIds] = OnnxTensor.createTensor(envL, LongBuffer.wrap(safeIds), longArrayOf(1, safeIds.size.toLong()))
            if (attnMaskName != null) {
                val mask = LongArray(ids.size) { 1L }
                inputs[attnMaskName!!] = OnnxTensor.createTensor(envL, LongBuffer.wrap(mask), longArrayOf(1, ids.size.toLong()))
            }
            if (posIdsName != null) {
                val posArr = LongArray(ids.size) { it.toLong() }
                inputs[posIdsName!!] = OnnxTensor.createTensor(envL, LongBuffer.wrap(posArr), longArrayOf(1, ids.size.toLong()))
            }
            if (useCacheBranchName != null) {
                inputs[useCacheBranchName!!] = boolScalar(false)  // 全前缀重编码：关闭 KV cache 分支
            }
            if (pastKeyIn.isNotEmpty()) {
                // 全前缀模式下，若图声明了 past_key_values 必需输入，喂入空 KV（seq=0）以满足签名，避免 Missing Input
                for (i in pastKeyIn.indices) {
                    inputs[pastKeyIn[i]] = emptyPast()
                    inputs[pastValueIn[i]] = emptyPast()
                }
            }
            val result = s.run(inputs)
            val f = result[logitsName ?: return null].orElse(null) as? OnnxTensor ?: return null
            val fb = f.floatBuffer
            val logits = FloatArray(fb.remaining())
            fb.get(logits)
            result.close()
            logits
        } catch (t: Throwable) {
            DuoLogger.e("OrtBackend", "decoder 前向失败：${t.message}")
            null
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }
    }

    /**
     * 增量步（with_past 模型用）。
     * @param inputIds 本步喂入的 token id（prefill 为全 prompt，生成步为单 token）
     * @param positions 各 token 的 position_ids
     * @param pastK/pastV 历史 KV cache（首步传 null，内部构造空 past）
     * @return 末位 logits + 本步 present 的 own 副本（KV cache 增长后）
     */
    private fun runStep(
        inputIds: LongArray,
        positions: IntArray,
        pastK: List<OnnxTensor>?,
        pastV: List<OnnxTensor>?,
    ): StepResult? {
        val envL = env ?: return null
        val s = session ?: return null
        val inIds = inputIdsName ?: return null
        val inputs = LinkedHashMap<String, OnnxTensor>()
        val alloc = mutableListOf<OnnxTensor>()
        return try {
            inputs[inIds] = OnnxTensor.createTensor(envL, LongBuffer.wrap(inputIds), longArrayOf(1, inputIds.size.toLong())).also { alloc += it }
            if (attnMaskName != null) {
                val mask = LongArray(positions.size) { 1L }
                inputs[attnMaskName!!] = OnnxTensor.createTensor(envL, LongBuffer.wrap(mask), longArrayOf(1, positions.size.toLong())).also { alloc += it }
            }
            if (posIdsName != null) {
                inputs[posIdsName!!] = OnnxTensor.createTensor(envL, LongBuffer.wrap(positions.map { it.toLong() }.toLongArray()), longArrayOf(1, positions.size.toLong())).also { alloc += it }
            }
            if (requiresPast) {
                for (i in pastKeyIn.indices) {
                    val k = pastK?.getOrNull(i)
                    val v = pastV?.getOrNull(i)
                    inputs[pastKeyIn[i]] = (k ?: emptyPast().also { alloc += it })
                    inputs[pastValueIn[i]] = (v ?: emptyPast().also { alloc += it })
                }
            }
            if (useCacheBranchName != null) {
                inputs[useCacheBranchName!!] = boolScalar(pastK != null)  // 首步 false（无缓存），后续 true（走缓存分支）
            }
            val result = s.run(inputs)
            // 读 logits（形状 [1, seq, vocab] 展平）
            val f = result[logitsName ?: return null.also { result.close() }].orElse(null) as? OnnxTensor ?: return null.also { result.close() }
            val fb = f.floatBuffer
            val logits = FloatArray(fb.remaining()); fb.get(logits)
            // 取 present 的 own 副本（避免 result.close 后失效）
            val pk = mutableListOf<OnnxTensor>(); val pv = mutableListOf<OnnxTensor>()
            for (n in presentKeyOut) pk += ownCopy(result[n].orElse(null) as? OnnxTensor ?: return null.also { result.close() })
            for (n in presentValueOut) pv += ownCopy(result[n].orElse(null) as? OnnxTensor ?: return null.also { result.close() })
            result.close()
            StepResult(logits, pk, pv)
        } catch (t: Throwable) {
            DuoLogger.e("OrtBackend", "with_past 增量推理失败：${t.message}")
            null
        } finally {
            alloc.forEach { runCatching { it.close() } }
        }
    }

    /** 构造 BOOL 标量张量（用于 optimum 的 use_cache_branch 输入）：shape=[1]，false→关闭 KV cache 分支 */
    private fun boolScalar(value: Boolean): OnnxTensor {
        val bb = java.nio.ByteBuffer.allocateDirect(1).apply {
            put((if (value) 1 else 0).toByte()); flip()
        }
        return OnnxTensor.createTensor(env, bb, longArrayOf(1), OnnxJavaType.BOOL)
    }

    /** 构造空 KV 张量（首步 past，seq 维 = 0）：形状 [1, kvHeads, 0, headDim]。
     *  对齐 optimum/transformers.js 范式（use_cache_branch=false 全前缀重编码时喂入正确头维的空 KV）。
     *  kvHeads/headDim 防御性兜底为 1，避免 [1,0,0,0] 致 ORT 越界崩溃。 */
    private fun emptyPast(): OnnxTensor {
        val k = if (kvHeads > 0) kvHeads.toLong() else 1L
        val d = if (headDim > 0) headDim.toLong() else 1L
        val shape = longArrayOf(1L, k, 0L, d)
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf()), shape)
    }

    /** 把 ORT 返回的张量拷贝为独立 OnnxTensor（own 数据），便于跨 run 持有。 */
    private fun ownCopy(t: OnnxTensor): OnnxTensor {
        val info = t.info as? TensorInfo
        val shape = info?.shape ?: longArrayOf(1)
        val fb = t.floatBuffer
        val n = fb.remaining()
        val arr = FloatArray(n); fb.get(arr)
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(arr), shape)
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
        if (requiresPast) {
            val (logits, pk, pv) = runStep(longArrayOf(emitId), intArrayOf(curSeq), pastKey, pastValue)
                ?: run { done = true; return piece }
            closePast()
            pastKey = pk; pastValue = pv; curSeq++
            generatedIds.add(emitId)
            emitId = sample(logits)
        } else {
            val logits = forward(promptIds + generatedIds.toLongArray()) ?: run { done = true; return piece }
            generatedIds.add(emitId)
            emitId = sample(lastPositionLogits(logits))
        }
        return piece
    }

    /** 关闭并置空当前持有的 KV cache 张量（避免跨会话/卸载泄漏）。 */
    private fun closePast() {
        pastKey.forEach { runCatching { it.close() } }
        pastValue.forEach { runCatching { it.close() } }
        pastKey = emptyList()
        pastValue = emptyList()
    }

    // ── 采样（贪心；temp/topP 仅记录）────────────────────────────
    /**
     * 全前缀 decoder 的输出 logits 形状为 [1, seq, vocab]（每个位置都输出 logits）。
     * 自回归解码只需「最后一个 token（位置 seq-1）」的 vocab 维 logits，故在此裁剪掉前面
     * 位置的 logits，避免把整段 [seq×vocab] 当成一个大词表做全局 argmax（旧实现会采样出
     * 远超词表的 id 并喂回 input_ids，触发 ORT 越界异常、模型不回复）。
     */
    private fun lastPositionLogits(logits: FloatArray): FloatArray {
        if (vocabSize > 0 && logits.size > vocabSize && logits.size % vocabSize == 0) {
            return logits.copyOfRange(logits.size - vocabSize, logits.size)
        }
        return logits
    }

    private fun sample(logits: FloatArray): Long {
        if (logits.isEmpty()) return -1L
        var best = 0
        var bestV = logits[0]
        for (i in 1 until logits.size) if (logits[i] > bestV) { bestV = logits[i]; best = i }
        return best.toLong()
    }

    override fun unload(): Int {
        closePast()
        releaseSession()
        return 0
    }

    override fun shutdown(): Int {
        closePast()
        releaseSession()
        return 0
    }

    private fun releaseSession() {
        runCatching { session?.close() }
        session = null
    }

    /** 增量步产出：末位 logits + 本步 present 的 own 副本。 */
    private data class StepResult(
        val logits: FloatArray,
        val presentKey: List<OnnxTensor>,
        val presentValue: List<OnnxTensor>,
    )
}
