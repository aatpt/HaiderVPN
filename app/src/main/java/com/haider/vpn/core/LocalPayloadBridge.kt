package com.haider.vpn.core

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class LocalPayloadBridge(
    private val profile: VpnProfile,
    private val injectPayload: Boolean,
    private val protectSocket: (Socket) -> Boolean
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    var listenPort: Int = -1
        private set

    fun start(preferredPort: Int = 10809): Int {
        stop()
        val ss = try {
            ServerSocket(preferredPort, 128, InetAddress.getByName("127.0.0.1"))
        } catch (_: Exception) {
            ServerSocket(0, 128, InetAddress.getByName("127.0.0.1"))
        }
        serverSocket = ss
        listenPort = ss.localPort
        running.set(true)
        val kind = if (injectPayload) "جسر البايلود" else "الجسر المحلي"
        VpnLogStore.add("BRIDGE", "$kind يعمل على 127.0.0.1:$listenPort -> ${profile.server}:${profile.port}")

        pool.execute {
            while (running.get()) {
                try {
                    val client = ss.accept()
                    pool.execute { handleClient(client) }
                } catch (_: Exception) {
                    if (running.get()) break
                }
            }
        }
        return listenPort
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        listenPort = -1
    }

    private fun renderPayloadChunks(): List<ByteArray> {
        val ua = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36"
        var p = profile.customPayload
            .replace("\\r\\n", "\r\n")
            .replace("\\r", "\r")
            .replace("\\n", "\n")
            .replace("[crlf]", "\r\n", ignoreCase = true)
            .replace("[lfcr]", "\n\r", ignoreCase = true)
            .replace("[cr]", "\r", ignoreCase = true)
            .replace("[lf]", "\n", ignoreCase = true)
            .replace("[host_port]", "${profile.server}:${profile.port}", ignoreCase = true)
            .replace("[host]", profile.host, ignoreCase = true)
            .replace("[ip]", profile.server, ignoreCase = true)
            .replace("[port]", profile.port.toString(), ignoreCase = true)
            .replace("[protocol]", "HTTP/1.1", ignoreCase = true)
            .replace("[ua]", ua, ignoreCase = true)

        if (!p.endsWith("\r\n\r\n")) {
            p += if (p.endsWith("\r\n")) "\r\n" else "\r\n\r\n"
        }

        val splitRegex = Regex("\\[(?:delay_split|split)]", RegexOption.IGNORE_CASE)
        return p.split(splitRegex)
            .filter { it.isNotEmpty() }
            .map { it.toByteArray(Charsets.ISO_8859_1) }
    }

    private fun handleClient(localSock: Socket) {
        var remoteSock: Socket? = null
        try {
            localSock.tcpNoDelay = true
            val remote = Socket()
            remoteSock = remote
            protectSocket(remote)
            remote.tcpNoDelay = true
            remote.keepAlive = true
            remote.connect(InetSocketAddress(profile.server, profile.port), 10000)

            val rOut = remote.getOutputStream()
            val rIn = remote.getInputStream()

            if (injectPayload) {
                val chunks = renderPayloadChunks()
                chunks.forEachIndexed { idx, bytes ->
                    rOut.write(bytes)
                    rOut.flush()
                    if (idx < chunks.lastIndex) Thread.sleep(60)
                }

                remote.soTimeout = 7000
                val headerBuf = ByteArrayOutputStream()
                var matchState = 0
                while (headerBuf.size() < 8192) {
                    val b = rIn.read()
                    if (b == -1) break
                    headerBuf.write(b)
                    matchState = when {
                        matchState == 0 && b == '\r'.code -> 1
                        matchState == 1 && b == '\n'.code -> 2
                        matchState == 2 && b == '\r'.code -> 3
                        matchState == 3 && b == '\n'.code -> 4
                        b == '\r'.code -> 1
                        else -> 0
                    }
                    if (matchState == 4) break
                }
                remote.soTimeout = 0

                val respHeader = headerBuf.toString("ISO-8859-1")
                val firstLine = respHeader.substringBefore("\r\n").trim()
                if (firstLine.isNotEmpty()) {
                    VpnLogStore.add("PAYLOAD", "رد السيرفر: $firstLine")
                }
            }

            val lIn = localSock.getInputStream()
            val lOut = localSock.getOutputStream()

            val tUp = pool.submit {
                pipeStream(lIn, rOut)
                try { remote.shutdownOutput() } catch (_: Exception) {}
            }
            pipeStream(rIn, lOut)
            try { localSock.shutdownOutput() } catch (_: Exception) {}
            try { tUp.get(3, TimeUnit.SECONDS) } catch (_: Exception) { tUp.cancel(true) }
        } catch (e: Exception) {
            if (injectPayload) {
                VpnLogStore.add("WARN", "بايلود: ${e.message ?: "انقطع الاتصال"}")
            }
        } finally {
            try { localSock.close() } catch (_: Exception) {}
            try { remoteSock?.close() } catch (_: Exception) {}
        }
    }

    private fun pipeStream(input: InputStream, output: OutputStream) {
        val buf = ByteArray(65536)
        try {
            while (running.get()) {
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Exception) {}
    }
}
