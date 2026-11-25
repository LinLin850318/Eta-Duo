package io.github.mangi.eta.duo

import io.github.mangi.eta.duo.DuoLogger

/**
 * GGUF 原生推理桥接（libduogguf，基于 llama.cpp 从源码构建）。
 *
 * JNI 函数名对应 `Java_io_github_mangi_eta_duo_LlamaJni_*`，由 [libduogguf] 实现。
 * 全局单例：同一时刻仅加载一个 GGUF 模型（与底层 llama.cpp 全局状态一致）。
 */
object LlamaJni {
    init {
        // libduogguf 由 DuoLocalEngine 在 init() 中按需 System.loadLibrary，此处仅声明。
    }

    external fun init(nativeLibDir: String): Int
    external fun load(modelPath: String): Int
    external fun prepare(): Int
    external fun systemInfo(): String
    external fun setParams(temp: Float, topP: Float)
    external fun processSystemPrompt(systemPrompt: String): Int
    external fun processUserPrompt(userPrompt: String, predictLength: Int): Int

    /** v0.1.30：多轮对话入口；historyBlob 为 "role\u0001content\u0002…" 紧凑序列 */
    external fun processConversation(historyBlob: String, userPrompt: String, predictLength: Int): Int

    /** 清空对话历史（不影响已加载模型） */
    external fun resetConversation(): Int

    /** 当前加载模型的家族标识（deepseek/qwen/kimi/gpt/generic），用于界面展示 */
    external fun familyInfo(): String

    external fun generateNextToken(): String?
    external fun unload(): Int
    external fun shutdown(): Int
}
