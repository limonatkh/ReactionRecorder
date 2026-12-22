package com.reactionrecorder.desktop.fake

import com.reactionrecorder.desktop.Hub
import com.reactionrecorder.desktop.LocalMics
import com.reactionrecorder.desktop.SessionStore
import com.reactionrecorder.desktop.SoundAlign
import java.io.File

/*
 * تجربة على جوال حقيقي: اللي بينعمل وقت التسجيل بيوصل للمونتاج؟
 * 40 ثانية بالجوال + مايك اللابتوب: ⭐ عند 5، إيقاف مؤقت 12–20، ✖ عند 27. بعدها ضبط الصوت، وإرسال للجوال.
 * ./gradlew handOffPhoneTest   (غرفة التحكم لازم تكون مسكّرة)
 */
fun main() {
    fun wait(ms: Long, ok: () -> Boolean): Boolean { val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { if (ok()) return true; Thread.sleep(200) }; return ok() }
    fun end(s: String): Nothing { println("RESULT $s"); Hub.stop(); System.exit(if (s.startsWith("OK")) 0 else 1); error("") }
    LocalMics.refresh(); Hub.start()
    println("READY ${Hub.port}")
    if (!wait(120_000) { Hub.usableLinks().any { it.ver >= 3 && it.cfgs != null } }) end("phone did not join")
    val l = Hub.usableLinks().first { it.ver >= 3 }
    if (l.role != "both") { Hub.setRole(l.id, "both"); wait(8000) { l.role == "both" } }
    val hadPc = LocalMics.active()
    if (hadPc.isEmpty()) LocalMics.mics.values.firstOrNull { !it.key.contains("DroidCam") }?.let { LocalMics.setOn(it, true, persist = false) }
    println("phone role=${l.role}, pc mics=${LocalMics.active().size}")
    Thread.sleep(3000)
    val say = try {
        ProcessBuilder("powershell", "-NoProfile", "-Command", "Add-Type -AssemblyName System.Speech; \$s=New-Object System.Speech.Synthesis.SpeechSynthesizer; \$s.Rate=1; 1..9 | % { \$s.Speak('This is a sync test number ' + \$_ + '. Clap, stop, pocket, table, kitchen.') }").start()
    } catch (_: Throwable) { null }
    val sid = Hub.startSession() ?: end("no session")
    val t0 = System.nanoTime()
    fun at(sec: Int) { while (System.nanoTime() - t0 < sec * 1_000_000_000L) Thread.sleep(20) }
    at(7); Hub.mark("star"); at(14); Hub.pause(); at(22); Hub.resume(); at(29); Hub.mark("x"); at(42)
    Hub.stopSession(); say?.destroy()
    println("SESSION $sid")
    if (!wait(180_000) { SessionStore.load(sid)!!.devices.values.all { it.uploaded } }) end("files did not arrive")
    SoundAlign.alignSession(sid)
    val s = SessionStore.load(sid)!!
    val pc = s.devices.values.firstOrNull { it.id.startsWith("pc-") }
    if (pc != null) {
        println("META " + File(SessionStore.devDir(sid, pc.id), "meta.json").readText())
        println("LEFT " + SoundAlign.measure(s, pc, s.devices[l.id]!!)?.let { "%.1f ms r=%.2f n=%d".format(java.util.Locale.US, it.ms, it.r, it.windows) })
    }
    if (!Hub.offerTo(l.id, sid)) end("offer refused")
    if (!wait(180_000) { l.takePct == 100 || l.takeMsg.isNotEmpty() } || l.takePct != 100) end("phone did not take it: ${l.takeMsg}")
    end("OK $sid")
}
