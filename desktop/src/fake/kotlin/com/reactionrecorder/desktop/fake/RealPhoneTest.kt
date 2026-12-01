package com.reactionrecorder.desktop.fake

import com.reactionrecorder.desktop.Hub
import com.reactionrecorder.desktop.SessionStore
import org.json.JSONObject
import java.io.File

/*
 * تجربة أوتوماتيكية على جوال حقيقي: بيقوم مقام غرفة التحكم (نفس الرمز ونفس الـ hubId، فالجوال بيرجع يتصل لحاله)،
 * وبيكبس كل الأزرار بالترتيب، وبيقرأ من الجوال (adb logcat RRcam) شو عملت الكمرة فعليًا.
 * ./gradlew realPhoneTest --args="<adb-serial>"   (لازم غرفة التحكم تكون مسكّرة)
 * النتيجة: build/realtest/report.txt
 */

private val out = StringBuilder()
private fun say(s: String) { println(s); out.append(s).append('\n') }

private lateinit var serial: String
private val adbExe = System.getenv("LOCALAPPDATA") + "\\Android\\Sdk\\platform-tools\\adb.exe"

private fun adb(vararg a: String): String = try {
    val p = ProcessBuilder(listOf(adbExe, "-s", serial) + a).redirectErrorStream(true).start()
    val t = p.inputStream.bufferedReader().readText(); p.waitFor(); t
} catch (t: Throwable) { "adb error: $t" }

/** آخر سطر حالة الكمرة من الجوال (ae af awb iso us ...) */
private fun camLines(): List<String> = adb("logcat", "-d", "-s", "RRcam:I").lines().filter { "ae=" in it || "torch" in it }

private fun camState(): Map<String, String> {
    val l = camLines().lastOrNull { "ae=" in it } ?: return emptyMap()
    return Regex("(\\w+)=(\\S+)").findAll(l.substringAfter("RRcam")).associate { it.groupValues[1] to it.groupValues[2] }
}

private fun waitFor(ms: Long, what: () -> Boolean): Boolean {
    val t0 = System.currentTimeMillis()
    while (System.currentTimeMillis() - t0 < ms) { if (what()) return true; Thread.sleep(200) }
    return false
}

private fun cfg(id: String, vararg kv: Pair<String, Any>) {
    val o = JSONObject(); for ((k, v) in kv) o.put(k, v)
    Hub.sendCfg(id, o)
    Thread.sleep(1500)
}

