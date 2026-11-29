package com.reactionrecorder.desktop.fake

import com.reactionrecorder.desktop.SatNet
import com.reactionrecorder.desktop.SatSocket
import org.json.JSONObject
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.system.exitProcess

/**
 * جهاز وهمي بيحكي نفس بروتوكول تطبيق الجوال (SatelliteService) — للتجربة بدون جوال.
 *
 *   gradlew fakeDevice --args="HOST PIN [عدد] [--test] [--badpin] [--both] [--secs=N]"
 *
 * --test : بيفحص الرسائل اللي بتوصل من المدير وبيطلع بنتيجة (0 = نجح)
 * --badpin: بيجرّب رمز غلط ولازم ينرفض
 * --both : بيبلّش كمرة ومايك (الافتراضي مايك زي الجوال)
 */
fun main(args: Array<String>) {
    val pos = args.filter { !it.startsWith("--") }
    val host = pos.getOrNull(0) ?: "127.0.0.1"
    val pin = pos.getOrNull(1) ?: "0000"
    val count = pos.getOrNull(2)?.toIntOrNull() ?: 1
    val test = "--test" in args
    val secs = args.firstOrNull { it.startsWith("--secs=") }?.substringAfter('=')?.toIntOrNull() ?: if (test) 14 else 100000

    if ("--badpin" in args) {
        val ss = open(host)
        ss.send(SatNet.msg("hello").put("pin", if (pin == "9999") "1111" else "9999").put("id", "fake-bad").put("name", "غلط").put("role", "mic").put("ver", 1))
        val r = ss.read()
        val ok = r?.optString("t") == "deny"
        println(if (ok) "PASS badpin: الرمز الغلط انرفض (deny ${r?.optString("why")})" else "FAIL badpin: الرد كان $r")
        exitProcess(if (ok) 0 else 1)
    }

    val fails = AtomicInteger()
    val threads = (1..count).map { i ->
        Thread {
            val d = FakeDev(host, pin, "fake-$i", if (count == 1) "جهاز وهمي" else "جهاز وهمي $i", "--both" in args, test, i)
            if ("--hot" in args) d.temp = 3
            if ("--camfail" in args) d.camFail = true
            if ("--silent" in args) d.silent = true
            if ("--lowbat" in args) d.batOverride = 8
            val r = d.run(secs)
            if (!r) fails.incrementAndGet()
        }.also { it.start() }
    }
    threads.forEach { it.join() }
    if (test) {
        println(if (fails.get() == 0) "PASS: كل الأجهزة الوهمية ($count) نجحت" else "FAIL: ${fails.get()} من $count فشلوا")
        exitProcess(if (fails.get() == 0) 0 else 1)
    }
}

private fun open(host: String): SatSocket {
    val h = if (host.contains(':')) host.substringBefore(':') else host
    val p = if (host.contains(':')) host.substringAfter(':').toInt() else SatNet.PORT
    val s = Socket()
    s.connect(InetSocketAddress(h, p), 3500)
    s.soTimeout = 10_000
    return SatSocket(s)
}

class FakeDev(val host: String, val pin: String, val id: String, val name: String, both: Boolean, val test: Boolean, val n: Int) {
    @Volatile var role = if (both) "both" else "mic"
    @Volatile var pvVideo = false
    @Volatile var pvIv = 125
    @Volatile var pvPx = 320
    @Volatile var alive = true
    var pings = 0
    var pvSeen: JSONObject? = null
    var roleChanged = false
    var framesSent = 0
    private val t0 = System.currentTimeMillis()
    // تسجيل وهمي (زي SatelliteService: بيسجّل عنده، وبيرفع بعد الإيقاف لما المدير يطلب)
    @Volatile var recording = false
    @Volatile var screenOn = true
    // للتجربة: مشاكل وهمية عشان نشوف التنبيهات
    @Volatile var temp = 0
    @Volatile var camFail = false
    /** الإطارات المكتوبة بالثانية وقت التسجيل (للتجربة: أقل من 30 = عم يضيّع صور) */
    @Volatile var fpsOut = 30.0
    @Volatile var silent = false
    @Volatile var batOverride: Int? = null
    @Volatile var curSession = ""
    var recStartNs = 0L; var recStartMs = 0L
    @Volatile var starts = 0; @Volatile var stops = 0; @Volatile var uploads = 0
    /** للتجربة: أول رفع بينقطع بالنص (عشان نجرب الإكمال من مكان ما وقف) */
    var dropFirstUpload = false
    val dir: java.io.File = java.io.File(System.getProperty("java.io.tmpdir"), "rr-fake-$id").also { it.mkdirs() }

