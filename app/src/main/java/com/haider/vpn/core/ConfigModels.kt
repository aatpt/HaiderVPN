package com.haider.vpn.core

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

object BrandInfo {
    const val AUTHOR = "ملفات حيدر عادل"
    const val CHANNEL_URL = "https://t.me/EXHXX78"
}

object PayloadPresets {
    data class Preset(val title: String, val payload: String)

    val list = listOf(
        Preset(
            "مراسلات ويكيبيديا (HTTP/1.1)",
            "GET / HTTP/1.1[crlf]Host: [host][crlf]X-Online-Host: [host][crlf]Connection: Keep-Alive[crlf]User-Agent: [ua][crlf][crlf]"
        ),
        Preset(
            "زين العراق 567 (سريع)",
            "HTTP/567 6[crlf]Host: [host][crlf]X-Online-Host: [host][crlf]Connection: Keep-Alive[crlf][crlf]"
        ),
        Preset(
            "بايلود 78 2026 (Upgrade)",
            "HTTP/78 2026[crlf]Host: [host][crlf]Upgrade: websocket[crlf]Connection: Upgrade[crlf][crlf]"
        ),
        Preset(
            "تجاوز DPI بالتقسيم (Split)",
            "GET / HTTP/1.1[crlf]Host: [host][crlf][crlf][split]CONNECT [host_port] HTTP/1.1[crlf]Host: [host][crlf]Connection: Keep-Alive[crlf][crlf]"
        )
    )
}

