package com.haider.vpn.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.haider.vpn.R
import com.haider.vpn.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL

enum class VpnState { DISCONNECTED, CONNECTING, CONNECTED }

data class VpnRuntimeSnapshot(
    val state: VpnState = VpnState.DISCONNECTED,
    val profileName: String = "",
    val connectedSinceMs: Long = 0L,
    val txBytes: Long = 0L,
    val rxBytes: Long = 0L,
    val txSpeedBps: Long = 0L,
    val rxSpeedBps: Long = 0L,
    val pingMs: Long = -1L,
    val errorMsg: String = ""
)

class XrayVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.haider.vpn.START"
        const val ACTION_STOP = "com.haider.vpn.STOP"
        const val ACTION_PING = "com.haider.vpn.PING"
        private const val CHANNEL_ID = "haider_vpn_channel"
        private const val NOTIF_ID = 707

        private val _runtime = MutableStateFlow(VpnRuntimeSnapshot())
        val runtime: StateFlow<VpnRuntimeSnapshot> = _runtime
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private var xrayProcess: Process? = null
    private var payloadBridge: LocalPayloadBridge? = null
    private var tproxyThread: Thread? = null
    private var currentSocksPort: Int = 10808
    @Volatile
    private var lastXrayOutput: String = ""
    @Volatile
    private var stopping = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                VpnLogStore.add("INFO", "تم طلب قطع الاتصال")
                stopVpnInternal()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PING -> {
                scope.launch { measurePingOnce() }
                return START_STICKY
            }
            else -> {
                val store = ProfileStore(this)
                val profile = store.getActive()
                if (profile == null) {
                    _runtime.value = VpnRuntimeSnapshot(errorMsg = "لا يوجد ملف نشط للاتصال")
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundSafe(profile.name, "جاري الاتصال...")
                scope.launch { startVpnInternal(profile) }
                return START_STICKY
            }
        }
    }

    private fun pickFreePort(preferred: Int): Int {
        return try {
            ServerSocket(preferred, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        } catch (_: Exception) {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        }
    }

    private suspend fun startVpnInternal(profile: VpnProfile) {
        stopVpnInternal(updateState = false)
        stopping = false
        lastXrayOutput = ""
        _runtime.value = VpnRuntimeSnapshot(
            state = VpnState.CONNECTING,
            profileName = profile.name
        )

        try {
            VpnLogStore.add("INFO", "بدء الاتصال بـ ${profile.name} (${profile.network.uppercase()})")

            val xrayBin = File(applicationInfo.nativeLibraryDir, "libxray.so")
            if (!xrayBin.exists()) {
                throw IllegalStateException("نواة Xray غير موجودة في ${applicationInfo.nativeLibraryDir}")
            }
            if (!xrayBin.canExecute()) {
                xrayBin.setExecutable(true, false)
            }
            VpnLogStore.add("INFO", "نواة Xray جاهزة (${xrayBin.length() / 1024} KB)")

            currentSocksPort = pickFreePort(10808)
            var bridgePort: Int? = null
            if (profile.usesPayloadBridge()) {
                val bridge = LocalPayloadBridge(profile) { sock -> protect(sock) }
                bridgePort = bridge.start(pickFreePort(10809))
                payloadBridge = bridge
            }

            val cfgJson = ConfigCodec.buildXrayClientConfig(profile, currentSocksPort, bridgePort)
            val cfgFile = File(filesDir, "xray_client.json")
            cfgFile.writeText(cfgJson, Charsets.UTF_8)

            launchXrayProcess(xrayBin, cfgFile)

            var socksReady = false
            for (i in 0 until 45) {
                if (stopping) return
                val proc = xrayProcess
                if (proc != null && !proc.isAlive) {
                    val code = try { proc.exitValue() } catch (_: Exception) { -1 }
                    delay(120)
                    val detail = lastXrayOutput.ifBlank { VpnLogStore.lastErrors(2) }
                    VpnLogStore.add("ERR", "توقفت النواة (code=$code): $detail")
                    throw IllegalStateException("توقفت نواة Xray (رمز $code): ${detail.take(120)}")
                }
                if (isLocalPortOpen(currentSocksPort)) {
                    socksReady = true
                    break
                }
                delay(150)
            }
            if (!socksReady) {
                val detail = lastXrayOutput.ifBlank { "لم يفتح البورت $currentSocksPort" }
                VpnLogStore.add("ERR", "تعذر فتح البورت المحلي: $detail")
                throw IllegalStateException("تعذر تشغيل نواة Xray: ${detail.take(110)}")
            }
            VpnLogStore.add("OK", "نواة Xray تعمل على 127.0.0.1:$currentSocksPort")

            val builder = Builder()
                .setSession(getString(R.string.app_name))
                .setMtu(profile.mtu)
                .addAddress("10.10.10.2", 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer(profile.dns1.ifBlank { "1.1.1.1" })
                .addDnsServer(profile.dns2.ifBlank { "8.8.8.8" })

            try {
                builder.addDisallowedApplication(packageName)
            } catch (_: Exception) {}

            val pfd = builder.establish() ?: throw IllegalStateException("تم رفض إذن الـ VPN من النظام")
            tunInterface = pfd

            val tproxyYaml = buildString {
                append("tunnel:\n")
                append("  mtu: ").append(profile.mtu).append("\n")
                append("  ipv4: 10.10.10.2\n\n")
                append("socks5:\n")
                append("  port: ").append(currentSocksPort).append("\n")
                append("  address: 127.0.0.1\n")
                append("  udp: 'udp'\n\n")
                append("misc:\n")
                append("  task-stack-size: 81920\n")
                append("  connect-timeout: 5000\n")
                append("  read-write-timeout: 60000\n")
                append("  log-level: warn\n")
            }
            val tproxyFile = File(filesDir, "tproxy.yml")
            tproxyFile.writeText(tproxyYaml, Charsets.UTF_8)

            tproxyThread = Thread {
                try {
                    TProxyService.TProxyStartService(tproxyFile.absolutePath, pfd.fd)
                } catch (t: Throwable) {
                    VpnLogStore.add("ERR", "TUN خطأ: ${t.message}")
                }
            }.apply {
                name = "HevSocks5Tunnel"
                isDaemon = true
                start()
            }

            val now = System.currentTimeMillis()
            _runtime.value = VpnRuntimeSnapshot(
                state = VpnState.CONNECTED,
                profileName = profile.name,
                connectedSinceMs = now
            )
            val modeText = when (profile.network) {
                "xhttp" -> "XHTTP متعدد المسارات"
                "ws" -> "WebSocket"
                "tcp_payload" -> "TCP + بايلود مخصص"
                else -> if (profile.usesPayloadBridge()) "TCP + بايلود" else "TCP"
            }
            VpnLogStore.add("OK", "تم الاتصال بنجاح ($modeText)")
            updateNotification(profile.name, "متصل • $modeText")
            startMonitorAndWatchdog(xrayBin, cfgFile)
            scope.launch {
                delay(700)
                measurePingOnce()
            }
        } catch (e: Exception) {
            VpnLogStore.add("ERR", e.message ?: "فشل الاتصال")
            stopVpnInternal(updateState = false)
            _runtime.value = VpnRuntimeSnapshot(
                state = VpnState.DISCONNECTED,
                errorMsg = e.message ?: "فشل الاتصال"
            )
            stopSelf()
        }
    }

    private fun launchXrayProcess(xrayBin: File, cfgFile: File) {
        try { xrayProcess?.destroyForcibly() } catch (_: Exception) {}
        val pb = ProcessBuilder(xrayBin.absolutePath, "run", "-c", cfgFile.absolutePath)
            .directory(filesDir)
            .redirectErrorStream(true)
        val env = pb.environment()
        env["XRAY_LOCATION_ASSET"] = filesDir.absolutePath
        env["XRAY_LOCATION_CONFIG"] = filesDir.absolutePath
        env["HOME"] = filesDir.absolutePath
        env["TMPDIR"] = cacheDir.absolutePath
        env["GOMEMLIMIT"] = "48MiB"
        val proc = pb.start()
        xrayProcess = proc
        Thread {
            try {
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty()) {
                            lastXrayOutput = trimmed
                            VpnLogStore.add("XRAY", trimmed)
                        }
                    }
                }
            } catch (_: Exception) {}
        }.apply {
            name = "XrayLogReader"
            isDaemon = true
            start()
        }
    }

    private fun startMonitorAndWatchdog(xrayBin: File, cfgFile: File) {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            var prevTx = 0L
            var prevRx = 0L
            var tick = 0
            while (isActive && !stopping) {
                delay(1000)
                tick++
                val proc = xrayProcess
                if (proc != null && !proc.isAlive && !stopping) {
                    VpnLogStore.add("WARN", "إعادة تشغيل نواة Xray تلقائياً...")
                    try {
                        launchXrayProcess(xrayBin, cfgFile)
                    } catch (_: Exception) {}
                }

                try {
                    val stats = TProxyService.TProxyGetStats()
                    if (stats != null && stats.size >= 4) {
                        val tx = stats[1].coerceAtLeast(0L)
                        val rx = stats[3].coerceAtLeast(0L)
                        val txSpd = (tx - prevTx).coerceAtLeast(0L)
                        val rxSpd = (rx - prevRx).coerceAtLeast(0L)
                        prevTx = tx
                        prevRx = rx
                        _runtime.value = _runtime.value.copy(
                            txBytes = tx,
                            rxBytes = rx,
                            txSpeedBps = txSpd,
                            rxSpeedBps = rxSpd
                        )
                    }
                } catch (_: Throwable) {}

                if (tick % 25 == 0) {
                    measurePingOnce()
                }
            }
        }
    }

    private fun measurePingOnce() {
        if (_runtime.value.state != VpnState.CONNECTED) return
        val start = System.currentTimeMillis()
        try {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", currentSocksPort))
            val conn = URL("http://cp.cloudflare.com/generate_204").openConnection(proxy)
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.getInputStream().use { }
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            _runtime.value = _runtime.value.copy(pingMs = elapsed)
            VpnLogStore.add("OK", "فحص البنق: ${elapsed} ms")
        } catch (e: Exception) {
            _runtime.value = _runtime.value.copy(pingMs = -1L)
            VpnLogStore.add("WARN", "فشل فحص البنق: ${e.message ?: "انتهت المهلة"}")
        }
    }

    private fun isLocalPortOpen(port: Int): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 150)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun stopVpnInternal(updateState: Boolean = true) {
        stopping = true
        monitorJob?.cancel()
        monitorJob = null
        try { TProxyService.TProxyStopService() } catch (_: Throwable) {}
        try { tunInterface?.close() } catch (_: Exception) {}
        tunInterface = null
        try { xrayProcess?.destroyForcibly() } catch (_: Exception) {}
        xrayProcess = null
        try { payloadBridge?.stop() } catch (_: Exception) {}
        payloadBridge = null
        tproxyThread = null
        if (updateState) {
            _runtime.value = VpnRuntimeSnapshot(state = VpnState.DISCONNECTED)
        }
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
    }

    override fun onRevoke() {
        stopVpnInternal()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpnInternal()
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(CHANNEL_ID, "حيدر في بي ان", NotificationManager.IMPORTANCE_LOW)
                mgr.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(title: String, subtitle: String): Notification {
        ensureChannel()
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, XrayVpnService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vpn_shield)
            .setContentTitle("حيدر في بي ان — $title")
            .setContentText(subtitle)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "قطع الاتصال", stopIntent)
            .build()
    }

    private fun startForegroundSafe(title: String, subtitle: String) {
        val notif = buildNotification(title, subtitle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(title: String, subtitle: String) {
        try {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.notify(NOTIF_ID, buildNotification(title, subtitle))
        } catch (_: Exception) {}
    }
}