    private fun writeFiles(sid: String, ms: Long) {
        val d = java.io.File(dir, sid).also { it.mkdirs() }
        // صوت: نغمة 440Hz بطول التسجيل
        val frames = (ms * 44100 / 1000).coerceAtLeast(4410)
        val pcm = java.io.ByteArrayOutputStream()
        val bb = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt((36 + frames * 2).toInt()); bb.put("WAVE".toByteArray()); bb.put("fmt ".toByteArray())
        bb.putInt(16); bb.putShort(1); bb.putShort(1); bb.putInt(44100); bb.putInt(88200); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt((frames * 2).toInt())
        pcm.write(bb.array())
        for (i in 0 until frames) { val s = (Math.sin(i * 2 * Math.PI * 440 / 44100) * 8000).toInt(); pcm.write(s and 0xFF); pcm.write((s shr 8) and 0xFF) }
        java.io.File(d, "audio.wav").writeBytes(pcm.toByteArray())
        if (role == "both") java.io.File(d, "video.mp4").writeBytes(ByteArray(3_000_000) { (it * 31 + n).toByte() })
        java.io.File(d, "meta.json").writeText(
            JSONObject().put("v", 1).put("session", sid).put("dev", id).put("role", role).put("name", name)
                .put("audio", JSONObject().put("file", "audio.wav").put("rate", 44100).put("frames", frames).put("f0", 0).put("t0", recStartNs).put("f1", frames).put("t1", recStartNs + ms * 1_000_000).put("tsOk", true).put("fallbackStart", recStartNs))
                .toString(),
        )
    }

    /** المرحلة 5: زي الجوال، بيسحب ملفات الجلسة من الكمبيوتر (session.json آخر إشي) لمجلد recv/<sid> */
    @Volatile var received: java.io.File? = null
    /** للتجربة: يقطع أول ملف بالنص عشان نجرب الاستئناف */
    @Volatile var cutFirstFetch = false
    private fun receive(ctl: SatSocket, m: org.json.JSONObject) {
        val sid = m.optString("session")
        val out = java.io.File(dir, "recv/$sid").also { it.mkdirs() }
        val arr = m.optJSONArray("files")!!
        val files = (0 until arr.length()).map { arr.getJSONObject(it) }.sortedBy { if (it.optString("p") == "session.json") 1 else 0 }
        for (o in files) {
            val p = o.optString("p"); val n = o.optLong("n")
            val dest = java.io.File(out, p).also { it.parentFile.mkdirs() }
            var ok = false; var tries = 0
            while (!ok && tries < 3) { tries++; ok = fetch(sid, p, n, dest) }
            if (!ok) { ctl.send(SatNet.msg("took").put("session", sid).put("ok", false).put("why", "fetch $p")); return }
            ctl.send(SatNet.msg("takep").put("session", sid).put("pct", 50))
        }
        received = out
        ctl.send(SatNet.msg("took").put("session", sid).put("ok", true))
        println("[$name] received $sid")
    }

    private fun fetch(sid: String, p: String, size: Long, dest: java.io.File): Boolean {
        val part = java.io.File(dest.path + ".part")
        val have = if (part.exists()) part.length() else 0L
        val s = Socket()
        return try {
            val h = if (host.contains(':')) host.substringBefore(':') else host
            val pt = if (host.contains(':')) host.substringAfter(':').toInt() else SatNet.PORT
            s.connect(InetSocketAddress(h, pt), 3500); s.soTimeout = 10_000
            s.getOutputStream().write((SatNet.msg("fetch").put("pin", pin).put("dev", id).put("session", sid).put("path", p).put("offset", have).toString() + "\n").toByteArray())
            val inp = s.getInputStream()
            val head = java.io.ByteArrayOutputStream()
            while (true) { val b = inp.read(); if (b < 0) return false; if (b == '\n'.code) break; head.write(b) }
            val hj = org.json.JSONObject(head.toString("UTF-8"))
            if (hj.optString("t") != "file" || hj.optLong("size") != size) return false
            var left = size - have
            val buf = ByteArray(32 * 1024)
            java.io.RandomAccessFile(part, "rw").use { raf ->
                raf.seek(have)
                while (left > 0) {
                    val want = if (cutFirstFetch && have == 0L && size > 1000) minOf(buf.size.toLong(), left, size / 2 - (size - left)) else minOf(buf.size.toLong(), left)
                    if (want <= 0) { cutFirstFetch = false; return false } // انقطاع مقصود بالنص
                    val n = inp.read(buf, 0, want.toInt())
                    if (n < 0) return false
                    raf.write(buf, 0, n); left -= n
                }
            }
            if (dest.exists()) dest.delete()
            part.renameTo(dest)
        } catch (_: Throwable) { false } finally { try { s.close() } catch (_: Throwable) {} }
    }