data class VpnProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "ملف حيدر عادل",
    val server: String,
    val port: Int = 80,
    val uuid: String,
    val network: String = "xhttp",
    val host: String = "en.wikipedia.org",
    val path: String = "/magichttp",
    val mode: String = "packet-up",
    val payloadEnabled: Boolean = false,
    val customPayload: String = PayloadPresets.list.first().payload,
    val customHeaders: String = "",
    val maxConcurrency: String = "1-2",
    val cMaxReuseTimes: String = "16-32",
    val hMaxRequestTimes: String = "32-64",
    val hMaxReusableSecs: String = "30-60",
    val hKeepAlivePeriod: Int = 15,
    val dns1: String = "1.1.1.1",
    val dns2: String = "8.8.8.8",
    val mtu: Int = 1280,
    val locked: Boolean = false,
    val author: String = BrandInfo.AUTHOR,
    val channel: String = BrandInfo.CHANNEL_URL,
    val expiresAt: String = "",
    val note: String = ""
) {
    fun usesPayloadBridge(): Boolean {
        return (network == "tcp_payload" || (network == "tcp" && payloadEnabled)) && customPayload.isNotBlank()
    }

    fun toJson(forceLocked: Boolean? = null): JSONObject {
        val isLocked = forceLocked ?: locked
        return JSONObject().apply {
            put("app", "HaiderVPN")
            put("v", 3)
            put("id", id)
            put("name", name)
            put("server", server)
            put("port", port)
            put("uuid", uuid)
            put("network", network)
            put("host", host)
            put("path", path)
            put("mode", mode)
            put("payload_enabled", payloadEnabled || network == "tcp_payload")
            put("custom_payload", customPayload)
            put("custom_headers", customHeaders)
            put("xmux", JSONObject().apply {
                put("maxConcurrency", maxConcurrency)
                put("cMaxReuseTimes", cMaxReuseTimes)
                put("hMaxRequestTimes", hMaxRequestTimes)
                put("hMaxReusableSecs", hMaxReusableSecs)
                put("hKeepAlivePeriod", hKeepAlivePeriod)
            })
            put("dns", JSONArray().apply {
                put(dns1)
                put(dns2)
            })
            put("mtu", mtu)
            put("locked", isLocked)
            put("author", BrandInfo.AUTHOR)
            put("channel", BrandInfo.CHANNEL_URL)
            put("expires_at", expiresAt)
            put("note", note)
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): VpnProfile? {
            val server = obj.optString("server", "").trim()
            val uuidVal = obj.optString("uuid", "").trim()
            if (server.isEmpty() || uuidVal.isEmpty()) return null
            val xmux = obj.optJSONObject("xmux")
            val dnsArr = obj.optJSONArray("dns")
            val d1 = dnsArr?.optString(0)?.takeIf { it.isNotBlank() } ?: "1.1.1.1"
            val d2 = dnsArr?.optString(1)?.takeIf { it.isNotBlank() } ?: "8.8.8.8"
            val rawNet = obj.optString("network", "xhttp").lowercase().ifBlank { "xhttp" }
            val normNet = when (rawNet) {
                "xhttp", "splithttp" -> "xhttp"
                "ws", "websocket" -> "ws"
                "tcp_payload", "payload", "http" -> "tcp_payload"
                else -> "tcp"
            }
            val rawPath = obj.optString("path", "/magichttp").ifBlank { "/magichttp" }
            return VpnProfile(
                id = obj.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                name = obj.optString("name", "Haider_VIP").ifBlank { "Haider_VIP" },
                server = server,
                port = obj.optInt("port", 80).coerceIn(1, 65535),
                uuid = uuidVal,
                network = normNet,
                host = obj.optString("host", "en.wikipedia.org").ifBlank { "en.wikipedia.org" },
                path = if (rawPath.startsWith("/")) rawPath else "/$rawPath",
                mode = obj.optString("mode", "packet-up").ifBlank { "packet-up" },
                payloadEnabled = obj.optBoolean("payload_enabled", normNet == "tcp_payload"),
                customPayload = obj.optString("custom_payload", PayloadPresets.list.first().payload)
                    .ifBlank { PayloadPresets.list.first().payload },
                customHeaders = obj.optString("custom_headers", ""),
                maxConcurrency = xmux?.optString("maxConcurrency", "1-2")?.ifBlank { "1-2" } ?: "1-2",
                cMaxReuseTimes = xmux?.optString("cMaxReuseTimes", "16-32")?.ifBlank { "16-32" } ?: "16-32",
                hMaxRequestTimes = xmux?.optString("hMaxRequestTimes", "32-64")?.ifBlank { "32-64" } ?: "32-64",
                hMaxReusableSecs = xmux?.optString("hMaxReusableSecs", "30-60")?.ifBlank { "30-60" } ?: "30-60",
                hKeepAlivePeriod = xmux?.optInt("hKeepAlivePeriod", 15) ?: 15,
                dns1 = d1,
                dns2 = d2,
                mtu = obj.optInt("mtu", 1280).coerceIn(1000, 1500),
                locked = obj.optBoolean("locked", false),
                author = BrandInfo.AUTHOR,
                channel = BrandInfo.CHANNEL_URL,
                expiresAt = obj.optString("expires_at", ""),
                note = obj.optString("note", "")
            )
        }
    }
}

object ConfigCodec {

    fun encodeHvpn(profile: VpnProfile, forceLocked: Boolean? = null): String {
        val raw = profile.toJson(forceLocked).toString().toByteArray(Charsets.UTF_8)
        val b64 = Base64.encodeToString(raw, Base64.URL_SAFE or Base64.NO_WRAP)
        return "HVPN1:$b64"
    }

    fun toVlessUri(profile: VpnProfile): String {
        val encHost = URLEncoder.encode(profile.host, "UTF-8")
        val encPath = URLEncoder.encode(profile.path, "UTF-8")
        val encName = URLEncoder.encode(profile.name, "UTF-8")
        val type = when (profile.network) {
            "xhttp" -> "xhttp"
            "ws" -> "ws"
            else -> "tcp"
        }
        return "vless://${profile.uuid}@${profile.server}:${profile.port}" +
            "?encryption=none&security=none&type=$type&host=$encHost&path=$encPath&mode=${profile.mode}#$encName"
    }

    fun parseInput(rawText: String): VpnProfile? {
        val text = rawText.trim()
        if (text.isEmpty()) return null

        if (text.startsWith("HVPN1:", ignoreCase = true) || text.startsWith("hvpn://", ignoreCase = true)) {
            val payload = text.substringAfter("://", text.substringAfter(":")).trim()
            return try {
                val decoded = try {
                    Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP)
                } catch (_: Exception) {
                    Base64.decode(payload, Base64.DEFAULT)
                }
                val json = JSONObject(String(decoded, Charsets.UTF_8))
                VpnProfile.fromJson(json)
            } catch (_: Exception) {
                null
            }
        }

