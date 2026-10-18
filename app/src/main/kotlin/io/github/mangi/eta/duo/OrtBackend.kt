package io.github.mangi.eta.duo

import ai.onnxruntime.NodeInfo
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.exp
import kotlin.random.Random

/**
 * ONNX 本地推理后端（基于 ONNX Runtime Mobile，Maven AAR，覆盖全架构原生库）。
 *
 * 完全重写版（v0.1.20）：统一、健壮的自回归解码器，彻底消除历史累积的脆弱性：
 *
 *  1. **稳健 I/O 探测**：正确识别 `logits` 输出（优先按名、再排除 KV 张量，绝不再误取
 *     `present_key_values` 当 logits，否则词表维度推断错乱、解码全盘错）；识别可选的
 *     `attention_mask` / `position_ids`；严格探测 `with_past` 增量约定。
 *
 *  2. **双解码策略（严格探测选择）**：
 *      - **增量式（标准 with_past：past 输入 + present 输出一一对应）**：prefill 整段一次，
 *        后续每步喂 1 token + 历史 KV，最快最省；
 *      - **全前缀重编码（其余所有情况：纯 `use_cache=False` 图 / 无 present 的 merged 图）**：
 *        每步把 `[prompt+已生成]` 整体重跑，最稳、彻底规避 KV 张量管理越界；若图声明了
 *        `past_key_values` 必需输入则喂正确形状 `[1,kvHeads,0,headDim]` 的空 KV 满足签名；
 *        若有 `use_cache_branch` 输入则喂 `false` 走全计算路径。
 *
 *  3. **采样**：默认贪心；`temp>0` 时温度 softmax + top-p 采样（更自然、避免重复死循环）；
 *     输入 id 越界夹紧到 `[0, vocab-1]`；空 logits 兜底。
 *
 *  4. **分词**：优先同目录 / HF 内嵌 `tokenizer.json`（[HfTokenizer] 覆盖 BPE/Unigram/WordPiece），
 *     缺失则字符级兜底并 clamp 到词表；正确识别 eos 即停止，避免空/无限生成。
 *
 *  说明：真机 / 模型文件沙箱缺失，无法端到端跑通；本重写聚焦逻辑自洽、零崩溃、可诊断。
 */
object OrtBackend : LocalBackend {

    private enum class Mode { UNKNOWN, TEXT_IO, DECODER }

    // ── ORT 全局 ───────────────────────────────────────────────
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var mode: Mode = Mode.UNKNOWN

    // ── I/O 名（探测得到）─────────────────────────────────────
    private var inputIdsName: String? = null
    private var attnMaskName: String? = null
    private var posIdsName: String? = null
    private var logitsName: String? = null
    private var textInName: String? = null
    private var textOutName: String? = null

    // ── with_past 增量式 ──────────────────────────────────────
    private var requiresPast: Boolean = false
    private var useCacheBranchName: String? = null
    private var numLayers: Int = 0
    private var kvHeads: Int = 0
    private var headDim: Int = 0
    private var pastKeyIn: List<String> = emptyList()
    private var pastValueIn: List<String> = emptyList()
    private var presentKeyOut: List<String> = emptyList()
    private var presentValueOut: List<String> = emptyList()
    private var pastKey: List<OnnxTensor> = emptyList()
    private var pastValue: List<OnnxTensor> = emptyList()

    // 全前缀重编码：图声明了 past 必需输入（但无 present 输出）时，每步喂空 KV 满足签名
    private var requiresEmptyPastInput: Boolean = false

    // ── 提示词与采样 ──────────────────────────────────────────
    private var systemPrompt: String = ""
    private var userPrompt: String = ""
    private var predictLen: Int = 256
    private var temp: Float = 0.0f
    private var topP: Float = 0.9f

    // ── 序列状态 ──────────────────────────────────────────────
    private var promptIds = longArrayOf()
    private var generatedIds = mutableListOf<Long>()
    private var emitId: Long = -1L
    private var done: Boolean = false
    private var curSeq: Int = 0