    private fun uploadSession(ctl: SatSocket, sid: String) {
        val d = java.io.File(dir, sid)
        if (!d.exists()) { ctl.send(SatNet.msg("nosession").put("session", sid)); return }
        for (f in listOf("audio.wav", "video.mp4", "meta.json").map { java.io.File(d, it) }.filter { it.exists() }) {
            var ok = false; var tries = 0
            while (!ok && tries < 3) { tries++; ok = uploadFile(sid, f) }
            if (!ok) { println("[$name] upload FAILED ${f.name}"); return }
        }
        ctl.send(SatNet.msg("sent").put("session", sid))
        uploads++
        println("[$name] sent $sid")
    }

    private fun uploadFile(sid: String, f: java.io.File): Boolean = try {
        val ss = open(host)
        ss.socket.soTimeout = 20_000
        ss.send(SatNet.msg("upload").put("pin", pin).put("dev", id).put("session", sid).put("name", f.name).put("size", f.length()))
        val r = ss.read()
        if (r?.optString("t") == "done") { ss.close(); true } else {
            val off = r?.optLong("offset", 0L) ?: 0L
            val out = ss.socket.getOutputStream()
            java.io.RandomAccessFile(f, "r").use { raf ->
                raf.seek(off)
                val buf = ByteArray(64 * 1024)
                var sent = off
                val cut = if (dropFirstUpload && f.name != "meta.json") f.length() / 2 else Long.MAX_VALUE
                while (true) {
                    val n = raf.read(buf); if (n < 0) break
                    out.write(buf, 0, n); sent += n
                    if (sent >= cut) { dropFirstUpload = false; out.flush(); println("[$name] (test) cutting upload of ${f.name} at $sent"); ss.close(); return false }
                }
                out.flush()
            }
            val d = ss.read()
            ss.close()
            d?.optString("t") == "done"
        }
    } catch (t: Throwable) { println("[$name] upload error ${f.name}: ${t.message}"); false }

    fun run(secs: Int): Boolean {
        val ss = try { open(host) } catch (t: Throwable) { println("[$name] FAIL: ما قدرت أتصل: ${t.message}"); return false }
        ss.send(
            SatNet.msg("hello").put("pin", pin).put("id", id).put("name", name).put("role", role).put("ver", 3)
                .put("lid", "fake").put("lleft", -1L).put("own", false),
        )
        val w = ss.read()
        if (w?.optString("t") != "welcome") { println("[$name] FAIL: ما في welcome، الرد: $w"); ss.close(); return false }
        println("[$name] connected to ${w.optString("name")} active='${w.optString("active")}'")
        sendCfgs(ss)
        ss.send(capsMsg())
        // تقرير الحالة كل نص ثانية (زي الجوال)
        Thread {
            var bat = batOverride ?: (90 - n)
            while (alive) {
                val lvl = if (silent) 0 else (Math.random() * 3000).toInt()
                if (!ss.send(SatNet.msg("lvl").put("l", lvl).put("rec", recording).put("bat", bat).put("free", 25_000L + n * 1000).put("ll", -1L).put("temp", temp).put("rssi", -60).put("scr", screenOn).also { if (recording) it.put("camOk", !camFail).put("fpsCam", 30.0).put("fpsOut", fpsOut).put("fpsWant", 30) })) break
                if (Math.random() < 0.01) bat = (bat - 1).coerceAtLeast(5)
                try { Thread.sleep(500) } catch (_: Throwable) { break }
            }
        }.also { it.isDaemon = true }.start()
        // صور المعاينة
        Thread {
            var last = 0L
            while (alive) {
                val now = System.currentTimeMillis()
                if (pvVideo && role == "both" && now - last >= pvIv) {
                    last = now
                    val (wd, ht, j) = frame()
                    if (!ss.send(SatNet.msg("pvf").put("w", wd).put("h", ht).put("snap", false).put("j", j))) break
                    framesSent++
                }
                try { Thread.sleep(50) } catch (_: Throwable) { break }
            }
        }.also { it.isDaemon = true }.start()

        val deadline = System.currentTimeMillis() + secs * 1000L
        while (System.currentTimeMillis() < deadline) {
            val m = ss.read() ?: break
            when (m.optString("t")) {
                "ping" -> {
                    pings++
                    val t2 = System.nanoTime()
                    ss.sendStamped { t3 -> SatNet.msg("pong").put("id", m.optInt("id")).put("t2", t2).put("t3", t3) }
                }
                "pv" -> {
                    pvSeen = m
                    pvVideo = m.optBoolean("video")
                    pvIv = m.optInt("iv", 125).coerceIn(80, 5000)
                    pvPx = m.optInt("px", 320).coerceIn(120, 480)
                    println("[$name] pv video=$pvVideo iv=$pvIv px=$pvPx audio=${m.optBoolean("audio")} level=${m.optBoolean("level")}")
                }
                "cfg" -> {
                    if (m.has("role")) {
                        role = if (m.optString("role") == "both") "both" else "mic"
                        roleChanged = true
                        println("[$name] role -> $role")
                    }
                    // بروتوكول 2: زي الجوال، بنحفظ القيم وبنرجّعها بـ cfgs
                    for (key in m.keys()) if (key !in setOf("t", "role", "afx", "afy", "restartCam")) state.put(key, m.get(key))
                    if (m.optBoolean("lockNow")) screenOn = false
                    if (m.optBoolean("wakeNow")) screenOn = true
                    if (m.has("afx")) lastTap = "${m.optDouble("afx")},${m.optDouble("afy")}"
                    if (m.optBoolean("restartCam")) restarts++
                    cfgCount++
                    sendCfgs(ss)
                }
                "start" -> {
                    val sid = m.optString("session")
                    if (recording && curSession == sid) continue
                    curSession = sid; recording = true; recStartNs = System.nanoTime(); recStartMs = System.currentTimeMillis()
                    starts++
                    println("[$name] start $sid")
                }
                "stop" -> if (recording) {
                    recording = false
                    writeFiles(curSession, System.currentTimeMillis() - recStartMs)
                    stops++
                    println("[$name] stop $curSession")
                }
                "send" -> {
                    val sid = m.optString("session")
                    Thread { uploadSession(ss, sid) }.also { it.isDaemon = true }.start()
                }
                "flip" -> println("[$name] got flip")
                "take" -> Thread { receive(ss, m) }.also { it.isDaemon = true }.start()
            }
        }
        alive = false
        ss.close()
        if (!test) return true
        val pv = pvSeen
        val ok = pings >= 3 && pv != null && pv.optBoolean("video") && !pv.optBoolean("audio") && pv.optInt("iv") in 2000..5000
        println("[$name] ${if (ok) "PASS" else "FAIL"}: pings=$pings pv=$pv framesSent=$framesSent role=$role")
        return ok
    }

