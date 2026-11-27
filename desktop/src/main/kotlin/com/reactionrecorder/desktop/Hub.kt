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
        @Volatile var muted = Settings.str("mute_$id") == "true"
        // للتنبيهات (بروتوكول 2: temp/rssi/camOk؛ الجوالات القديمة ما بتبعتهم)
        @Volatile var temp = -1
        @Volatile var rssi = 0
        @Volatile var camOk: Boolean? = null
        /** شاشة الجوال شغّالة؟ (null = جوال قديم ما بيبعتها) */
        @Volatile var screenOn: Boolean? = null
        @Volatile var loudAt = System.currentTimeMillis()
        @Volatile var clipAt = 0L
        val pending = ConcurrentHashMap<Int, Long>()
        /** عدد الرسائل من كل نوع (للتشخيص بالسجل) */
        val counts = ConcurrentHashMap<String, Int>()
        /** فرق ساعة الجهاز عن ساعة الكمبيوتر (ns) من آخر قياس */
        @Volatile var thetaNs = 0L
        /** آخر عيّنات الساعة (بتنحط ببداية الجلسة) والعيّنات اللي لسا ما انحفظت */
        val recent = ArrayList<DevSample>()
        val unsaved = ArrayList<DevSample>()
        @Volatile var burst = 0
        /** شو عم يبعت هلأ (اسم الملف والنسبة) */
        @Volatile var transfer = ""
        @Volatile var transferPct = -1
    }

    // ───────── الجلسة ─────────
    @Volatile var activeSession: String? = null; private set
    @Volatile var recStartMs = 0L; private set
    @Volatile var pauseAtMs = 0L; private set
    @Volatile var pausedMs = 0L; private set
    /** آخر جلسة (للعرض بعد الإيقاف: تقدّم جمع الملفات) */
    @Volatile var lastSession: String? = null; private set

    @Volatile var running = false; private set
    @Volatile var port = SatNet.PORT; private set
    @Volatile var lastError = ""; private set
    @Volatile var pin = "0000"; private set
    @Volatile var hubId = ""; private set
    val hubName: String = try { java.net.InetAddress.getLocalHost().hostName } catch (_: Throwable) { "PC" }.let { "كمبيوتر $it" }

    /** فترة صور المعاينة بالملّي ثانية (2–5 ثواني) */
    @Volatile var previewIvMs = 3000; private set
    const val PREVIEW_PX = 320
    /** مستوى أقل من هيك = سكوت؛ وأعلى من هيك = قريب من التشويش (0..32767) */
    const val SILENT_LEVEL = 400
    const val CLIP_LEVEL = 32000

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
            "upload" -> upload(ss, first)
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
        ss.send(SatNet.msg("welcome").put("name", hubName).put("active", activeSession ?: ""))
        sendPv(link)
        changed()
        exec.execute { onReconnect(link, ss) }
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
                recordSample(link, DevSample((t1 + t4) / 2, link.thetaNs, rtt))
            }
            "sent" -> {
                val sid = m.optString("session")
                SessionStore.update(sid) { s -> s.devices[link.id]?.uploaded = true }
                link.transfer = ""; link.transferPct = -1
                log("files complete from ${link.name} for $sid")
                changed()
            }
            "nosession" -> {
                val sid = m.optString("session")
                SessionStore.update(sid) { s -> s.devices[link.id]?.let { it.started = false; it.uploaded = true } }
                changed()
            }
            "have" -> onHave(link, m)
            "lvl" -> {
                link.level = m.optInt("l")
                val now = System.currentTimeMillis()
                if (link.level > SILENT_LEVEL) link.loudAt = now
                if (link.level >= CLIP_LEVEL) link.clipAt = now
                link.temp = m.optInt("temp", -1)
                link.rssi = if (m.has("rssi")) m.optInt("rssi") else 0
                link.camOk = if (m.has("camOk")) m.optBoolean("camOk") else null
                link.screenOn = if (m.has("scr")) m.optBoolean("scr") else null
                val rec = m.optBoolean("rec")
                val bat = m.optInt("bat", -1)
                val free = m.optLong("free", -1L)
                if (rec != link.recording || bat != link.battery || free / 100 != link.freeMb / 100) {
                    val recChanged = rec != link.recording
                    link.recording = rec; link.battery = bat; link.freeMb = free; changed()
                    // المكبّر: سرعة المعاينة بتتغيّر مع بدء/وقف التسجيل
                    if (recChanged && link.id == bigId) sendPv(link)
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
                m.optString("name").trim().takeIf { it.isNotEmpty() }?.let { link.name = it }
                changed()
            }
            "caps" -> { link.caps = m; changed() }
            else -> {}
        }
    }

    /** الجهاز المكبّر على الشاشة: معاينة شبه مباشرة إله بس (والباقي بيضلوا كل 2–5 ثواني) */
    @Volatile var bigId: String? = null; private set

    fun setBig(id: String?) {
        val old = bigId
        bigId = id
        old?.let { links[it] }?.let { if (it.connected) sendPv(it) }
        id?.let { links[it] }?.let { if (it.connected) sendPv(it) }
        changed()
    }

    private fun sendPv(l: Link) {
        // عادي: صورة صغيرة كل 2–5 ثواني، مش بث. المكبّر: كل 150ms بـ 480px (أقصى الجوال)، ووقت التسجيل أبطأ شوي (400ms)
        val big = l.id == bigId
        val iv = if (big) (if (l.recording) 400 else 150) else previewIvMs
        val px = if (big) 480 else PREVIEW_PX
        log("pv -> ${l.name} iv=$iv px=$px")
        l.sock?.send(SatNet.msg("pv").put("video", true).put("audio", false).put("level", false).put("iv", iv).put("px", px))
    }

    /** يغيّر دور الجهاز: "mic" مايك بس، "both" كمرة ومايك */
    /** أي إعداد للكمرة/المايك (بروتوكول 1 و 2) — الجهاز بيرد بـ cfgs فيه القيم الحقيقية */
    fun sendCfg(id: String, o: JSONObject) {
        val l = links[id] ?: return
        o.put("t", "cfg")
        l.sock?.send(o)
    }

    fun flip(id: String) { links[id]?.sock?.send(SatNet.msg("flip")) }

    /** «ما تستعمل صوته بالمونتاج»: بيضل يسجّل، بس بالجلسة بيتعلّم useAudio = false */
    fun setMuted(id: String, muted: Boolean) {
        val l = links[id] ?: return
        l.muted = muted
        Settings.put("mute_$id", muted)
        activeSession?.let { sid -> SessionStore.update(sid) { s -> s.devices[id]?.useAudio = !muted } }
        changed()
    }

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

    // ───────── الجلسة: ابدأ / مؤقت / أوقف للكل ─────────

    fun isPaused() = pauseAtMs > 0
    /** الوقت المسجّل فعليًا بالملّي (بدون الإيقاف المؤقت) */
    fun elapsedMs(): Long {
        if (activeSession == null) return 0
        val now = System.currentTimeMillis()
        return now - recStartMs - pausedMs - (if (pauseAtMs > 0) now - pauseAtMs else 0)
    }

    fun usableLinks(): List<Link> = links.values.filter { it.connected }

    /**
     * يبدأ جلسة لكل الأجهزة الموصولة ومايكات الكمبيوتر المفتوحة.
     * نفس الجوال: id = "p" + الوقت، kind = podcast، والبداية بعد ثانية ونص (الأجهزة بدها لحظة).
     * extra.people: كل كمرة = شخص، ومايكه = مايك الكمبيوتر المربوط فيه إذا في، وإلا مايك نفس الجوال.
     */
    @Synchronized
    fun startSession(): String? = startSession(check = false)

    /** آخر «فحص سريع» (5 ثواني لكل الأجهزة، بعدين بتسمع كل مايك) */
    @Volatile var lastCheck: String? = null; private set

    fun quickCheck(): String? {
        val sid = startSession(check = true) ?: return null
        lastCheck = sid
        exec.execute {
            try { Thread.sleep(5000) } catch (_: Throwable) {}
            if (activeSession == sid) stopSession()
        }
        return sid
    }

    /** علامات ⭐ / ✖ وقت التسجيل: marks.json = [{e: وقت المدير ns, k: "star"|"x"}] */
    @Volatile var marks = 0; private set

    fun mark(kind: String) {
        val sid = activeSession ?: return
        try {
            val f = java.io.File(SessionStore.dir(sid), "marks.json")
            val a = if (f.exists()) org.json.JSONArray(f.readText()) else org.json.JSONArray()
            a.put(JSONObject().put("e", System.nanoTime()).put("k", kind))
            f.writeText(a.toString())
            marks = a.length()
            log("mark $kind")
            changed()
        } catch (_: Throwable) {}
    }

    @Synchronized
    private fun startSession(check: Boolean): String? {
        if (activeSession != null) return activeSession
        val use = usableLinks()
        val mics = LocalMics.active()
        if (use.isEmpty() && mics.isEmpty()) return null
        val sid = (if (check) "c" else "p") + System.currentTimeMillis()
        val now = System.nanoTime()
        val people = org.json.JSONArray()
        val usedMics = HashSet<String>()
        for (l in use.filter { it.role == "both" }) {
            val lm = mics.firstOrNull { it.cam == l.id }
            if (lm != null) usedMics += lm.id
            people.put(JSONObject().put("n", l.name).put("c", l.id).put("m", lm?.id ?: l.id))
        }
        for (l in use.filter { it.role != "both" }) people.put(JSONObject().put("n", l.name).put("c", "").put("m", l.id))
        for (m in mics) if (m.id !in usedMics) people.put(JSONObject().put("n", m.name).put("c", "").put("m", m.id))
        val extra = JSONObject().put("people", people).put("wides", org.json.JSONArray()).put("hubClock", "pc").put("madeBy", "desktop")

        SessionStore.create(sid)
        SessionStore.update(sid) { s ->
            s.kind = if (check) "check" else "podcast"; s.extra = extra.toString()
            s.startElapsedNs = now + 1_500_000_000L
            for (l in use) {
                val dv = DevInfo(l.id, l.name, l.role); dv.started = true; dv.useAudio = !l.muted
                synchronized(l.recent) { dv.samples.addAll(l.recent) }
                s.devices[l.id] = dv
            }
            for (m in mics) {
                // مايك الكمبيوتر على نفس الساعة: الفرق صفر
                val dv = DevInfo(m.id, m.name, "mic"); dv.started = true
                dv.samples.add(DevSample(now, 0, 0))
                s.devices[m.id] = dv
            }
        }
        for (m in mics) LocalMics.startRec(m, sid)
        activeSession = sid; lastSession = sid
        recStartMs = System.currentTimeMillis(); pauseAtMs = 0; pausedMs = 0; marks = 0
        for (l in use) { l.loudAt = System.currentTimeMillis(); l.clipAt = 0 }
        for (l in use) l.sock?.send(SatNet.msg("start").put("session", sid))
        log("session $sid started: ${use.size} devices, ${mics.size} pc mics")
        changed()
        return sid
    }

    /** إيقاف مؤقت: الأجهزة بتضل تسجّل، وبنعلّم الفترة بـ pauses.json (نفس الجوال) فبتنقص بالمونتاج لحالها */
    @Synchronized
    fun pause() {
        val sid = activeSession ?: return
        if (pauseAtMs > 0) return
        pauseAtMs = System.currentTimeMillis()
        editPauses(sid) { it.put(JSONObject().put("a", System.nanoTime())) }
        changed()
    }

    @Synchronized
    fun resume() {
        val sid = activeSession ?: return
        if (pauseAtMs <= 0) return
        pausedMs += System.currentTimeMillis() - pauseAtMs
        pauseAtMs = 0
        val now = System.nanoTime()
        editPauses(sid) { a -> if (a.length() > 0) a.getJSONObject(a.length() - 1).let { o -> if (!o.has("b")) o.put("b", now) } }
        changed()
    }

    private fun editPauses(sid: String, f: (org.json.JSONArray) -> Unit) {
        try {
            val file = java.io.File(SessionStore.dir(sid), "pauses.json")
            val a = if (file.exists()) org.json.JSONArray(file.readText()) else org.json.JSONArray()
            f(a)
            file.writeText(a.toString())
        } catch (_: Throwable) {}
    }

    @Synchronized
    fun stopSession() {
        val sid = activeSession ?: return
        if (pauseAtMs > 0) resume()
        flushSamples()
        val end = System.nanoTime()
        activeSession = null
        val toStop = ArrayList<Link>()
        SessionStore.update(sid) { s ->
            s.endElapsedNs = end; s.ended = true
            for (dv in s.devices.values) {
                val l = links[dv.id]
                if (l != null && l.connected) { toStop.add(l); dv.stopped = true }
            }
        }
        for (l in toStop) l.sock?.send(SatNet.msg("stop").put("session", sid))
        // مايكات الكمبيوتر: الملف جاهز فورًا
        for (m in LocalMics.mics.values) if (m.rec != null) {
            val ok = LocalMics.stopRec(m, sid)
            SessionStore.update(sid) { s -> s.devices[m.id]?.let { it.stopped = true; it.uploaded = true; if (!ok) it.started = false } }
        }
        log("session $sid stopped")
        changed()
        exec.execute {
            try { Thread.sleep(1500) } catch (_: Throwable) {}
            requestFiles(sid)
        }
    }

    /** يطلب من الأجهزة الموصولة ترفع ملفات هالجلسة */
    fun requestFiles(sid: String) {
        val s = SessionStore.load(sid) ?: return
        for (dv in s.devices.values) {
            if (!dv.started || dv.uploaded) continue
            val l = links[dv.id] ?: continue
            if (!l.connected) continue
            if (!dv.stopped) {
                l.sock?.send(SatNet.msg("stop").put("session", sid))
                SessionStore.update(sid) { x -> x.devices[dv.id]?.stopped = true }
            }
            l.sock?.send(SatNet.msg("send").put("session", sid))
        }
    }

    private fun recordSample(link: Link, smp: DevSample) {
        synchronized(link.recent) {
            link.recent.add(smp)
            if (link.recent.size > 12) link.recent.removeAt(0)
        }
        if (activeSession != null || link.burst > 0) {
            if (link.burst > 0) link.burst--
            synchronized(link.unsaved) { link.unsaved.add(smp) }
        }
    }

    /** بنحفظ العيّنات كل كم ثانية (مش مع كل رد) عشان ما نكتب الملف 4 مرات بالثانية */
    private fun flushSamples() {
        val act = activeSession
        for (l in links.values) {
            val batch = synchronized(l.unsaved) { ArrayList(l.unsaved).also { l.unsaved.clear() } }
            if (batch.isEmpty()) continue
            if (act != null) SessionStore.addSamples(act, l.id, batch)
            // بعد رجوع الاتصال: نفس العيّنات للجلسات اللي ملفاتها لسا ناقصة (زي الجوال)
            for (s in SessionStore.pendingFor(l.id)) if (s.id != act) SessionStore.addSamples(s.id, l.id, batch)
        }
    }

    /** بعد (إعادة) الاتصال: قياس ساعة مكثّف، بعدين نوقف أي إشي ضل يسجّل، ونطلب الملفات الناقصة */
    private fun onReconnect(link: Link, ss: SatSocket) {
        link.burst = 14
        for (i in 0 until 14) {
            if (link.sock !== ss) return
            pingOne(link)
            try { Thread.sleep(80) } catch (_: Throwable) { return }
        }
        val act = activeSession
        for (s in SessionStore.pendingFor(link.id)) {
            if (s.id == act || !s.ended) continue
            val dv = s.devices[link.id] ?: continue
            if (!dv.stopped) {
                ss.send(SatNet.msg("stop").put("session", s.id))
                SessionStore.update(s.id) { x -> x.devices[link.id]?.stopped = true }
            }
            ss.send(SatNet.msg("send").put("session", s.id))
        }
    }

    /** الجهاز بيخبرنا بتسجيلات عنده ما انبعتت: بنطلب بس اللي إلها جلسة عنا (جلسات جوال مدير ثاني مش إلنا) */
    private fun onHave(link: Link, m: JSONObject) {
        val arr = m.optJSONArray("s") ?: return
        val act = activeSession
        for (i in 0 until arr.length()) {
            val sid = SessionStore.safe(arr.optString(i))
            if (sid.isBlank() || sid == act) continue
            val s = SessionStore.load(sid) ?: continue
            var need = false
            SessionStore.update(sid) { x ->
                var dv = x.devices[link.id]
                if (dv == null) {
                    dv = DevInfo(link.id, link.name, link.role); dv.started = true
                    synchronized(link.recent) { dv.samples.addAll(link.recent) }
                    x.devices[link.id] = dv
                }
                if (!dv.uploaded) { dv.started = true; need = true }
            }
            if (need && s.ended) link.sock?.send(SatNet.msg("send").put("session", sid))
        }
    }

    // ───────── استقبال الملفات (نفس SatHub: resume ثم بايتات خام ثم done) ─────────

    private fun upload(ss: SatSocket, h: JSONObject) {
        try {
            if (SatNet.normDigits(h.optString("pin")) != pin) { ss.close(); return }
            val sid = SessionStore.safe(h.optString("session"))
            val dev = h.optString("dev")
            val name = java.io.File(h.optString("name")).name
            val size = h.optLong("size")
            if (SessionStore.load(sid) == null) { log("upload for unknown session $sid from $dev — refused"); ss.close(); return }
            val link = links[dev]
            val dir = SessionStore.devDir(sid, dev)
            val part = java.io.File(dir, "$name.part")
            val fin = java.io.File(dir, name)
            try { ss.socket.soTimeout = 20_000 } catch (_: Throwable) {}
            if (fin.exists() && fin.length() == size) {
                ss.send(SatNet.msg("resume").put("offset", size)); ss.send(SatNet.msg("done")); ss.close(); return
            }
            var have = if (part.exists()) part.length() else 0L
            if (have > size) { part.delete(); have = 0L }
            ss.send(SatNet.msg("resume").put("offset", have))
            val input = ss.socket.getInputStream()
            val buf = ByteArray(64 * 1024)
            var left = size - have
            var got = have
            var lastUi = 0L
            java.io.RandomAccessFile(part, "rw").use { raf ->
                raf.seek(have)
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw java.io.IOException("connection lost")
                    raf.write(buf, 0, n)
                    left -= n; got += n
                    val now = System.currentTimeMillis()
                    if (link != null && now - lastUi > 300) {
                        lastUi = now
                        link.transfer = name
                        link.transferPct = if (size > 0) (got * 100 / size).toInt() else 100
                        changed()
                    }
                }
            }
            if (fin.exists()) fin.delete()
            part.renameTo(fin)
            ss.send(SatNet.msg("done"))
            log("received $name (${size / 1024} KB) from ${link?.name ?: dev}")
            link?.let { it.transfer = ""; it.transferPct = -1 }
            changed()
        } catch (t: Throwable) {
            // انقطع الرفع: الجهاز بيرجع يحاول ويكمّل من مكان ما وقف
            log("upload interrupted: ${t.message}")
        } finally {
            ss.close()
        }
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
    private var lastFlush = 0L

    private fun watchdog() {
        val now = System.currentTimeMillis()
        if (now - lastFlush > 3_000) { lastFlush = now; flushSamples() }
        if (now - lastStats > 10_000) {
            lastStats = now
            for (l in links.values) if (l.connected) log("stats ${l.name}: ${l.counts}")
        }
        for (l in links.values) if (l.connected && now - l.lastSeen > 12_000) { l.sock?.close() }
    }
}
