package io.github.mangi.eta.duo

/**
 * safetensors 原生推理桥接（libsafetensors，自研 Llama 前向引擎）。
 *
 * JNI 函数名对应 `Java_io_github_mangi_eta_duo_SafetensorsJni_*`，由 [libsafetensors] 实现。
 * 全局单例：同一时刻仅加载一个 safetensors 模型（与底层引擎全局状态一致）。
 * 分词/解码由 Kotlin 侧 [HfTokenizer] 负责，本层只处理 token id 与贪心解码。
 */
object SafetensorsJni {
    init {
        // libsafetensors 由 DuoLocalEngine 在 init() 中按需 System.loadLibrary，此处仅声明。
    }

    external fun load(modelPath: String): Int
    /** 最近一次 [load] 失败的人类可读原因（成功时为空字符串） */
    external fun lastError(): String
    external fun prepare(): Int
    external fun systemInfo(): String
    external fun setParams(temp: Float, topP: Float)
    /** 预填充：传入已分词的 token id 数组与最大生成长度，返回 0 表示成功 */
    external fun processUserPromptTokens(tokenIds: IntArray, predictLength: Int): Int
    /** 流式吐 token：返回待吐 token id，结束返回 -1 */
    external fun generateNextTokenId(): Int
    external fun unload(): Int
    external fun shutdown(): Int
}
