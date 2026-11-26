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
            val r = FakeDev(host, pin, "fake-$i", if (count == 1) "جهاز وهمي" else "جهاز وهمي $i", "--both" in args, test, i).run(secs)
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

    fun run(secs: Int): Boolean {
        val ss = try { open(host) } catch (t: Throwable) { println("[$name] FAIL: ما قدرت أتصل: ${t.message}"); return false }
        ss.send(
            SatNet.msg("hello").put("pin", pin).put("id", id).put("name", name).put("role", role).put("ver", SatNet.VERSION)
                .put("lid", "fake").put("lleft", -1L).put("own", false),
        )
        val w = ss.read()
        if (w?.optString("t") != "welcome") { println("[$name] FAIL: ما في welcome، الرد: $w"); ss.close(); return false }
        println("[$name] connected to ${w.optString("name")} active='${w.optString("active")}'")
        sendCfgs(ss)
        ss.send(SatNet.msg("caps").put("zmin", 1.0).put("zmax", 8.0).put("emin", -12).put("emax", 12).put("flash", true))
        // تقرير الحالة كل نص ثانية (زي الجوال)
        Thread {
            var bat = 90 - n
            while (alive) {
                val lvl = (Math.random() * 3000).toInt()
                if (!ss.send(SatNet.msg("lvl").put("l", lvl).put("rec", false).put("bat", bat).put("free", 25_000L + n * 1000).put("ll", -1L))) break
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
                    sendCfgs(ss)
                }
                "start", "stop", "send", "flip" -> println("[$name] got ${m.optString("t")} (مش متوقع بالمرحلة 1)")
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

    private fun sendCfgs(ss: SatSocket) {
        ss.send(
            SatNet.msg("cfgs").put("front", false).put("q", 720).put("portrait", false).put("orient", "auto").put("rot", 0)
                .put("mirror", false).put("zoom", 1.0).put("exp", 0).put("torch", false).put("gain", 1.0).put("aSrc", 0)
                .put("role", role).put("rec", false),
        )
    }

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
