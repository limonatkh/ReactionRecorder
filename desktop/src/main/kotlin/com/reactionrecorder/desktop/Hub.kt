package com.reactionrecorder.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * الكمبيوتر كمدير (hub): نفس دور SatHub بالجوال وبنفس البروتوكول.
 * المرحلة 1: ربط، قياس الساعة (ping/pong)، الحالة، صور المعاينة كل كم ثانية، تغيير الدور.
 * بلا أي حد لعدد الأجهزة.
 */
object Hub {
    class Link(val id: String) {
        @Volatile var name = "جهاز"
        @Volatile var role = "mic"
        @Volatile var sock: SatSocket? = null
        @Volatile var connected = false
        @Volatile var recording = false
        @Volatile var level = 0
        @Volatile var battery = -1
        @Volatile var freeMb = -1L
        @Volatile var quality = 720
        @Volatile var rttMs = -1L
        @Volatile var ver = 0
        @Volatile var lastSeen = 0L
        @Volatile var frame: ImageBitmap? = null
        @Volatile var frameAt = 0L
        @Volatile var frames = 0
        @Volatile var cfgs: JSONObject? = null
        @Volatile var caps: JSONObject? = null
        @Volatile var addr = ""
        val pending = ConcurrentHashMap<Int, Long>()
        /** عدد الرسائل من كل نوع (للتشخيص بالسجل) */
        val counts = ConcurrentHashMap<String, Int>()
        /** فرق ساعة الجهاز عن ساعة الكمبيوتر (ns) من آخر قياس */
        @Volatile var thetaNs = 0L
    }

    @Volatile var running = false; private set
    @Volatile var port = SatNet.PORT; private set
    @Volatile var lastError = ""; private set
    @Volatile var pin = "0000"; private set
    @Volatile var hubId = ""; private set
    val hubName: String = try { java.net.InetAddress.getLocalHost().hostName } catch (_: Throwable) { "PC" }.let { "كمبيوتر $it" }

    /** فترة صور المعاينة بالملّي ثانية (2–5 ثواني) */
    @Volatile var previewIvMs = 3000; private set
    const val PREVIEW_PX = 320

    val links = ConcurrentHashMap<String, Link>()
    /** بيزيد مع كل تغيير — الواجهة بتعيد الرسم */
    val version = AtomicLong()
    private fun changed() { version.incrementAndGet() }

    private var server: ServerSocket? = null
    private val exec = Executors.newCachedThreadPool { r -> Thread(r).also { it.isDaemon = true } }
    private val sched = Executors.newSingleThreadScheduledExecutor { r -> Thread(r).also { it.isDaemon = true } }
    private val seq = AtomicInteger(1)
    private var beaconSock: DatagramSocket? = null

    fun log(s: String) { println("[hub] $s") }

    @Synchronized
    fun start() {
        if (running) return
        var p = Settings.str("pin")?.let { SatNet.normDigits(it) }
        if (p == null || !p.matches(Regex("[0-9]{4}"))) { p = randomPin(); Settings.put("pin", p) }
        pin = p
        var hid = Settings.str("hubId")
        if (hid.isNullOrBlank()) { hid = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10); Settings.put("hubId", hid) }
        hubId = hid
        previewIvMs = Settings.int("previewIv", 3000).coerceIn(2000, 5000)

