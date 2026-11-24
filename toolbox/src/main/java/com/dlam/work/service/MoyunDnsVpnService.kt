package com.dlam.work.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.dlam.work.R
import com.moyun.ui.core.log.MoyunLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * 「净广」本地 DNS 广告拦截（参考 Speak 发行包中自研净广项目，墨云自有实现）。
 *
 * 原理：VpnService 仅接管 DNS 流量（不路由其它流量），把发往虚拟 DNS 的查询转发到上游解析器；
 * 命中广告 / 追踪域名清单时直接返回 0.0.0.0，实现应用内、全局无代理的广告域名拦截。
 *
 * 隐私与边界：不修改系统 hosts、不接管 TCP、不读取用户内容；拦截清单内置常见广告/统计域名，
 * 可随时关闭。所有处理都在本机完成。
 */
class MoyunDnsVpnService : VpnService() {

    companion object {
        private const val CHANNEL_ID = "moyun_dns_vpn"
        private const val NOTIF_ID = 2010
        private const val VPN_ADDRESS = "10.8.0.2"
        private const val VPN_DNS = "10.8.0.1"
        private const val UPSTREAM_DNS = "223.5.5.5"
        private const val MTU = 1500

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var blockedCount: Int = 0
            private set

        /** 常见广告 / 追踪 / 统计域名（后缀匹配）。 */
        val BLOCKLIST: Set<String> = setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "google-analytics.com", "googletagmanager.com", "adservice.google.com",
            "umeng.com", "umengcloud.com", "cnzz.com", "miaozhen.com", "irs01.com",
            "tanx.com", "alimama.com", "mmstat.com", "scorecardresearch.com",
            "admaster.com.cn", "gdt.qq.com", "pingjs.qq.com", "beacon.qq.com",
            "sensorsdata.cn", "growingio.com", "appsflyer.com", "adjust.com",
            "facebook.com/tr", "ads-twitter.com", "ads.linkedin.com",
            "cpro.baidu.com", "pos.baidu.com", "dup.baidustatic.com",
            "ad.doubleclick.net", "pagead2.googlesyndication.com",
            "app-measurement.com", "firebase-settings.crashlytics.com",
            "tracking.miui.com", "metrics.miui.com", "adv.sec.miui.com",
            "api.ad.xiaomi.com", "advertising.hicloud.com", "ads.oppomobile.com",
            "adx.oppomobile.com", "tracking.oppo.com", "ad.samsungadhub.com",
            "ads.vivo.com.cn", "adnet.vivo.com.cn", "adx.vivo.com.cn"
        )

