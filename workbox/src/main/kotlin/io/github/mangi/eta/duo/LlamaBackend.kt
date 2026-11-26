package io.github.mangi.eta.duo

/**
 * GGUF 后端：委托 [LlamaJni]（llama.cpp 原生推理）。
 * 全局单例——与底层 llama.cpp 的单一模型全局状态一致。
 */
object LlamaBackend : LocalBackend {

    /** 最近一次失败原因（供门面/UI 透传，便于定位） */
    var lastError: String = ""

    override fun load(modelPath: String): Int {
        val rc = LlamaJni.load(modelPath)
        lastError = if (rc != 0) {
            "GGUF 加载失败：llama.cpp 内部返回 null（模型损坏 / 格式不被支持 / 设备内存不足，" +
                "详见设备 logcat 中 'duogguf' 标签的 native 日志）"
        } else ""
        return rc
    }

    override fun prepare(): Int = LlamaJni.prepare()
    override fun setParams(temp: Float, topP: Float) = LlamaJni.setParams(temp, topP)
    override fun processSystemPrompt(systemPrompt: String): Int = LlamaJni.processSystemPrompt(systemPrompt)
    override fun processUserPrompt(userPrompt: String, predictLength: Int): Int =
        LlamaJni.processUserPrompt(userPrompt, predictLength)

    override fun generateNextToken(): String? = LlamaJni.generateNextToken()
    override fun processConversation(historyBlob: String, userPrompt: String, predictLength: Int): Int =
        LlamaJni.processConversation(historyBlob, userPrompt, predictLength)
    override fun resetConversation(): Int = LlamaJni.resetConversation()
    override fun familyInfo(): String = runCatching { LlamaJni.familyInfo() }.getOrDefault("")
    override fun unload(): Int = LlamaJni.unload()
    override fun shutdown(): Int = LlamaJni.shutdown()
}