        var bound: ServerSocket? = null
        var err = ""
        for (pt in SatNet.PORT..SatNet.PORT + 9) {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = false // على ويندوز reuse بيخلي برنامجين يمسكوا نفس المنفذ
                ss.bind(InetSocketAddress(pt))
                bound = ss; port = pt; break
            } catch (t: Throwable) { err = "${t.javaClass.simpleName}: ${t.message}" }
        }
        if (bound == null) { lastError = "ما قدرت أفتح منفذ ($err)"; changed(); return }
        server = bound
        lastError = ""
        running = true
        log("listening on $port, pin $pin, hubId $hubId")
        exec.execute { acceptLoop() }
        sched.scheduleWithFixedDelay({ try { pingAll(); watchdog() } catch (_: Throwable) {} }, 1, 2, TimeUnit.SECONDS)
        sched.scheduleWithFixedDelay({ try { sendBeacon() } catch (_: Throwable) {} }, 0, 2, TimeUnit.SECONDS)
        changed()
    }

    @Synchronized
    fun stop() {
        running = false
        try { server?.close() } catch (_: Throwable) {}
        try { beaconSock?.close() } catch (_: Throwable) {}
        for (l in links.values) { l.connected = false; l.sock?.close() }
        changed()
    }

    private fun randomPin() = String.format(java.util.Locale.US, "%04d", java.security.SecureRandom().nextInt(10000))

    /** رمز جديد: الجوالات المربوطة بتضل (ما بنقطعها)، بس الجديدة لازم الرمز الجديد */
    fun newPin() { pin = randomPin(); Settings.put("pin", pin); changed() }

    fun setPreviewInterval(ms: Int) {
        previewIvMs = ms.coerceIn(2000, 5000)
        Settings.put("previewIv", previewIvMs)
        for (l in links.values) if (l.connected) sendPv(l)
        changed()
    }

    fun ips(): List<String> = SatNet.localIps().map { it.ip }.distinct().take(5)
    fun qrText(): String = SatNet.qrPayload(ips(), pin, port, hubId, hubName)

    private fun sendBeacon() {
        if (!running) return
        val sk = beaconSock ?: DatagramSocket().also { it.broadcast = true; beaconSock = it }
        val data = SatNet.beacon(hubId, port, hubName).toByteArray(Charsets.UTF_8)
        for (a in SatNet.broadcastAddrs()) {
            try { sk.send(DatagramPacket(data, data.size, a, SatNet.BEACON_PORT)) } catch (_: Throwable) {}
        }
    }

    private fun acceptLoop() {
        val srv = server ?: return
        while (running) {
            val s: Socket = try { srv.accept() } catch (_: Throwable) { break }
            exec.execute { handle(s) }
        }
    }

    private fun handle(socket: Socket) {
        val ss = SatSocket(socket)
        try { socket.soTimeout = 10_000 } catch (_: Throwable) {}
        val first = ss.read()
        if (first == null) { ss.close(); return }
        when (first.optString("t")) {
            "hello" -> control(ss, first, socket.inetAddress?.hostAddress ?: "")
            // رفع الملفات: المرحلة 2. هلأ ما بنطلب ملفات أصلًا، فبنسكّر بهدوء
            "upload" -> ss.close()
            else -> ss.close()
        }
    }

    private fun control(ss: SatSocket, hello: JSONObject, addr: String) {
        if (SatNet.normDigits(hello.optString("pin")) != pin) {
            log("deny ${hello.optString("name")} from $addr (wrong PIN)")
            ss.send(SatNet.msg("deny").put("why", "wrong PIN"))
            ss.close(); return
        }
        val id = hello.optString("id")
        if (id.isBlank()) { ss.close(); return }
        val link = links.getOrPut(id) { Link(id) }
        try { link.sock?.close() } catch (_: Throwable) {}
        link.name = hello.optString("name", "جهاز")
        link.role = hello.optString("role", "mic")
        link.ver = hello.optInt("ver", 0)
        link.addr = addr
        link.sock = ss
        link.connected = true
        link.lastSeen = System.currentTimeMillis()
        log("welcome ${link.name} ($id) role=${link.role} from $addr")
        ss.send(SatNet.msg("welcome").put("name", hubName).put("active", ""))
        sendPv(link)
        changed()
        exec.execute {
            // قياس ساعة مكثّف بعد الربط (زي الجوال)
            for (i in 0 until 14) {
                if (link.sock !== ss) return@execute
                pingOne(link)
                try { Thread.sleep(80) } catch (_: Throwable) { return@execute }
            }
        }
        while (running && link.sock === ss) {
            val m = ss.read() ?: break
            link.lastSeen = System.currentTimeMillis()
            handleMsg(link, m)
        }
        if (link.sock === ss) {
            link.connected = false
            link.recording = false
            link.level = 0
            log("disconnected ${link.name}")
            changed()
        }
        ss.close()
    }

    private fun handleMsg(link: Link, m: JSONObject) {
        val t = m.optString("t")
        link.counts.merge(t, 1, Int::plus)
        if (t != "lvl" && t != "pong" && t != "pvf") log("${link.name} -> $t ${m.toString().take(200)}")
        when (t) {
            "pong" -> {
                val t1 = link.pending.remove(m.optInt("id")) ?: return
                val t4 = System.nanoTime()
                val t2 = m.optLong("t2"); val t3 = m.optLong("t3")
                val rtt = (t4 - t1) - (t3 - t2)
                if (rtt < 0) return
                link.rttMs = rtt / 1_000_000L
                link.thetaNs = ((t2 - t1) + (t3 - t4)) / 2
            }
            "lvl" -> {
                link.level = m.optInt("l")
                val rec = m.optBoolean("rec")
                val bat = m.optInt("bat", -1)
                val free = m.optLong("free", -1L)
                if (rec != link.recording || bat != link.battery || free / 100 != link.freeMb / 100) {
                    link.recording = rec; link.battery = bat; link.freeMb = free; changed()
                }
            }
            "pvf" -> {
                try {
                    val b = Base64.getMimeDecoder().decode(m.optString("j"))
                    val img = org.jetbrains.skia.Image.makeFromEncoded(b).toComposeImageBitmap()
                    link.frame = img
                    link.frameAt = System.currentTimeMillis()
                    link.frames++
                    changed()
                } catch (t: Throwable) { log("bad frame from ${link.name}: ${t.message}") }
            }
            "cfgs" -> {
                link.cfgs = m
                m.optString("role").takeIf { it == "both" || it == "mic" }?.let {
                    if (it != link.role) {
                        link.role = it
                        if (it == "mic") link.frame = null
                        // الجوال لما يصير كمرة من مايك ما بيشغّل الكاميرا للمعاينة لحاله
                        // (applyRemoteCfg بيعيد الربط بس إذا كانت شغّالة) — طلب pv من جديد بيشغّلها
                        else exec.execute { try { Thread.sleep(400) } catch (_: Throwable) {}; sendPv(link) }
                    }
                }
                link.quality = m.optInt("q", link.quality)
                changed()
            }
            "caps" -> { link.caps = m; changed() }
            // "have": جلسات قديمة على الجوال (من جوال مدير ثاني). ما بنطلبها: مش إلنا.
            else -> {}
        }
    }

    private fun sendPv(l: Link) {
        // صورة صغيرة كل 2–5 ثواني، مش بث. بدون صوت وبدون مستوى (ما بنشغّل مايك المراقبة)
        log("pv -> ${l.name} iv=$previewIvMs")
        l.sock?.send(SatNet.msg("pv").put("video", true).put("audio", false).put("level", false).put("iv", previewIvMs).put("px", PREVIEW_PX))
    }

    /** يغيّر دور الجهاز: "mic" مايك بس، "both" كمرة ومايك */
    fun setRole(id: String, role: String) {
        val l = links[id] ?: return
        if (l.recording) return
        l.sock?.send(SatNet.msg("cfg").put("role", role))
    }

    fun forget(id: String) {
        val l = links[id] ?: return
        if (l.connected) return
        links.remove(id); changed()
    }

    private fun pingOne(l: Link) {
        val s = l.sock ?: return
        val id = seq.getAndIncrement()
        if (l.pending.size > 20) l.pending.keys.firstOrNull()?.let { l.pending.remove(it) }
        s.sendStamped { t1 -> l.pending[id] = t1; SatNet.msg("ping").put("id", id) }
    }

    private fun pingAll() { for (l in links.values) if (l.connected) pingOne(l) }

    /** إذا جهاز ما حكى 12 ثانية بنعتبره مقطوع (المهلة على القراءة 10 ثواني أصلًا) */
    private var lastStats = 0L

    private fun watchdog() {
        val now = System.currentTimeMillis()
        if (now - lastStats > 10_000) {
            lastStats = now
            for (l in links.values) if (l.connected) log("stats ${l.name}: ${l.counts}")
        }
        for (l in links.values) if (l.connected && now - l.lastSeen > 12_000) { l.sock?.close() }
    }
}
