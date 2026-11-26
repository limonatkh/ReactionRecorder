package com.reactionrecorder.desktop

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket

/*
 * نسخة من SatNet.kt / SatSocket تبع تطبيق الجوال، بدون أندرويد.
 * لازم تضل مطابقة لـ docs/PROTOCOL.md (لاحقًا بتنتقل لمكتبة shared/).
 */

/** قناة JSON سطر-بسطر فوق TCP. الإرسال من أي خيط آمن؛ القراءة من خيط واحد */
class SatSocket(val socket: Socket) {
    private val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
    private val out = socket.getOutputStream()
    private val lock = Any()

    @Volatile private var closed = false

    init {
        try { socket.tcpNoDelay = true } catch (_: Throwable) {}
        try { socket.keepAlive = true } catch (_: Throwable) {}
    }

    fun send(o: JSONObject): Boolean = write((o.toString() + "\n").toByteArray(Charsets.UTF_8))

    /** يرسل رسالة يُحسب وقتها لحظة الكتابة الفعلية (لقياس الساعة) */
    fun sendStamped(build: (Long) -> JSONObject): Boolean {
        if (closed) return false
        return synchronized(lock) {
            try {
                out.write((build(System.nanoTime()).toString() + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    private fun write(bytes: ByteArray): Boolean {
        if (closed) return false
        return synchronized(lock) {
            try {
                out.write(bytes)
                out.flush()
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    /** null عند إغلاق الاتصال أو انتهاء المهلة أو رسالة غير صالحة */
    fun read(): JSONObject? = try {
        val line = reader.readLine()
        if (line == null) null else JSONObject(line)
    } catch (_: Throwable) {
        null
    }

    fun close() {
        closed = true
        try { socket.close() } catch (_: Throwable) {}
    }
}

object SatNet {
    const val PORT = 47600
    const val VERSION = 1
    const val BEACON_PORT = 47611

    fun normDigits(s: String): String = buildString {
        for (c in s) append(
            when (c) {
                in '٠'..'٩' -> '0' + (c - '٠')
                in '۰'..'۹' -> '0' + (c - '۰')
                else -> c
            },
        )
    }

    fun msg(type: String): JSONObject = JSONObject().put("t", type)

    /** باركود الاقتران v2 — نفس صيغة الجوال بالزبط */
    fun qrPayload(ips: List<String>, pin: String, port: Int, hubId: String, hubName: String): String =
        "RRSAT2|" + ips.joinToString(",") { "$it:$port" } + "|" + port + "|" + pin + "|" + hubId + "|" + hubName.replace("|", " ")

    fun beacon(hubId: String, port: Int, name: String): String = "RRHUB2|$hubId|$port|" + name.replace("|", " ")

    class LocalIp(val ip: String, val label: String, val virtual: Boolean)

    private val virtualWords = listOf("virtual", "hyper-v", "vmware", "virtualbox", "vethernet", "wsl", "docker", "loopback", "tap-", "vpn", "bluetooth")

    /** عناوين IPv4 المحلية؛ الواي فاي والإيثرنت الحقيقية أولًا، الافتراضية (Hyper-V، WSL…) آخر إشي */
    fun localIps(): List<LocalIp> {
        val res = ArrayList<LocalIp>()
        try {
            val en = NetworkInterface.getNetworkInterfaces()
            while (en != null && en.hasMoreElements()) {
                val ni = en.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                val label = (ni.displayName ?: ni.name ?: "").trim()
                val virt = ni.isVirtual || virtualWords.any { label.lowercase().contains(it) }
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    // مش بس 192.168/10/172.16: شبكات كافيهات وشركات كثير بتستعمل عناوين ثانية (مثلًا 172.10.x)
                    if (a !is Inet4Address || a.isLoopbackAddress || a.isLinkLocalAddress || a.isMulticastAddress || a.isAnyLocalAddress) continue
                    // هوتسبوت ويندوز (Wi-Fi Direct Virtual Adapter) دايمًا 192.168.137.1: هاد حقيقي إلنا مش افتراضي
                    if (a.hostAddress.startsWith("192.168.137.")) res.add(LocalIp(a.hostAddress, "هوتسبوت الكمبيوتر", false))
                    else res.add(LocalIp(a.hostAddress, label, virt))
                }
            }
        } catch (_: Throwable) {}
        fun rank(l: LocalIp): Int {
            val n = l.label.lowercase()
            return when {
                l.virtual -> 3
                l.label == "هوتسبوت الكمبيوتر" -> 0
                n.contains("wi-fi") || n.contains("wifi") || n.contains("wireless") || n.contains("wlan") || n.contains("802.11") -> 0
                n.contains("ethernet") -> 1
                else -> 2
            }
        }
        return res.sortedBy { rank(it) }
    }

    fun broadcastAddrs(): List<InetAddress> {
        val res = ArrayList<InetAddress>()
        try {
            val en = NetworkInterface.getNetworkInterfaces()
            while (en != null && en.hasMoreElements()) {
                val ni = en.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) {
                    val b = ia.broadcast ?: continue
                    if (ia.address is Inet4Address) res.add(b)
                }
            }
        } catch (_: Throwable) {}
        try { res.add(InetAddress.getByName("255.255.255.255")) } catch (_: Throwable) {}
        return res
    }
}