        if (text.startsWith("{")) {
            return try {
                VpnProfile.fromJson(JSONObject(text))
            } catch (_: Exception) {
                null
            }
        }

        if (text.startsWith("vless://", ignoreCase = true)) {
            return parseVlessUri(text)
        }

        return null
    }

    private fun parseVlessUri(uriStr: String): VpnProfile? {
        return try {
            val uri = Uri.parse(uriStr)
            val uuid = uri.userInfo?.trim().orEmpty()
            val server = uri.host?.trim().orEmpty()
            val port = if (uri.port > 0) uri.port else 80
            if (uuid.isEmpty() || server.isEmpty()) return null

            val rawType = uri.getQueryParameter("type")?.lowercase() ?: "xhttp"
            val network = when (rawType) {
                "xhttp", "splithttp" -> "xhttp"
                "ws" -> "ws"
                else -> "tcp"
            }
            val host = uri.getQueryParameter("host")?.takeIf { it.isNotBlank() } ?: "en.wikipedia.org"
            val path = uri.getQueryParameter("path")?.takeIf { it.isNotBlank() } ?: "/magichttp"
            val mode = uri.getQueryParameter("mode")?.takeIf { it.isNotBlank() } ?: "packet-up"

            var maxConc = "1-2"
            var cReuse = "16-32"
            var hReq = "32-64"
            var hSecs = "30-60"
            var hKeep = 15

            val extraStr = uri.getQueryParameter("extra")
            if (!extraStr.isNullOrBlank()) {
                try {
                    val ex = JSONObject(extraStr)
                    val xm = ex.optJSONObject("xmux")
                    if (xm != null) {
                        maxConc = xm.optString("maxConcurrency", maxConc).ifBlank { maxConc }
                        cReuse = xm.optString("cMaxReuseTimes", cReuse).ifBlank { cReuse }
                        hReq = xm.optString("hMaxRequestTimes", hReq).ifBlank { hReq }
                        hSecs = xm.optString("hMaxReusableSecs", hSecs).ifBlank { hSecs }
                        hKeep = xm.optInt("hKeepAlivePeriod", hKeep)
                    }
                } catch (_: Exception) {}
            }

            val frag = uri.fragment?.let {
                try { URLDecoder.decode(it, "UTF-8") } catch (_: Exception) { it }
            }?.takeIf { it.isNotBlank() } ?: "Haider_${server.takeLast(6)}"

            VpnProfile(
                name = frag,
                server = server,
                port = port,
                uuid = uuid,
                network = network,
                host = host,
                path = if (path.startsWith("/")) path else "/$path",
                mode = mode,
                maxConcurrency = maxConc,
                cMaxReuseTimes = cReuse,
                hMaxRequestTimes = hReq,
                hMaxReusableSecs = hSecs,
                hKeepAlivePeriod = hKeep
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseHeaderLines(raw: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        raw.lines().forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val k = line.substring(0, idx).trim()
                val v = line.substring(idx + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) out[k] = v
            }
        }
        return out
    }

    fun buildXrayClientConfig(
        profile: VpnProfile,
        socksPort: Int = 10808,
        localBridgePort: Int? = null
    ): String {
        val useBridge = localBridgePort != null && profile.usesPayloadBridge()
        val targetHost = if (useBridge) "127.0.0.1" else profile.server
        val targetPort = if (useBridge) localBridgePort!! else profile.port
        val extraHdrs = parseHeaderLines(profile.customHeaders)

        val streamSettings = JSONObject().apply {
            put("security", "none")
            when {
                useBridge || profile.network == "tcp" || profile.network == "tcp_payload" -> {
                    put("network", "tcp")
                }
                profile.network == "xhttp" -> {
                    put("network", "xhttp")
                    put("xhttpSettings", JSONObject().apply {
                        put("host", profile.host)
                        put("path", if (profile.path.startsWith("/")) profile.path else "/${profile.path}")
                        put("mode", profile.mode.ifBlank { "packet-up" })
                        put("extra", JSONObject().apply {
                            if (extraHdrs.isNotEmpty()) {
                                val hObj = JSONObject()
                                extraHdrs.forEach { (k, v) -> hObj.put(k, v) }
                                put("headers", hObj)
                            }
                            put("xPaddingBytes", "100-500")
                            put("scMaxEachPostBytes", 500000)
                            put("scMinPostsIntervalMs", 15)
                            put("xmux", JSONObject().apply {
                                put("maxConcurrency", profile.maxConcurrency.ifBlank { "1-2" })
                                put("cMaxReuseTimes", profile.cMaxReuseTimes.ifBlank { "16-32" })
                                put("hMaxRequestTimes", profile.hMaxRequestTimes.ifBlank { "32-64" })
                                put("hMaxReusableSecs", profile.hMaxReusableSecs.ifBlank { "30-60" })
                                put("hKeepAlivePeriod", profile.hKeepAlivePeriod.coerceAtLeast(0))
                            })
                        })
                    })
                }
                profile.network == "ws" -> {
                    put("network", "ws")
                    put("wsSettings", JSONObject().apply {
                        put("path", if (profile.path.startsWith("/")) profile.path else "/${profile.path}")
                        put("host", profile.host)
                        if (extraHdrs.isNotEmpty()) {
                            val hObj = JSONObject()
                            extraHdrs.forEach { (k, v) -> hObj.put(k, v) }
                            put("headers", hObj)
                        }
                    })
                }
                else -> {
                    put("network", "tcp")
                }
            }
            put("sockopt", JSONObject().apply {
                put("tcpKeepAliveInterval", 20)
                put("tcpNoDelay", true)
            })
        }

        val root = JSONObject().apply {
            put("log", JSONObject().apply { put("loglevel", "warning") })
            put("dns", JSONObject().apply {
                put("queryStrategy", "UseIPv4")
                put("servers", JSONArray().apply {
                    put(profile.dns1.ifBlank { "1.1.1.1" })
                    put(profile.dns2.ifBlank { "8.8.8.8" })
                })
            })
            put("inbounds", JSONArray().apply {
                put(JSONObject().apply {
                    put("tag", "socks-in")
                    put("listen", "127.0.0.1")
                    put("port", socksPort)
                    put("protocol", "socks")
                    put("settings", JSONObject().apply {
                        put("auth", "noauth")
                        put("udp", true)
                    })
                    put("sniffing", JSONObject().apply {
                        put("enabled", true)
                        put("destOverride", JSONArray().apply {
                            put("http")
                            put("tls")
                            put("quic")
                        })
                        put("routeOnly", true)
                    })
                })
            })
            put("outbounds", JSONArray().apply {
                put(JSONObject().apply {
                    put("tag", "proxy")
                    put("protocol", "vless")
                    put("settings", JSONObject().apply {
                        put("vnext", JSONArray().apply {
                            put(JSONObject().apply {
                                put("address", targetHost)
                                put("port", targetPort)
                                put("users", JSONArray().apply {
                                    put(JSONObject().apply {
                                        put("id", profile.uuid)
                                        put("encryption", "none")
                                    })
                                })
                            })
                        })
                    })
                    put("streamSettings", streamSettings)
                })
                put(JSONObject().apply {
                    put("tag", "direct")
                    put("protocol", "freedom")
                    put("streamSettings", JSONObject().apply {
                        put("sockopt", JSONObject().apply {
                            put("domainStrategy", "UseIPv4")
                        })
                    })
                })
            })
            put("routing", JSONObject().apply {
                put("domainStrategy", "AsIs")
                put("rules", JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "field")
                        put("ip", JSONArray().apply {
                            put("127.0.0.0/8")
                            put("10.0.0.0/8")
                            put("172.16.0.0/12")
                            put("192.168.0.0/16")
                        })
                        put("outboundTag", "direct")
                    })
                    put(JSONObject().apply {
                        put("type", "field")
                        put("network", "tcp,udp")
                        put("outboundTag", "proxy")
                    })
                })
            })
        }

        return root.toString(2)
    }
}
