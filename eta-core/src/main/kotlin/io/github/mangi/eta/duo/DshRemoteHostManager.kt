package io.github.mangi.eta.duo

import android.content.Context
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Eta Duo · 远程主机（SSH）管理 —— 移植自 dsh-Go 的「远程连接 / SSH 主机」能力。
 *
 * 用途与 dsh-Go 一致：把电脑/服务器上的 DSH（DeepSeek Harness）或任意远程环境接到手机上——
 * 通过 SSH 连接远程主机、执行命令、把远程端口转发到本机（远程 DSH Web 端口 → 本机 127.0.0.1，
 * 供网页直聊/引擎客户端直接复用同一套 DshClient 通道）。
 *
 * 凭据仅保存在应用私有目录（`files/dsh_remote_hosts.json`），密码可选「记住」；
 * 不上云、不进日志。连接全程经 JSch（mwiede 维护分支，支持现代 KEX/HostKey 算法）。
 */
object DshRemoteHostManager {

    data class HostConfig(
        val id: String,
        val name: String,
        val host: String,
        val port: Int,
        val username: String,
        /** 密码认证；空串表示使用私钥 */
        val password: String,
        /** 私钥路径（应用私有目录内）；空串表示用密码 */
        val privateKeyPath: String = "",
        /** 远程 DSH Web 端口（转发到本机时的目标端口），0 表示不转发 */
        val remoteWebPort: Int = 3080,
        /** 本机转发端口 */
        val localWebPort: Int = 3080,
    ) {
        val endpoint: String get() = "$username@$host:$port"
    }

    sealed class ConnectResult {
        data class Success(val session: Session, val message: String) : ConnectResult()
        data class Failure(val message: String) : ConnectResult()
    }

    private const val STORE_FILE = "dsh_remote_hosts.json"

    @Volatile
    private var activeSession: Session? = null

    @Volatile
    private var activeHostId: String? = null

    /** 当前已连接主机的本机转发地址（127.0.0.1:port），未连接/未转发为 null */
    @Volatile
    var localForward: String? = null
        private set

    // ── 主机档案存取 ────────────────────────────────────────────────────────

    private fun storeFile(context: Context): File = File(context.filesDir, STORE_FILE)

    fun listHosts(context: Context): List<HostConfig> = runCatching {
        val f = storeFile(context)
        if (!f.exists()) return@runCatching emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            HostConfig(
                id = o.optString("id"),
                name = o.optString("name"),
                host = o.optString("host"),
                port = o.optInt("port", 22),
                username = o.optString("username"),
                password = o.optString("password"),
                privateKeyPath = o.optString("privateKeyPath"),
                remoteWebPort = o.optInt("remoteWebPort", 3080),
                localWebPort = o.optInt("localWebPort", 3080),
            )
        }
    }.getOrDefault(emptyList())

    fun saveHost(context: Context, host: HostConfig) {
        val hosts = listHosts(context).filterNot { it.id == host.id } + host
        persist(context, hosts)
    }

    fun removeHost(context: Context, hostId: String) {
        persist(context, listHosts(context).filterNot { it.id == hostId })
    }

    private fun persist(context: Context, hosts: List<HostConfig>) {
        runCatching {
            val arr = JSONArray()
            hosts.forEach { h ->
                arr.put(
                    JSONObject()
                        .put("id", h.id)
                        .put("name", h.name)
                        .put("host", h.host)
                        .put("port", h.port)
                        .put("username", h.username)
                        .put("password", h.password)
                        .put("privateKeyPath", h.privateKeyPath)
                        .put("remoteWebPort", h.remoteWebPort)
                        .put("localWebPort", h.localWebPort),
                )
            }
            storeFile(context).writeText(arr.toString())
        }
    }

    // ── 连接与转发 ──────────────────────────────────────────────────────────

    /**
     * 连接远程主机并按配置建立本地转发。
     * 成功后 [localForward] 给出 `127.0.0.1:port`，可直接作为 DSH Web 引擎地址。
     */
    suspend fun connect(context: Context, host: HostConfig): ConnectResult = withContext(Dispatchers.IO) {
        disconnect()
        runCatching {
            val jsch = JSch()
            if (host.privateKeyPath.isNotBlank()) {
                jsch.addIdentity(host.privateKeyPath)
            }
            val session = jsch.getSession(host.username, host.host, host.port)
            if (host.password.isNotBlank()) session.setPassword(host.password)
            // 首次连接自动接受主机指纹（个人主机场景；严格校验场景自行录入 known_hosts）
            session.setConfig("StrictHostKeyChecking", "no")
            session.timeout = 15_000
            session.connect()

            val forward = if (host.remoteWebPort > 0) {
                runCatching {
                    session.setPortForwardingL("127.0.0.1", host.localWebPort, "127.0.0.1", host.remoteWebPort)
                    "127.0.0.1:${host.localWebPort}"
                }.getOrNull()
            } else null
            localForward = forward
            activeSession = session
            activeHostId = host.id
            ConnectResult.Success(
                session,
                if (forward != null) {
                    "已连接 ${host.endpoint}，远程端口已转发到 $forward"
                } else {
                    "已连接 ${host.endpoint}"
                },
            )
        }.getOrElse {
            ConnectResult.Failure(it.message ?: "连接失败：${it.javaClass.simpleName}")
        }
    }

    /** 在远程主机执行一次性命令并返回输出（远程环境体检 / 远程 DSH 状态检查用）。 */
    suspend fun execRemote(command: String, timeoutMs: Int = 15_000): String? = withContext(Dispatchers.IO) {
        val session = activeSession ?: return@withContext null
        runCatching {
            val channel = session.openChannel("exec") as com.jcraft.jsch.ChannelExec
            channel.setCommand(command)
            channel.inputStream = null
            val out = java.io.ByteArrayOutputStream()
            val err = java.io.ByteArrayOutputStream()
            channel.setOutputStream(out)
            channel.setErrStream(err)
            channel.connect(timeoutMs)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (channel.isConnected && !channel.isClosed && System.currentTimeMillis() < deadline) {
                Thread.sleep(60)
            }
            val text = out.toString("UTF-8").trim()
            val errText = err.toString("UTF-8").trim()
            channel.disconnect()
            if (text.isNotBlank()) text else errText.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    /** 断开当前连接与转发。 */
    fun disconnect() {
        runCatching { activeSession?.delPortForwardingL(3080) }
        runCatching { activeSession?.disconnect() }
        activeSession = null
        activeHostId = null
        localForward = null
    }

    val isConnected: Boolean
        get() = activeSession?.isConnected == true

    val connectedHostId: String?
        get() = activeHostId
}
