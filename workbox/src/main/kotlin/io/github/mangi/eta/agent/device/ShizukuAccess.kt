package io.github.mangi.eta.agent.device

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import io.github.mangi.eta.core.AndroidAgentLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Shizuku 服务可达性/授权状态。UNKNOWN=尚未探测，UNAVAILABLE=管理器未安装或服务未运行。 */
internal enum class ShizukuAccessStatus { UNKNOWN, UNAVAILABLE, NOT_GRANTED, GRANTED, DENIED }

internal data class ShizukuAccessState(
    val status: ShizukuAccessStatus = ShizukuAccessStatus.UNKNOWN,
) {
    val isGranted: Boolean get() = status == ShizukuAccessStatus.GRANTED

    /** Shizuku 管理器服务是否可达（可发起授权）。 */
    val reachable: Boolean get() = status != ShizukuAccessStatus.UNAVAILABLE
}

/**
 * 提权通道的单一事实来源：
 * - Root：`su`（uid 0），优先；
 * - Shizuku：无线调试/连接助手下发的 shell（adb，uid 2000）或 root 变体，无 Root 时降级。
 *
 * 设备控制与一次性命令在 Root 不可用时自动降级到 Shizuku；两者都不可用才拒绝执行。
 */
internal object ShellElevation {
    val rootGranted: Boolean get() = RootAccess.isGranted
    val shizukuGranted: Boolean get() = ShizukuAccess.isGranted

    /** Root 或 Shizuku 任一可用即视为具备提权执行能力。 */
    val elevated: Boolean get() = rootGranted || shizukuGranted
}

/**
 * Shizuku 接入：探测、授权、以 shell 身份执行一次性命令。
 *
 * 注意：api 13.1.5 起 `Shizuku.newProcess` 转为私有，本项目锁定 13.0.0。
 * 所有方法都必须在 binder 存活时调用；进程执行不要在主线程调用。
 */
internal object ShizukuAccess {
    private const val PERMISSION_REQUEST_CODE = 0x5E17
    private const val MANAGER_PACKAGE = "moe.shizuku.privileged.api"

