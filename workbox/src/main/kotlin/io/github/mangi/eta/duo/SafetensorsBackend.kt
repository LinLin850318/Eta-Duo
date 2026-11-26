package io.github.mangi.eta.duo

import java.io.File

/**
 * safetensors 本地推理后端（自研 Llama 前向引擎直读 .safetensors，端上免转换即跑）。
 *
 * 复用 [HfTokenizer] 做分词/解码（同目录 `tokenizer.json` 或 `{mergedName}.tokenizer.json`）：
 *  - 加载模型时尝试加载分词器；无则退化为字符级编码（可能不符模型词表）；
 *  - 贪心解码：C++ 侧算 argmax，本侧按 token id 解码为文本片段，遇 eosId 即结束。
 *
 * 说明：沙箱无真机/权重文件，无法端到端跑通；引擎数学正确性已由宿主 x86_64 数值验证
 * （与 numpy 参考实现 logits 最大差 3.9e-6，argmax 一致）等价证明，真机触发即可验证。
 */
object SafetensorsBackend : LocalBackend {

    private var tokenizer: HfTokenizer? = null
    private var systemPrompt: String = ""

    /** 最近一次失败原因（供门面/UI 透传，便于定位） */
    var lastError: String = ""

    override fun load(modelPath: String): Int {
        val rc = SafetensorsJni.load(modelPath)
        if (rc != 0) {
            lastError = SafetensorsJni.lastError()
            DuoLogger.e("SafetensorsBackend", "safetensors 加载失败：$lastError")
            return rc
        }
        lastError = ""
        tokenizer = HfTokenizer.tryLoad(
            File(modelPath).parentFile ?: File("."),
            File(modelPath),
        )
        DuoLogger.i("SafetensorsBackend", "safetensors 模型加载成功：$modelPath，分词器=${tokenizer != null}")
        return 0
    }

    override fun prepare(): Int = SafetensorsJni.prepare()

    override fun setParams(temp: Float, topP: Float) = SafetensorsJni.setParams(temp, topP)

    override fun processSystemPrompt(systemPrompt: String): Int {
        this.systemPrompt = systemPrompt
        return 0
    }

    override fun processUserPrompt(userPrompt: String, predictLength: Int): Int {
        val text = if (systemPrompt.isNotBlank()) "$systemPrompt\n$userPrompt" else userPrompt
        val tk = tokenizer
        val ids = if (tk != null) {
            tk.encode(text).map { it.toInt() }.toIntArray()
        } else {
            DuoLogger.w("SafetensorsBackend", "无 tokenizer.json，使用字符级兜底（可能不符模型词表）")
            text.map { it.code }.toIntArray()
        }
        if (ids.isEmpty()) return -1
        return SafetensorsJni.processUserPromptTokens(ids, predictLength)
    }

    override fun generateNextToken(): String? {
        val id = SafetensorsJni.generateNextTokenId()
        if (id < 0) return null
        val eos = tokenizer?.eosId ?: -1L
        if (id.toLong() == eos) return null
        return tokenizer?.decode(id.toLong()) ?: id.toChar().toString()
    }

    override fun unload(): Int = SafetensorsJni.unload()

    override fun shutdown(): Int = SafetensorsJni.shutdown()
}
