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

    /** 生成下一个 token；返回 null 表示生成结束 */
    fun generateNextToken(): String?

    /** 卸载当前模型，返回 0 表示成功 */
    fun unload(): Int

    /** 关闭后端、释放全局资源，返回 0 表示成功 */
    fun shutdown(): Int
}
