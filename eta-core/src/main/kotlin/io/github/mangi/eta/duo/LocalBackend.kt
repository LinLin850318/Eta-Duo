package io.github.mangi.eta.duo

/**
 * 本地推理后端统一契约。
 *
 * [DuoLocalEngine] 作为门面，按模型格式把请求分派给某个 [LocalBackend] 实现
 * （GGUF→[LlamaBackend]、ONNX→[OrtBackend]）。对话页只依赖本契约暴露的方法，
 * 与具体后端解耦。
 */
interface LocalBackend {
    /** 加载模型文件，返回 0 表示成功 */
    fun load(modelPath: String): Int

    /** 准备推理上下文（KV cache 等），返回 0 表示成功 */
    fun prepare(): Int

    /** 设置采样参数（温度 / Top-P），需在 prepare() 之前调用 */
    fun setParams(temp: Float, topP: Float)

    /** 注入系统提示词，返回 0 表示成功 */
    fun processSystemPrompt(systemPrompt: String): Int

    /** 注入用户提示词并设置最大生成长度，返回 0 表示成功 */
    fun processUserPrompt(userPrompt: String, predictLength: Int): Int

    /**
     * v0.1.30：多轮对话入口。historyBlob 为紧凑序列 "role\u0001content\u0002…"，
     * 后端按模型家族对话模板整体渲染（历史 + 本轮 user），替代「历史折叠进 system」。
     * 默认实现回退到单轮路径，保证旧后端不受影响。
     */
    fun processConversation(historyBlob: String, userPrompt: String, predictLength: Int): Int =
        processUserPrompt(userPrompt, predictLength)

    /** 清空对话历史（不影响已加载模型） */
    fun resetConversation(): Int = 0

    /** 当前模型家族标识（deepseek/qwen/kimi/gpt/generic），空串表示后端不支持 */
    fun familyInfo(): String = ""

    /** 生成下一个 token；返回 null 表示生成结束 */
    fun generateNextToken(): String?

    /** 卸载当前模型，返回 0 表示成功 */
    fun unload(): Int

    /** 关闭后端、释放全局资源，返回 0 表示成功 */
    fun shutdown(): Int
}