        fun start(context: Context): Boolean {
            val intent = VpnService.prepare(context)
            if (intent != null) return false
            context.startService(Intent(context, MoyunDnsVpnService::class.java))
            return true
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MoyunDnsVpnService::class.java))
        }

        fun isBlocked(host: String): Boolean {
            val h = host.trimEnd('.').lowercase()
            return BLOCKLIST.any { h == it || h.endsWith(".$it") }
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var job: Job? = null
    private var upstream: DatagramSocket? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        startForegroundSafely()
        if (tun == null) startTunnel()
        return START_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "净广 DNS 过滤", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("净广 · DNS 广告拦截")
            .setContentText("已拦截 $blockedCount 次广告域名解析")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun startForegroundSafely() {
        runCatching { startForeground(NOTIF_ID, buildNotification()) }
            .onFailure { MoyunLog.w("DnsVpn", "前台通知失败（不影响 VPN）：${it.message}") }
    }

    private fun startTunnel() {
        runCatching {
            val builder = Builder()
                .setSession("净广 DNS 广告拦截")
                .setMtu(MTU)
                .addAddress(VPN_ADDRESS, 32)
                .addDnsServer(VPN_DNS)
                .addRoute(VPN_DNS, 32)
                .setBlocking(true)
            val fd = builder.establish() ?: throw IllegalStateException("VPN 建立被拒绝（未授权）")
            tun = fd
            upstream = DatagramSocket().apply { soTimeout = 4000 }
            running = true
            MoyunLog.i("DnsVpn", "净广已启动：DNS=$VPN_DNS 上游=$UPSTREAM_DNS")
            job = scope.launch { ioLoop() }
        }.onFailure {
            MoyunLog.e("DnsVpn", "启动失败", it)
            running = false
            stopSelf()
        }
    }

    private fun ioLoop() {
        val input = FileInputStream(tun!!.fileDescriptor)
        val output = FileOutputStream(tun!!.fileDescriptor)
        val buffer = ByteArray(MTU)
        while (running) {
            val length = runCatching { input.read(buffer) }.getOrElse { -1 }
            if (length <= 0) break
            runCatching { handlePacket(buffer, length, output) }
        }
    }

    /** 解析 IPv4 + UDP 包，仅处理 DNS（53 端口）。 */
    private fun handlePacket(packet: ByteArray, length: Int, out: FileOutputStream) {
        if (length < 28) return
        val version = (packet[0].toInt() shr 4) and 0xF
        if (version != 4) return
        val ihl = (packet[0].toInt() and 0xF) * 4
        if (length < ihl + 8) return
        val protocol = packet[9].toInt() and 0xFF
        if (protocol != 17) return // UDP only

        val srcIp = packet.copyOfRange(12, 16)
        val dstIp = packet.copyOfRange(16, 20)
        val srcPort = u16(packet, ihl)
        val dstPort = u16(packet, ihl + 2)
        if (dstPort != 53) return

        val dnsLen = length - ihl - 8
        if (dnsLen <= 12) return
        val query = packet.copyOfRange(ihl + 8, ihl + 8 + dnsLen)
        val qname = dnsQuestionName(query) ?: return

        val response: ByteArray = if (isBlocked(qname)) {
            blockedCount++
            refreshNotification()
            blockedResponse(query)
        } else {
            forward(query) ?: return
        }

        val udp = ByteArray(8 + response.size)
        putU16(udp, 0, dstPort); putU16(udp, 2, srcPort)
        putU16(udp, 4, 8 + response.size); putU16(udp, 6, 0)
        System.arraycopy(response, 0, udp, 8, response.size)

        val total = 20 + udp.size
        val ip = ByteArray(20)
        ip[0] = 0x45
        putU16(ip, 2, total)
        putU16(ip, 4, 0)
        ip[8] = 64
        ip[9] = 17
        System.arraycopy(dstIp, 0, ip, 12, 4) // src = 原目的（虚拟 DNS）
        System.arraycopy(srcIp, 0, ip, 16, 4) // dst = 原客户端
        out.write(ip)
        out.write(udp)
    }

    private fun forward(query: ByteArray): ByteArray? = runCatching {
        val sock = upstream ?: return null
        val server = InetAddress.getByName(UPSTREAM_DNS)
        sock.send(DatagramPacket(query, query.size, server, 53))
        val buf = ByteArray(2048)
        val resp = DatagramPacket(buf, buf.size)
        sock.receive(resp)
        buf.copyOfRange(0, resp.length)
    }.getOrNull()

    /** 命中拦截：构造 A 记录 = 0.0.0.0 的响应。 */
    private fun blockedResponse(query: ByteArray): ByteArray {
        val qEnd = dnsQuestionEnd(query) ?: return query
        val answer = ByteArray(16)
        answer[0] = 0xC0.toByte(); answer[1] = 0x0C
        putU16(answer, 2, 1)     // TYPE A
        putU16(answer, 4, 1)     // CLASS IN
        answer[6] = 0; answer[7] = 0; answer[8] = 0; answer[9] = 60 // TTL 60
        putU16(answer, 10, 4)    // RDLENGTH
        // RDATA 0.0.0.0
        val out = ByteArray(qEnd + answer.size)
        System.arraycopy(query, 0, out, 0, qEnd)
        System.arraycopy(answer, 0, out, qEnd, answer.size)
        out[2] = (out[2].toInt() or 0x80).toByte() // QR = 1
        out[3] = (out[3].toInt() or 0x80).toByte() // RA = 1
        putU16(out, 6, 1) // ANCOUNT = 1
        return out
    }

    private fun dnsQuestionName(packet: ByteArray): String? {
        var i = 12
        val sb = StringBuilder()
        while (i < packet.size) {
            val len = packet[i].toInt() and 0xFF
            if (len == 0) break
            if (len > 63 || i + 1 + len > packet.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(packet, i + 1, len, Charsets.US_ASCII))
            i += 1 + len
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    private fun dnsQuestionEnd(packet: ByteArray): Int? {
        var i = 12
        while (i < packet.size) {
            val len = packet[i].toInt() and 0xFF
            if (len == 0) return (i + 5).coerceAtMost(packet.size) // + QTYPE/QCLASS
            i += 1 + len
        }
        return null
    }

    private fun refreshNotification() {
        if (blockedCount % 10 != 0) return
        runCatching {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .notify(NOTIF_ID, buildNotification())
        }
    }

    private fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun putU16(b: ByteArray, off: Int, v: Int) {
        b[off] = ((v shr 8) and 0xFF).toByte()
        b[off + 1] = (v and 0xFF).toByte()
    }

    override fun onRevoke() {
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        job?.cancel()
        runCatching { upstream?.close() }
        runCatching { tun?.close() }
        upstream = null
        tun = null
        super.onDestroy()
    }
}
