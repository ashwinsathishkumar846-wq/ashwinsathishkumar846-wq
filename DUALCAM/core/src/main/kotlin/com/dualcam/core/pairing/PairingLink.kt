package com.dualcam.core.pairing

import com.dualcam.core.protocol.PROTOCOL_VERSION
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** Contents of the pairing QR code. */
data class PairingLink(
    val sessionId: String,
    /** Addresses of the primary phone, best first. */
    val hosts: List<String>,
    val port: Int,
    val token: String,
    val deviceName: String = "",
    /** Hotspot created by the primary, if any, so the secondary can join it. */
    val wifiSsid: String? = null,
    val wifiPassword: String? = null,
    val protocolVersion: Int = PROTOCOL_VERSION,
) {
    override fun toString() = "PairingLink(port=$port, hosts=${hosts.size}, hotspot=${wifiSsid != null})" // no secrets

    fun encode(): String {
        val q = buildList {
            add("v" to protocolVersion.toString())
            add("s" to sessionId)
            add("h" to hosts.joinToString(","))
            add("p" to port.toString())
            add("t" to token)
            if (deviceName.isNotEmpty()) add("n" to deviceName)
            wifiSsid?.let { add("w" to it) }
            wifiPassword?.let { add("k" to it) }
        }
        return "$SCHEME://pair?" + q.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
    }

    sealed interface ParseResult {
        data class Ok(val link: PairingLink) : ParseResult
        data class Invalid(val message: String) : ParseResult
    }

    companion object {
        const val SCHEME = "dualcam"

        fun parse(text: String): ParseResult {
            val uri = runCatching { URI(text.trim()) }.getOrNull()
            if (uri == null || uri.scheme != SCHEME || uri.host != "pair") return ParseResult.Invalid("This is not a DUALCAM pairing code.")
            val q = uri.rawQuery.orEmpty().split('&').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else part.substring(0, i) to runCatching { URLDecoder.decode(part.substring(i + 1), "UTF-8") }.getOrDefault("")
            }.toMap()
            val version = q["v"]?.toIntOrNull() ?: return ParseResult.Invalid("The pairing code is incomplete.")
            if (version != PROTOCOL_VERSION) return ParseResult.Invalid("The phones run different DUALCAM versions. Install the same version on both.")
            val hosts = q["h"].orEmpty().split(',').filter(::isLocalIpv4)
            val port = q["p"]?.toIntOrNull()?.takeIf { it in 1024..65535 }
            val sid = q["s"].orEmpty()
            val token = q["t"].orEmpty()
            if (hosts.isEmpty() || port == null || sid.length !in 8..64 || token.length !in 16..64) {
                return ParseResult.Invalid("The pairing code is incomplete.")
            }
            return ParseResult.Ok(PairingLink(sid, hosts, port, token, q["n"].orEmpty().take(60), q["w"], q["k"], version))
        }

        /** Private, link-local or shared address. A pairing code can never point to the internet. */
        fun isLocalIpv4(host: String): Boolean {
            val o = host.split('.').map { it.toIntOrNull() ?: return false }
            if (o.size != 4 || o.any { it !in 0..255 }) return false
            return o[0] == 10 || o[0] == 172 && o[1] in 16..31 || o[0] == 192 && o[1] == 168 ||
                o[0] == 169 && o[1] == 254 || o[0] == 100 && o[1] in 64..127 || o[0] == 127
        }
    }
}
