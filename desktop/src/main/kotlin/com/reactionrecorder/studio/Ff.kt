package com.reactionrecorder.studio

import java.io.File
import java.util.concurrent.TimeUnit

/** أداة الفيديو ffmpeg: وينها، وتشغيلها بهدوء */
object Ff {
    /** جنب البرنامج المثبّت أولًا، وبعدين مكان معروف على الجهاز، وبعدين PATH */
    val exe: File? by lazy {
        val app = System.getProperty("compose.application.resources.dir")
        val own = try { File(ProcessHandle.current().info().command().orElse("")).parentFile } catch (_: Throwable) { null }
        (listOfNotNull(System.getProperty("rr.ffmpeg"), System.getenv("RR_FFMPEG")).map { File(it) } +
            listOfNotNull(app?.let { File(it, "ffmpeg.exe") }, own?.let { File(it, "ffmpeg.exe") }, File("C:/projects/SimulationStudio/vendor/ffmpeg/ffmpeg.exe")) +
            (System.getenv("PATH") ?: "").split(File.pathSeparator).map { File(it, "ffmpeg.exe") }).firstOrNull { it.isFile }
    }

    fun start(args: List<String>, stderr: ProcessBuilder.Redirect = ProcessBuilder.Redirect.DISCARD): Process {
        val e = exe ?: throw IllegalStateException("ffmpeg مش موجود")
        return ProcessBuilder(listOf(e.path, "-hide_banner", "-nostdin", "-loglevel", "error") + args).redirectError(stderr).start()
    }

    /** تشغيل كامل: بيرجع نص الخطأ (فاضي = تمام) */
    fun run(args: List<String>, timeoutSec: Long = 3600, onStart: (Process) -> Unit = {}): String {
        val err = File.createTempFile("rrff", ".log")
        try {
            val p = start(args, ProcessBuilder.Redirect.to(err)); onStart(p)
            p.inputStream.use { it.readBytes() }
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) { p.destroyForcibly(); return "timeout" }
            return if (p.exitValue() == 0) "" else err.readText().ifBlank { "exit ${p.exitValue()}" }.takeLast(1500)
        } finally { err.delete() }
    }

    class Info(val duration: Double, val w: Int, val h: Int, val rotation: Int, val codec: String = "")
    private val infos = java.util.concurrent.ConcurrentHashMap<String, Info>()

    /** المدة والأبعاد (بعد تدوير الملف) من ترويسة الملف */
    fun info(f: File): Info = infos.getOrPut("${f.path}|${f.length()}") {
        val e = exe ?: return Info(0.0, 0, 0, 0)
        val p = ProcessBuilder(e.path, "-hide_banner", "-nostdin", "-i", f.path).redirectErrorStream(true).start()
        val t = p.inputStream.bufferedReader().use { it.readText() }; p.waitFor(20, TimeUnit.SECONDS)
        val d = Regex("Duration: (\\d+):(\\d+):([\\d.]+)").find(t)?.destructured?.let { (h, m, s) -> h.toInt() * 3600 + m.toInt() * 60 + s.toDouble() } ?: 0.0
        val sz = Regex("Video:.*?[ ,](\\d{2,5})x(\\d{2,5})").find(t)?.destructured
        val co = Regex("Video: (\\w+)").find(t)?.groupValues?.get(1) ?: ""
        val rot = Regex("rotation of (-?[\\d.]+)").find(t)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt() ?: 0
        val w = sz?.component1()?.toInt() ?: 0; val h = sz?.component2()?.toInt() ?: 0
        if (Math.abs(rot) % 180 == 90) Info(d, h, w, rot, co) else Info(d, w, h, rot, co)
    }

    fun duration(f: File) = info(f).duration
}