    private val mutableState = MutableStateFlow(ShizukuAccessState())
    val state: StateFlow<ShizukuAccessState> = mutableState.asStateFlow()
    val isGranted: Boolean get() = mutableState.value.isGranted
    val isReachable: Boolean get() = mutableState.value.reachable

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        mutableState.value = ShizukuAccessState(ShizukuAccessStatus.UNAVAILABLE)
    }
    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        val granted = grantResult == PackageManager.PERMISSION_GRANTED
        AndroidAgentLogger.info("Shizuku permission result: granted=$granted")
        mutableState.value = ShizukuAccessState(
            if (granted) ShizukuAccessStatus.GRANTED else ShizukuAccessStatus.DENIED,
        )
    }

    /** 仅注册监听，不弹授权；在 App 主进程 onCreate 调用。 */
    fun initialize() {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }.onFailure { error ->
            AndroidAgentLogger.warn("Shizuku listener registration failed: type=${error.javaClass.simpleName}")
        }
        refresh()
    }

    /** 依据当前 binder 与授权状态刷新；不触发授权弹窗。 */
    fun refresh() {
        val reachable = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!reachable) {
            mutableState.value = ShizukuAccessState(ShizukuAccessStatus.UNAVAILABLE)
            return
        }
        val granted = runCatching { Shizuku.checkSelfPermission() }
            .getOrDefault(PackageManager.PERMISSION_DENIED) == PackageManager.PERMISSION_GRANTED
        mutableState.value = ShizukuAccessState(
            if (granted) ShizukuAccessStatus.GRANTED else ShizukuAccessStatus.NOT_GRANTED,
        )
    }

    /**
     * 请求授权：服务可达时弹出 Shizuku 授权框；否则引导用户打开/安装 Shizuku 管理器。
     * 需在主线程调用（requestPermission 依赖调用方上下文线程）。
     */
    fun request(context: Context) {
        refresh()
        if (isReachable) {
            runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
                .onFailure { error ->
                    AndroidAgentLogger.warn("Shizuku request permission failed: type=${error.javaClass.simpleName}")
                }
            return
        }
        openManager(context)
    }

    /** 打开 Shizuku 管理器；未安装时跳转应用商店。 */
    fun openManager(context: Context) {
        val launch = runCatching {
            context.packageManager.getLaunchIntentForPackage(MANAGER_PACKAGE)
        }.getOrNull()
        if (launch != null) {
            runCatching {
                context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }
        val market = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("market://details?id=$MANAGER_PACKAGE"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { context.startActivity(market) }.isSuccess
        if (!opened) {
            runCatching {
                context.startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/RikkaApps/Shizuku/releases"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }
}

internal data class ShizukuCommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean,
    val truncated: Boolean = false,
) {
    val ok: Boolean get() = exitCode == 0 && !timedOut
}

/**
 * 经 Shizuku 以 shell（或 root 变体）身份执行一次性命令。
 * 返回 null 表示 Shizuku 不可用/未授权，调用方按原有 ROOT_REQUIRED 语义处理。
 * 含超时回收与有界输出收集，语义与 [BoundedRootCommandExecutor] 对齐。
 */
internal object ShizukuCommandExecutor {
    private const val PROCESS_TIMEOUT_EXIT_CODE = -2
    private const val IO_JOIN_TIMEOUT_MS = 2_000L
    private const val MAX_OUTPUT_BYTES = 2 * 1024 * 1024

    fun execute(
        command: String,
        timeoutSeconds: Long = 8,
        dir: String? = null,
    ): ShizukuCommandResult? {
        if (!ShizukuAccess.isGranted) return null
        val process = runCatching {
            Shizuku.newProcess(arrayOf("sh", "-c", command), null, dir)
        }.getOrElse { error ->
            AndroidAgentLogger.warn(
                "Shizuku newProcess failed: type=${error.javaClass.simpleName}",
            )
            return null
        }
        val output = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        // 读取线程先于 join() 返回写入，join 建立 happens-before，无需 volatile。
        var outputTruncated = false
        var stderrTruncated = false
        val outputThread = thread(name = "agent-shizuku-stdout") {
            runCatching { outputTruncated = output.boundedReadFrom(process.inputStream) }
        }
        val stderrThread = thread(name = "agent-shizuku-stderr") {
            runCatching { stderrTruncated = stderr.boundedReadFrom(process.errorStream) }
        }
        return try {
            val finished = runCatching {
                process.waitFor(timeoutSeconds.coerceIn(1, 60), TimeUnit.SECONDS)
            }.getOrDefault(false)
            if (!finished) {
                runCatching { process.destroy() }
                runCatching { process.waitFor(500, TimeUnit.MILLISECONDS) }
                if (process.alive()) runCatching { process.destroyForcibly() }
            }
            outputThread.join(IO_JOIN_TIMEOUT_MS)
            stderrThread.join(IO_JOIN_TIMEOUT_MS)
            ShizukuCommandResult(
                exitCode = if (finished) runCatching { process.exitValue() }.getOrDefault(-1)
                else PROCESS_TIMEOUT_EXIT_CODE,
                stdout = output.toString(Charsets.UTF_8.name()),
                stderr = stderr.toString(Charsets.UTF_8.name()),
                timedOut = !finished,
                truncated = outputTruncated || stderrTruncated,
            )
        } finally {
            runCatching { process.outputStream.close() }
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
        }
    }

    /** 有界读取：写满上限后排空管道，返回是否发生了截断。 */
    private fun ByteArrayOutputStream.boundedReadFrom(input: java.io.InputStream): Boolean {
        val buffer = ByteArray(8 * 1024)
        var truncated = false
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            val remaining = MAX_OUTPUT_BYTES - size()
            if (remaining > 0) write(buffer, 0, read.coerceAtMost(remaining))
            if (read > remaining) truncated = true
            if (truncated && remaining <= 0) {
                // 持续排空管道，避免子进程因写满缓冲区挂起
                while (input.read(buffer) >= 0) { /* drain */ }
                break
            }
        }
        return truncated
    }
}