    // ── TEXT_IO 模式 ─────────────────────────────────────────
    private var fullText: String? = null
    private var textEmitted: Boolean = false

    // ── 分词与词表 ────────────────────────────────────────────
    private var tokenizer: HfTokenizer? = null
    private var vocabSize: Int = 0
    private val rng = Random(20260601)

    /** 最近一次失败原因（供门面/UI 透传，便于定位） */
    var lastError: String = ""

    /** 探测 ORT 原生库是否可用（加载一次环境即可） */
    fun probe() {
        OrtEnvironment.getEnvironment()
    }

    override fun load(modelPath: String): Int {
        return try {
            lastError = ""
            env = OrtEnvironment.getEnvironment()
            val so = OrtSession.SessionOptions()
            so.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceAtMost(4))
            so.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            session = env!!.createSession(modelPath, so)
            classifyIo()
            tokenizer = HfTokenizer.tryLoad(File(modelPath).parentFile ?: File("."), File(modelPath))
            val detail = when {
                mode == Mode.TEXT_IO -> "text_io（端到端文本→文本）"
                mode == Mode.DECODER && requiresPast ->
                    "with_past 增量式 KV-cache（layers=$numLayers kvHeads=$kvHeads headDim=$headDim）"
                mode == Mode.DECODER && requiresEmptyPastInput ->
                    "全前缀重编码（图含 past 必需输入、无 present，喂空 KV [1,$kvHeads,0,$headDim]" +
                        (if (useCacheBranchName != null) " + use_cache_branch=false" else "") + "）"
                mode == Mode.DECODER -> "全前缀重编码（纯 use_cache=False 图）"
                else -> "UNKNOWN（无法识别 I/O，拒绝加载）"
            }
            DuoLogger.i(
                "OrtBackend",
                "ONNX 模型加载成功：$modelPath | 模式=$detail | 分词器=${tokenizer != null} | 词表=$vocabSize" +
                    " | input_ids=$inputIdsName logits=$logitsName attn=$attnMaskName pos=$posIdsName",
            )
            if (mode == Mode.UNKNOWN) {
                lastError = "无法识别模型 I/O 约定（既非文本→文本端到端，也非 decoder-only / input_ids 形态），该 ONNX 图不支持端侧逐 token 解码"
                releaseSession()
                -1
            } else {
                0
            }
        } catch (t: Throwable) {
            lastError = "ONNX 模型加载失败：${t.message}"
            DuoLogger.e("OrtBackend", "ONNX 模型加载失败：${t.message}\n${t.stackTraceToString()}")
            releaseSession()
            -1
        }
    }

    // ── I/O 探测 ───────────────────────────────────────────────
    private fun classifyIo() {
        mode = Mode.UNKNOWN
        val s = session ?: return
        val inputs = s.getInputInfo()
        val outputs = s.getOutputInfo()

        // 1) 文本→文本端到端（STRING 输入/输出）
        val stringInput = inputs.values.firstOrNull { (it.info as? TensorInfo)?.type == OnnxJavaType.STRING }
        if (stringInput != null) {
            mode = Mode.TEXT_IO
            textInName = stringInput.name
            textOutName = outputs.values.firstOrNull { (it.info as? TensorInfo)?.type == OnnxJavaType.STRING }?.name
            return
        }

        // 2) decoder-only（input_ids INT64 → logits FLOAT）
        val idsInput = inputs.entries.firstOrNull { isInt64(it) && it.key.contains("input_ids", ignoreCase = true) }
        if (idsInput != null) {
            mode = Mode.DECODER
            inputIdsName = idsInput.key
            attnMaskName = inputs.keys.firstOrNull { it.contains("attention_mask", ignoreCase = true) }
            posIdsName = inputs.keys.firstOrNull { it.contains("position_ids", ignoreCase = true) }
            logitsName = findLogitsName(outputs) ?: run { mode = Mode.UNKNOWN; return }
            // 从 logits 末维推断词表大小，供字符级兜底越界夹紧
            val lshape = (outputs[logitsName]?.info as? TensorInfo)?.shape
            vocabSize = if (lshape != null && lshape.isNotEmpty()) lshape.last().toInt().coerceAtLeast(0) else 0

            // 探测 past/present KV 张量（KV 张量名必含 key/value 后缀，天然排除 attention_mask/position_ids）
            val pk = inputs.keys.filter { isKvName(it) && it.endsWith(".key") }.sortedBy { layerOf(it) }
            val pv = inputs.keys.filter { isKvName(it) && it.endsWith(".value") }.sortedBy { layerOf(it) }
            pastKeyIn = pk
            pastValueIn = pv
            val ok = outputs.keys.filter { isKvName(it) && it.endsWith(".key") }.sortedBy { layerOf(it) }
            val ov = outputs.keys.filter { isKvName(it) && it.endsWith(".value") }.sortedBy { layerOf(it) }

            // 严格判定增量式：past 输入与 present 输出都存在、数量相等且等于层数
            val hasPresent = ok.isNotEmpty() && ov.isNotEmpty() && ok.size == ov.size && ok.size == pk.size
            if (hasPresent) {
                requiresPast = true
                presentKeyOut = ok
                presentValueOut = ov
                parseKvDims(inputs)
                DuoLogger.i("OrtBackend", "识别为增量式 with_past：layers=$numLayers kvHeads=$kvHeads headDim=$headDim")
            } else {
                requiresPast = false
                requiresEmptyPastInput = pk.isNotEmpty()
                // use_cache_branch 仅全前缀路径需要（增量路径有 present 输出，不走该分支）
                useCacheBranchName = inputs.entries.firstOrNull {
                    isBool(it) && it.key.contains("use_cache_branch", ignoreCase = true)
                }?.key
                DuoLogger.i(
                    "OrtBackend",
                    "识别为全前缀重编码（past输入=${pk.size}，present输出=${ok.size}）" +
                        if (useCacheBranchName != null) "；将每步喂 use_cache_branch=false" else "",
                )
            }
        }
    }

    /** 在 outputs 中稳健定位 logits 输出：优先按名 → 唯一 FLOAT → 非 KV 的 FLOAT → 任一 FLOAT。 */
    private fun findLogitsName(outputs: Map<String, NodeInfo>): String? {
        outputs.entries.firstOrNull { it.key.equals("logits", ignoreCase = true) && isFloat(it) }?.key
            ?.let { return it }
        val floats = outputs.entries.filter { isFloat(it) }
        if (floats.size == 1) return floats[0].key
        floats.firstOrNull { !isKvName(it.key) }?.key?.let { return it }
        return floats.firstOrNull()?.key
    }

    /** 从 past 输入形状读真实 KV 头维（决定空 KV 形状与注意力拼接正确性）。 */
    private fun parseKvDims(inputs: Map<String, NodeInfo>) {
        numLayers = pastKeyIn.size
        if (pastKeyIn.isNotEmpty()) {
            val dims = (inputs[pastKeyIn.first()]?.info as? TensorInfo)?.shape
            if (dims != null && dims.size >= 4) {
                kvHeads = dims[1].toInt().coerceAtLeast(1)
                headDim = dims[3].toInt().coerceAtLeast(1)
            }
        }
        if (kvHeads <= 0) kvHeads = 1
        if (headDim <= 0) headDim = 1
    }

    private fun isFloat(e: Map.Entry<String, NodeInfo>): Boolean =
        (e.value.info as? TensorInfo)?.type == OnnxJavaType.FLOAT

    private fun isInt64(e: Map.Entry<String, NodeInfo>): Boolean =
        (e.value.info as? TensorInfo)?.type == OnnxJavaType.INT64

    private fun isBool(e: Map.Entry<String, NodeInfo>): Boolean =
        (e.value.info as? TensorInfo)?.type == OnnxJavaType.BOOL

    /** KV 张量名判定：含 past/present 且以 .key/.value 结尾（排除 attention_mask / position_ids）。 */
    private fun isKvName(name: String): Boolean {
        val n = name.lowercase()
        return (n.contains("past_key_values") || n.contains("present_key_values") ||
            n.contains("past_key") || n.contains("present_key")) &&
            (n.endsWith(".key") || n.endsWith(".value"))
    }

    /** 从 `past_key_values.12.key` 形式提取层号（用于排序）。 */
    private fun layerOf(name: String): Int {
        val m = Regex(""".(\d+).""").find(name) ?: return 0
        return m.groupValues[1].toIntOrNull() ?: 0
    }

    // ── 生命周期 ───────────────────────────────────────────────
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
        if (temp >= 0f) this.temp = temp
        if (topP >= 0f) this.topP = topP
        DuoLogger.i("OrtBackend", "setParams temp=$temp topP=$topP")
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

    // ── 文本→文本 ─────────────────────────────────────────────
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
            DuoLogger.e("OrtBackend", "文本推理失败：${t.message}\n${t.stackTraceToString()}")
            -1
        } finally {
            inTensor.close()
        }
    }

    // ── decoder-only 预填充 ───────────────────────────────────
    private fun prefillDecoder(): Int {
        val tk = tokenizer
        val ids = if (tk != null) {
            tk.encode(if (systemPrompt.isNotBlank()) "$systemPrompt\n$userPrompt" else userPrompt)
        } else {
            DuoLogger.w("OrtBackend", "decoder 模型无 tokenizer.json，退化为字符级编码（clamp 到词表，可能不符词表）")
            val maxId = if (vocabSize > 0) (vocabSize - 1).toLong() else Long.MAX_VALUE
            userPrompt.map { it.code.toLong().coerceAtMost(maxId).coerceAtLeast(0L) }.toLongArray()
        }
        if (ids.isEmpty()) {
            DuoLogger.e("OrtBackend", "预填充失败：编码后 token 为空")
            return -1
        }
        promptIds = ids
        val logits = if (requiresPast) {
            // 增量式：prefill 整段一次，取末位 logits，缓存初始 KV
            val step = runStep(ids, IntArray(ids.size) { it }, null, null) ?: return -1
            closePast()
            pastKey = step.presentKey
            pastValue = step.presentValue
            curSeq = ids.size
            step.logits
        } else {
            // 全前缀重编码：整体喂入一次取末位 logits
            forwardFull(ids) ?: return -1
        }
        emitId = sample(lastPositionLogits(logits))
        done = false
        generatedIds.clear()
        DuoLogger.i("OrtBackend", "decoder 预填充完成：prompt=${ids.size} tokens，首 token=$emitId（eos=${tokenizer?.eosId ?: -1}）")
        return 0
    }

    // ── 全前缀前向（use_cache=False / 无 present 图用）─────────
    private fun forwardFull(ids: LongArray): FloatArray? {
        val envL = env ?: return null
        val s = session ?: return null
        val inIds = inputIdsName ?: return null
        val inputs = LinkedHashMap<String, OnnxTensor>()
        val alloc = mutableListOf<OnnxTensor>()
        return try {
            val safeIds = clampIds(ids)
            inputs[inIds] = OnnxTensor.createTensor(
                envL, LongBuffer.wrap(safeIds), longArrayOf(1, safeIds.size.toLong()),
            ).also { alloc += it }
            if (attnMaskName != null) {
                val mask = LongArray(safeIds.size) { 1L }
                inputs[attnMaskName!!] = OnnxTensor.createTensor(
                    envL, LongBuffer.wrap(mask), longArrayOf(1, safeIds.size.toLong()),
                ).also { alloc += it }
            }
            if (posIdsName != null) {
                val pos = LongArray(safeIds.size) { it.toLong() }
                inputs[posIdsName!!] = OnnxTensor.createTensor(
                    envL, LongBuffer.wrap(pos), longArrayOf(1, safeIds.size.toLong()),
                ).also { alloc += it }
            }
            if (useCacheBranchName != null) {
                inputs[useCacheBranchName!!] = boolScalar(false)
            }
            if (requiresEmptyPastInput) {
                for (i in pastKeyIn.indices) {
                    inputs[pastKeyIn[i]] = emptyPast().also { alloc += it }
                    inputs[pastValueIn[i]] = emptyPast().also { alloc += it }
                }
            }
            val result = s.run(inputs)
            val f = result[logitsName ?: return null.also { result.close() }].orElse(null) as? OnnxTensor
                ?: return null.also { result.close() }
            val fb = f.floatBuffer
            val logits = FloatArray(fb.remaining()); fb.get(logits)
            result.close()
            logits
        } catch (t: Throwable) {
            DuoLogger.e("OrtBackend", "全前缀前向失败：${t.message}\n${t.stackTraceToString()}")
            null
        } finally {
            alloc.forEach { runCatching { it.close() } }
        }
    }

    // ── 增量步（with_past 模型用）─────────────────────────────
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
            inputs[inIds] = OnnxTensor.createTensor(
                envL, LongBuffer.wrap(inputIds), longArrayOf(1, inputIds.size.toLong()),
            ).also { alloc += it }
            if (attnMaskName != null) {
                val mask = LongArray(positions.size) { 1L }
                inputs[attnMaskName!!] = OnnxTensor.createTensor(
                    envL, LongBuffer.wrap(mask), longArrayOf(1, positions.size.toLong()),
                ).also { alloc += it }
            }
            if (posIdsName != null) {
                inputs[posIdsName!!] = OnnxTensor.createTensor(
                    envL, LongBuffer.wrap(positions.map { it.toLong() }.toLongArray()),
                    longArrayOf(1, positions.size.toLong()),
                ).also { alloc += it }
            }
            if (requiresPast) {
                for (i in pastKeyIn.indices) {
                    val k = pastK?.getOrNull(i)
                    val v = pastV?.getOrNull(i)
                    inputs[pastKeyIn[i]] = (k ?: emptyPast().also { alloc += it })
                    inputs[pastValueIn[i]] = (v ?: emptyPast().also { alloc += it })
                }
            }
            val result = s.run(inputs)
            val f = result[logitsName ?: return null.also { result.close() }].orElse(null) as? OnnxTensor
                ?: return null.also { result.close() }
            val fb = f.floatBuffer
            val logits = FloatArray(fb.remaining()); fb.get(logits)
            val pk = mutableListOf<OnnxTensor>(); val pv = mutableListOf<OnnxTensor>()
            for (n in presentKeyOut) pk += ownCopy(result[n].orElse(null) as? OnnxTensor ?: return null.also { result.close() })
            for (n in presentValueOut) pv += ownCopy(result[n].orElse(null) as? OnnxTensor ?: return null.also { result.close() })
            result.close()
            StepResult(logits, pk, pv)
        } catch (t: Throwable) {
            DuoLogger.e("OrtBackend", "增量推理失败：${t.message}\n${t.stackTraceToString()}")
            null
        } finally {
            alloc.forEach { runCatching { it.close() } }
        }
    }

    /** 构造 BOOL 标量张量（use_cache_branch=false → 关闭 KV cache 分支，走全计算路径）。 */
    private fun boolScalar(value: Boolean): OnnxTensor {
        val bb = java.nio.ByteBuffer.allocateDirect(1).apply {
            put((if (value) 1 else 0).toByte()); flip()
        }
        return OnnxTensor.createTensor(env, bb, longArrayOf(1), OnnxJavaType.BOOL)
    }

    /**
     * 构造空 KV 张量（首步 past / 全前缀空 KV）：形状 [1, kvHeads, 0, headDim]。
     * 对齐 optimum/transformers.js 范式：即便图未输出 present（merged 图），也必须喂入**正确头维**的空 KV，
     * 否则喂 [1,0,0,0] 会令 ORT 按 kvHeads=0/headDim=0 合并 KV / 注意力时访问长度=seq 的缓冲下标 seq，
     * 抛 ArrayIndexOutOfBoundsException（历史反复出现的「length=seq; index=seq」崩溃）。
     */
    private fun emptyPast(): OnnxTensor {
        val shape = longArrayOf(1L, kvHeads.toLong().coerceAtLeast(1), 0L, headDim.toLong().coerceAtLeast(1))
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

    /** 输入 id 越界夹紧到 [0, vocab-1]（vocabSize>0 时），避免喂越界 id 致 ORT 崩。 */
    private fun clampIds(ids: LongArray): LongArray {
        if (vocabSize <= 0) return ids
        val max = (vocabSize - 1).toLong()
        var changed = false
        val out = LongArray(ids.size) {
            val v = ids[it].coerceIn(0L, max)
            if (v != ids[it]) changed = true
            v
        }
        if (changed) DuoLogger.w("OrtBackend", "输入 id 越界已夹紧到 [0,$max]（缺失 tokenizer 或词表不符）")
        return out
    }

    // ── 生成循环 ───────────────────────────────────────────────
    override fun generateNextToken(): String? = when (mode) {
        Mode.TEXT_IO -> if (textEmitted) null else { textEmitted = true; fullText }
        Mode.DECODER -> genDecoder()
        else -> null
    }

    private fun genDecoder(): String? {
        if (done) return null
        val eos = tokenizer?.eosId ?: -1L
        if (emitId < 0L) { done = true; return null }
        if (emitId == eos) { done = true; return null }
        val piece = tokenizer?.decode(emitId) ?: safeChar(emitId)

        if (requiresPast) {
            val step = runStep(longArrayOf(emitId), intArrayOf(curSeq), pastKey, pastValue)
                ?: run { done = true; return piece }
            closePast()
            pastKey = step.presentKey
            pastValue = step.presentValue
            curSeq++
            generatedIds.add(emitId)
            emitId = sample(step.logits)
        } else {
            val seq = promptIds + generatedIds.toLongArray()
            val logits = forwardFull(seq) ?: run { done = true; return piece }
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

    // ── 采样 ───────────────────────────────────────────────────
    /**
     * 全前缀 decoder 的输出 logits 形状为 [1, seq, vocab]（每个位置都输出 logits）。
     * 自回归解码只需末位 token（位置 seq-1）的 vocab 维 logits，故裁剪掉前面位置的 logits，
     * 避免把整段 [seq×vocab] 当成一个大词表做全局 argmax（旧实现采样出越界 id 喂回 input_ids 致崩）。
     */
    private fun lastPositionLogits(logits: FloatArray): FloatArray {
        if (vocabSize > 0 && logits.size > vocabSize && logits.size % vocabSize == 0) {
            return logits.copyOfRange(logits.size - vocabSize, logits.size)
        }
        return logits
    }

    /** 采样：temp<=0 贪心；否则温度 softmax + top-p 采样（更自然、避免重复死循环）。 */
    private fun sample(logits: FloatArray): Long {
        if (logits.isEmpty()) return -1L
        if (temp <= 0f) {
            var best = 0
            var bestV = logits[0]
            for (i in 1 until logits.size) if (logits[i] > bestV) { bestV = logits[i]; best = i }
            return best.toLong()
        }
        val max = logits.maxOrNull() ?: 0f
        val probs = FloatArray(logits.size) { exp((logits[it] - max) / temp) }
        var sum = 0f
        for (p in probs) sum += p
        if (sum <= 0f) return -1L
        // top-p 截断
        val idx = probs.indices.sortedByDescending { probs[it] }
        val cutoff = if (topP in 0f..1f) {
            var cum = 0f
            var k = idx.size
            for (j in idx.indices) { cum += probs[idx[j]]; if (cum >= topP) { k = j + 1; break } }
            k
        } else idx.size
        val sub = idx.take(cutoff)
        var r = rng.nextFloat() * sum
        var acc = 0f
        for (j in sub) { acc += probs[j]; if (r <= acc) return j.toLong() }
        return sub.last().toLong()
    }

    /** 字符级兜底解码（仅 tokenizer 缺失时使用）。 */
    private fun safeChar(id: Long): String =
        if (id in 0..0x10FFFF) id.toInt().toChar().toString() else ""

    // ── 释放 ───────────────────────────────────────────────────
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
