package io.github.mangi.eta.duo

/**
 * GGUF 后端：委托 [LlamaJni]（llama.cpp 原生推理）。
 * 全局单例——与底层 llama.cpp 的单一模型全局状态一致。
 */
object LlamaBackend : LocalBackend {
    override fun load(modelPath: String): Int = LlamaJni.load(modelPath)
    override fun prepare(): Int = LlamaJni.prepare()
    override fun setParams(temp: Float, topP: Float) = LlamaJni.setParams(temp, topP)
    override fun processSystemPrompt(systemPrompt: String): Int = LlamaJni.processSystemPrompt(systemPrompt)
    override fun processUserPrompt(userPrompt: String, predictLength: Int): Int =
        LlamaJni.processUserPrompt(userPrompt, predictLength)

    override fun generateNextToken(): String? = LlamaJni.generateNextToken()
    override fun unload(): Int = LlamaJni.unload()
    override fun shutdown(): Int = LlamaJni.shutdown()
}