    /** إعدادات الكمرة الحالية (بروتوكول 1 + 2) */
    val state: JSONObject = JSONObject().put("front", false).put("q", 720).put("portrait", false).put("orient", "auto").put("rot", 0)
        .put("mirror", false).put("zoom", 1.0).put("exp", 0).put("torch", false).put("gain", 1.0).put("aSrc", 0)
        .put("name", name).put("stab", true).put("afLock", false).put("aeLock", false).put("awbLock", false).put("awb", "auto")
        .put("focusDist", -1.0).put("fps", 30).put("lens", "")
    @Volatile var lastTap = ""
    @Volatile var restarts = 0
    @Volatile var cfgCount = 0

    private fun sendCfgs(ss: SatSocket) {
        val o = JSONObject(state.toString()).put("t", "cfgs").put("role", role).put("rec", recording).put("v", 2)
        ss.send(o)
    }

    private fun capsMsg(): JSONObject = SatNet.msg("caps").put("zmin", 1.0).put("zmax", 8.0).put("emin", -12).put("emax", 12).put("flash", true)
        .put("v", 2).put("manualFocus", true).put("minFocus", 10.0).put("fpsRanges", org.json.JSONArray().put(24).put(30))
        .put("awbModes", org.json.JSONArray().put("auto").put("daylight").put("cloudy").put("indoor").put("fluorescent"))
        .put("aeLockOk", true).put("awbLockOk", true).put("lens", "0")
        .put("lenses", org.json.JSONArray().put(JSONObject().put("id", "0").put("front", false).put("focal", 4.2)).put(JSONObject().put("id", "2").put("front", false).put("focal", 1.8)).put(JSONObject().put("id", "1").put("front", true).put("focal", 2.5)))

    /** صورة 16:9 ملونة فيها اسم الجهاز والوقت — زي اللي بيبعتها الجوال (JPEG base64) */
    private fun frame(): Triple<Int, Int, String> {
        val w = pvPx; val h = pvPx * 9 / 16
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        val hue = ((System.currentTimeMillis() - t0) / 40000f + n * 0.17f) % 1f
        g.color = Color.getHSBColor(hue, 0.5f, 0.6f)
        g.fillRect(0, 0, w, h)
        g.color = Color.WHITE
        g.font = Font("Segoe UI", Font.BOLD, 22)
        g.drawString(name, 12, 34)
        g.font = Font("Consolas", Font.PLAIN, 18)
        g.drawString(java.time.LocalTime.now().withNano(0).toString(), 12, h - 16)
        g.dispose()
        val bos = ByteArrayOutputStream()
        ImageIO.write(img, "jpg", bos)
        return Triple(w, h, Base64.getEncoder().encodeToString(bos.toByteArray()))
    }
}
