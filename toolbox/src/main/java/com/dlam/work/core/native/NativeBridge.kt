package com.dlam.work.core.native

import android.util.Log

/**
 * 原生后端桥：统一加载并调用三个原生 .so（打包进 lib/arm64-v8a/）。
 * - libworkbox_cpp.so  ：C++ 性能采样 + JNI 桥（唯一 JNI 入口）；
 * - libworkbox_rust.so ：Rust 核心（SHA-256 / 版本比较，纯 C FFI）；
 * - libworkbox_go.so   ：Go 主引擎（shell 执行 / 更新比对，纯 C FFI）。
 *
 * 所有原生方法均由 C++ 桥经 dlopen/dlsym 转发，Kotlin 侧仅声明 external 函数。
 * 加载与调用全程 runCatching，原生库缺失时不会崩溃，仅返回降级结果。
 */
object NativeBridge {

    private const val TAG = "NativeBridge"
    private var loaded = false

    /** 加载三个原生库（顺序无关，C++ 桥在首次调用时按需 dlopen Go/Rust）。 */
    fun init() {
        if (loaded) return
        try {
            System.loadLibrary("workbox_cpp")
            System.loadLibrary("workbox_rust")
            System.loadLibrary("workbox_go")
            loaded = true
            Log.i(TAG, "原生后端加载成功：cpp + rust + go")
        } catch (e: Throwable) {
            Log.e(TAG, "原生后端加载失败（将降级为纯 Kotlin 实现）：${e.message}")
        }
    }

    /** 原生后端是否可用（库已成功加载）。 */
    fun isAvailable(): Boolean = loaded

    // ---- C++ ----
    external fun nativeCppVersion(): String
    external fun nativeSamplePerf(): String

    // ---- Rust ----
    external fun nativeRsSha256(path: String): String
    external fun nativeCompareVersion(a: String, b: String): Int

    // ---- Go ----
    external fun nativeGoVersion(): String
    external fun nativeRunShell(cmd: String): String
    external fun nativeCheckUpdate(current: String, remote: String): String

    /** 聚合三个引擎版本，用于「原生后端」状态展示；库不可用时返回降级说明。 */
    fun backendVersions(): String = runCatching {
        "cpp ${nativeCppVersion()} · rust(core) · go ${nativeGoVersion()}"
    }.getOrDefault("原生后端未加载（纯 Kotlin 降级）")
}
