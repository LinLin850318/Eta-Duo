package com.dlam.work.core

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import rikka.shizuku.Shizuku
import rikka.shizuku.Shizuku.OnBinderReceivedListener
import rikka.shizuku.Shizuku.OnRequestPermissionResultListener
import java.io.BufferedReader

/**
 * 权限桥：统一抽象「无线调试提权 / Root」两种提权通道。
 * - 无线调试提权：免 root，经系统 shell UID 执行 pm 等命令；
 * - Root：直接 su。
 * 全程 runCatching，任何失败都不影响主流程。
 */
object PermissionBridge {

    enum class Mode { NONE, ROOT, SHIZUKU, SHIZUKU_PENDING }

    data class ShellResult(val code: Int, val out: String, val err: String)

    private val _mode = MutableStateFlow(Mode.NONE)
    val mode: StateFlow<Mode> = _mode.asStateFlow()

    private val permissionCallbacks = mutableListOf<(Boolean) -> Unit>()

    private val binderListener = OnBinderReceivedListener { CoroutineScope(Dispatchers.IO).launch { refresh() } }
    private val permListener = OnRequestPermissionResultListener { _code, grantResult ->
        val granted = grantResult == PackageManager.PERMISSION_GRANTED
        permissionCallbacks.toList().forEach { it(granted) }
        permissionCallbacks.clear()
        CoroutineScope(Dispatchers.IO).launch { refresh() }
    }

    private var initialized = false

    // Root 探测结果缓存：避免每次 UI 刷新都 spawn su 进程（无提权设备会拖慢甚至 ANR）
    private var rootCache: Boolean? = null
    private var rootCacheAt: Long = 0
    private const val ROOT_CACHE_TTL = 30_000L

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        runCatching {
            Shizuku.addBinderReceivedListener(binderListener)
            Shizuku.addRequestPermissionResultListener(permListener)
        }
        // 提权探测（含 su 进程）放到后台线程，绝不在主线程阻塞，避免 ANR / 闪退
        CoroutineScope(Dispatchers.IO).launch { refresh() }
    }

    fun shizukuAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun shizukuGranted(): Boolean = runCatching {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /**
     * 检测 Root 可用性。
     * - 带 1.5s 超时：部分设备上 su 会挂起，超时即视为无 Root 并强制回收进程，绝不阻塞调用线程；
     * - 30s 结果缓存：避免 UI 高频刷新反复 spawn su 进程。
     * 全程 runCatching，任何失败都返回 false，不影响主流程。
     */
    fun rootAvailable(force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        if (!force && rootCache != null && now - rootCacheAt < ROOT_CACHE_TTL) return rootCache!!
        val result = runCatching {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "echo ok"))
            val holder = AtomicReference<String?>(null)
            val reader = Thread {
                try { holder.set(p.inputStream.bufferedReader().readLine()) } catch (_: Exception) {}
            }
            reader.start()
            reader.join(1500)
            val ok = holder.get() == "ok"
            if (!ok) p.destroyForcibly() else runCatching { p.waitFor() }
            ok
        }.getOrDefault(false)
        rootCache = result
        rootCacheAt = now
        return result
    }

    /** 请求无线调试提权权限；结果通过回调返回。 */
    fun requestShizukuPermission(onResult: (Boolean) -> Unit) {
        if (shizukuGranted()) { onResult(true); return }
        permissionCallbacks.add(onResult)
        runCatching { Shizuku.requestPermission(1001) }
    }

    private fun refresh() {
        _mode.value = when {
            rootAvailable() -> Mode.ROOT
            shizukuAvailable() && shizukuGranted() -> Mode.SHIZUKU
            shizukuAvailable() -> Mode.SHIZUKU_PENDING
            else -> Mode.NONE
        }
    }

    /** 主动刷新提权通道状态（如授予 Shizuku 权限后调用）。 */
    fun refreshNow() = refresh()

    /**
     * 无线调试提权 SDK 13.1.5 起 newProcess(String[], String[], String) 为私有方法，
     * 经反射调用即可（该方法随应用 APK 打包，不受系统 hidden-API 限制）。
     * 返回的进程对象继承自 Process。
     */
    private fun shizukuNewProcess(vararg cmd: String): Process {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java, Array<String>::class.java, String::class.java,
        )
        m.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return m.invoke(null, cmd, null, null) as Process
    }

    /** 经 Shizuku/Root 执行 shell 命令（优先 Shizuku，其次 Root）。 */
    suspend fun runShell(command: String): ShellResult = withContext(Dispatchers.IO) {
        runCatching {
            when {
                shizukuAvailable() && shizukuGranted() -> {
                    val p = shizukuNewProcess("sh", "-c", command)
                    val out = p.inputStream.bufferedReader().use(BufferedReader::readText)
                    val err = p.errorStream.bufferedReader().use(BufferedReader::readText)
                    val code = p.waitFor()
                    ShellResult(code, out, err)
                }
                rootAvailable() -> {
                    val p = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
                    val out = p.inputStream.bufferedReader().use(BufferedReader::readText)
                    val err = p.errorStream.bufferedReader().use(BufferedReader::readText)
                    val code = p.waitFor()
                    ShellResult(code, out, err)
                }
                else -> ShellResult(-1, "", "无可用提权通道（无线调试提权 / Root）")
            }
        }.getOrDefault(ShellResult(-1, "", "执行异常"))
    }
}