fun main(args: Array<String>) {
    serial = args.getOrNull(0) ?: error("adb serial needed")
    val dir = File("build/realtest").also { it.mkdirs() }
    say("== تجربة الجوال الحقيقي ${java.time.LocalDateTime.now().withNano(0)}")
    Hub.start()
    say("المدير شغّال على ${Hub.port}، الرمز ${Hub.pin}")
    if (!waitFor(90_000) { Hub.usableLinks().isNotEmpty() }) { say("❌ الجوال ما اتصل خلال 90 ثانية"); finish(dir); return }
    val l = Hub.usableLinks().first()
    val id = l.id
    say("✓ الجوال اتصل: ${l.name} ver=${l.ver}")
    waitFor(10_000) { l.cfgs != null && l.caps != null }
    say("القدرات: " + (l.caps?.toString()?.take(400) ?: "—"))
    if (l.role != "both") { cfg(id, "role" to "both"); waitFor(10_000) { l.role == "both" } }
    // البداية: كل إشي مفتوح
    cfg(id, "afLock" to false, "aeLock" to false, "awbLock" to false, "awb" to "auto", "focusDist" to -1.0, "torch" to false, "lens" to "0", "zoom" to 1.0)
    Thread.sleep(3000)

    // 1) قفل الفوكس: لازم يضل مقفول وإحنا بنغيّر الزوم والإضاءة
    say("\n-- 1) قفل الفوكس")
    cfg(id, "afx" to 0.5, "afy" to 0.5)
    cfg(id, "afLock" to true, "afx" to 0.5, "afy" to 0.5)
    Thread.sleep(3000)
    adb("logcat", "-c")
    for (z in listOf(1.3, 1.6, 1.2, 1.0)) cfg(id, "zoom" to z)
    cfg(id, "exp" to -1); cfg(id, "exp" to 0)
    val afStates = camLines().filter { "ae=" in it }.mapNotNull { Regex("af=(\\d+)").find(it)?.groupValues?.get(1) }
    val scans = afStates.count { it == "3" || it == "1" }
    say("حالات الفوكس وإحنا بنغيّر: ${afStates.groupingBy { it }.eachCount()}")
    say(if (afStates.isNotEmpty() && scans == 0) "✓ الفوكس ضل مقفول (ما رجع يدوّر)" else "❌ الفوكس رجع يدوّر $scans مرة من ${afStates.size}")
    cfg(id, "afLock" to false)

    // 2) قفل الإضاءة
    say("\n-- 2) قفل الإضاءة")
    cfg(id, "aeLock" to true); Thread.sleep(2000)
    val ae = camState()
    say(if (ae["ae"] == "3") "✓ الكمرة قافلة الإضاءة (ae=3, ISO ${ae["iso"]})" else "❌ الإضاءة مش مقفولة: $ae")
    cfg(id, "aeLock" to false); Thread.sleep(2000)
    say("بعد الفتح: ae=${camState()["ae"]} (2 = بتعدّل لحالها)")

    // 3) الفلاش على العدسة الرئيسية وعلى الواسعة
    say("\n-- 3) الفلاش")
    cfg(id, "torch" to true); Thread.sleep(1500)
    say("الرئيسية: torch=${l.cfgs?.optBoolean("torch")} خطأ=«${l.cfgs?.optString("torchErr")}»")
    val wide = l.caps?.optJSONArray("lenses")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.optBoolean("front") }.minByOrNull { it.optDouble("focal") } }
    if (wide != null && wide.optString("id") != "0") {
        adb("logcat", "-c")
        cfg(id, "lens" to wide.optString("id")); Thread.sleep(5000)
        cfg(id, "torch" to true); Thread.sleep(2000)
        val tl = camLines().filter { "torch" in it }
        val err = l.cfgs?.optString("torchErr") ?: ""
        say("الواسعة (${wide.optString("id")}): lens=${l.cfgs?.optString("lens")} خطأ=«$err» سجل: ${tl.lastOrNull()?.substringAfter("RRcam") ?: "—"}")
        say(if (err.isEmpty() && tl.any { "alt torch on" in it }) "✓ الفلاش اشتغل مع العدسة الواسعة" else if (err.isNotEmpty()) "⚠ الجوال ما سمح، والتطبيق قال السبب: $err" else "❌ ما في جواب واضح")
        cfg(id, "torch" to false)
        cfg(id, "lens" to "0"); Thread.sleep(5000)
        say("رجعنا للرئيسية: lens=${l.cfgs?.optString("lens")}")
    } else say("ما في عدسة واسعة")
    cfg(id, "torch" to false)

    // 4) الألوان
    say("\n-- 4) الألوان")
    for (m in listOf("daylight", "indoor", "cloudy", "auto")) {
        cfg(id, "awb" to m)
        say("  $m → ${l.cfgs?.optString("awb")} (حالة الألوان بالكمرة awb=${camState()["awb"]})")
    }
    cfg(id, "awbLock" to true); Thread.sleep(1500)
    say(if (camState()["awb"] == "3") "✓ قفل الألوان (awb=3)" else "قفل الألوان: awb=${camState()["awb"]}")
    cfg(id, "awbLock" to false)

    // 5) الفوكس اليدوي
    say("\n-- 5) الفوكس اليدوي")
    cfg(id, "focusDist" to 2.0); Thread.sleep(1500)
    say("مسافة 2: af=${camState()["af"]} (0 = يدوي)، cfgs=${l.cfgs?.optDouble("focusDist")}")
    cfg(id, "focusDist" to -1.0)

    // 6) القلب للأمامية ورجوع
    say("\n-- 6) القلب")
    Hub.flip(id); Thread.sleep(5000)
    val f1 = l.cfgs?.optBoolean("front")
    Hub.flip(id); Thread.sleep(5000)
    val f2 = l.cfgs?.optBoolean("front")
    say(if (f1 == true && f2 == false) "✓ قلب للأمامية ورجع" else "❌ القلب: بعد الأولى front=$f1، بعد الثانية front=$f2")
    cfg(id, "zoom" to 1.0)

    // 7) تسجيل دقيقة والشاشة مطفية + وضع التوفير
    say("\n-- 7) تسجيل 60 ثانية، الشاشة بتنطفي فورًا، وضع التوفير")
    cfg(id, "screenOff" to "now", "saver" to true)
    val pvBefore = l.frames
    val sid = Hub.startSession()
    if (sid == null) { say("❌ التسجيل ما بلّش"); finish(dir); return }
    val fpsLog = ArrayList<String>()
    var scrOffSeen = false; var camBad = 0
    val t0 = System.currentTimeMillis()
    var pvAtOff = -1
    while (System.currentTimeMillis() - t0 < 60_000) {
        Thread.sleep(2000)
        if (l.screenOn == false) { scrOffSeen = true; if (pvAtOff < 0) pvAtOff = l.frames }
        if (l.camOk == false) camBad++
        if (l.fpsOut >= 0) fpsLog += "${l.fpsOut.toInt()}/${l.fpsCam.toInt()}"
    }
    val pvDuringOff = if (pvAtOff >= 0) l.frames - pvAtOff else -1
    Hub.stopSession()
    say("الشاشة انطفت: ${if (scrOffSeen) "✓ آه" else "❌ لأ"}")
    say("الكمرة وقفت؟ ${if (camBad == 0) "✓ لأ، ضلت تصوّر" else "❌ $camBad مرات"}")
    say("صور بالثانية (مكتوبة/من الكمرة) كل ثانيتين: ${fpsLog.joinToString(" ")}")
    val outs = fpsLog.mapNotNull { it.substringBefore('/').toIntOrNull() }
    if (outs.isNotEmpty()) say("المعدّل: ${outs.average().toInt()} إطار بالثانية (أقل: ${outs.min()})")
    say("صور المعاينة والشاشة مطفية: $pvDuringOff (وضع التوفير: كل 15 ثانية ≈ 4 بالدقيقة)")
    // الملفات
    val ok = waitFor(240_000) { SessionStore.load(sid)?.devices?.get(id)?.uploaded == true }
    val dd = SessionStore.devDir(sid, id)
    say("الملفات وصلت: ${if (ok) "✓" else "❌"}  " + (dd.listFiles()?.joinToString { "${it.name} ${it.length() / 1024}KB" } ?: ""))
    val meta = File(dd, "meta.json").takeIf { it.exists() }?.readText()?.let { JSONObject(it) }
    meta?.optJSONObject("audio")?.let { a -> say("الصوت: ${"%.1f".format(a.optLong("frames") / a.optDouble("rate", 44100.0))} ثانية") }
    meta?.optJSONObject("video")?.let { v -> say("الفيديو: ${v.optInt("w")}x${v.optInt("h")}") }
    cfg(id, "screenOff" to "off", "saver" to false)
    cfg(id, "wakeNow" to true)
    say("\nخلصت. pv before=$pvBefore")
    finish(dir)
}

private fun finish(dir: File) {
    File(dir, "report.txt").writeText(out.toString(), Charsets.UTF_8)
    Hub.stop()
    System.exit(0)
}
