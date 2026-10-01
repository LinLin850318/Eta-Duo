package io.github.mangi.eta.duo

import io.github.mangi.eta.duo.DuoLogger

/**
 * Eta Duo · GGUF 本地推理引擎桥接（P0）。
 *
 * 通过 JNI 调用原生 [libduogguf]（基于 llama.cpp 交叉编译）实现端侧 GGUF 模型推理，
 * API 对齐 llama.android 官方示例（init / load / prepare / process 提示词 / generateNextToken / unload / shutdown）。
 *
 * 容错策略：若当前迭代尚未打包原生库，[isAvailable]=false，UI 给出明确状态，
 * 不加载、不调用任何 [external] 方法，避免 [UnsatisfiedLinkError] 影响其它功能。
 */
object DuoLocalEngine {
    /** 原生推理引擎是否可用（libduogguf 是否已打包并成功加载） */
    var isAvailable: Boolean = false
        private set

    init {
        isAvailable = try {
            System.loadLibrary("duogguf")
            DuoLogger.i("DuoLocalEngine", "原生推理引擎 libduogguf 已加载")
            true
        } catch (t: Throwable) {
            DuoLogger.w("DuoLocalEngine", "原生推理引擎未集成（libduogguf 缺失）：${t.message}")
            false
        }
    }

    /** 初始化引擎，nativeLibDir 为 native 库所在目录（通常为应用 lib 路径） */
    external fun init(nativeLibDir: String): Int

    /** 加载 GGUF 模型，返回 0 表示成功 */
    external fun load(modelPath: String): Int

    /** 准备上下文（分配 KV cache 等），返回 0 表示成功 */
    external fun prepare(): Int

    /** 返回引擎/设备信息（CPU 指令集等） */
    external fun systemInfo(): String

    /** 设置采样参数（温度 / Top-P），需在 prepare() 之前调用 */
    external fun setParams(temp: Float, topP: Float)

    /** 注入系统提示词，返回 0 表示成功 */
    external fun processSystemPrompt(systemPrompt: String): Int

    /** 注入用户提示词并设置最大生成长度，返回 0 表示成功 */
    external fun processUserPrompt(userPrompt: String, predictLength: Int): Int

    /** 生成下一个 token；返回 null 表示生成结束 */
    external fun generateNextToken(): String?

    /** 卸载当前模型，返回 0 表示成功 */
    external fun unload(): Int

    /** 关闭引擎、释放全局资源，返回 0 表示成功 */
    external fun shutdown(): Int
}
