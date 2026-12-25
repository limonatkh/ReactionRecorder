package com.reactionrecorder.studio

import android.content.Context
import com.reactionrecorder.PodMixer
import java.io.BufferedOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/** تصدير الفيديو: كل قطعة لحالها بـ ffmpeg، بعدين بتنلزق بدون إعادة ضغط، والصوت بيتركب مرة وحدة */
class Exporter(private val ctx: Context, private val tl: Timeline, private val out: File) {
    @Volatile var progress = 0f; private set
    @Volatile var step = "عم نجهّز…"; private set
    @Volatile var cancelled = false; private set
    /** قطع رفضها كرت الشاشة (للتشخيص) */
    @Volatile var slow = 0; private set
    val warnings = java.util.Collections.synchronizedList(ArrayList<String>())
    private val procs = java.util.Collections.synchronizedSet(HashSet<Process>())

    fun cancel() { cancelled = true; synchronized(procs) { procs.forEach { it.destroyForcibly() } } }

    class Stop : Exception()
    private fun check() { if (cancelled) throw Stop() }

    private fun ff(args: List<String>): String {
        var me: Process? = null
        return try { Ff.run(args) { me = it; procs += it; if (cancelled) it.destroyForcibly() } } finally { me?.let { procs -= it } }
    }

    /** null = تمام، وإلا سبب الفشل ("" = انلغى) */
    fun run(): String? {
        val tmp = File(ctx.cacheDir, "export_" + System.nanoTime()).also { it.mkdirs() }
        try {
            if (tl.frames <= 0 || tl.pieces.isEmpty()) return "ما ضل إشي بالفيديو بعد القص"
            val rate = if (min(tl.outW, tl.outH) >= 1080) 10_000 else if (min(tl.outW, tl.outH) >= 720) 6_000 else 2_500
            val need = (tl.dur * (rate + 1600) / 8 * 1024 * 2).toLong() + 300_000_000L
            out.absoluteFile.parentFile.mkdirs()
            for (d in listOf(tmp, out.absoluteFile.parentFile)) if (d.usableSpace < need) return "المساحة ما بتكفي: لازم ${need / 1_048_576} ميجا فاضية على ${d.toPath().root}"
            step = "عم نخلط الصوت"
            val wav = File(tmp, "audio.wav"); mix(wav); check()
            step = "عم نعمل الفيديو"
            val enc = encoder()
            val list = tl.pieces
            val files = list.indices.map { File(tmp, "s$it.mp4") }
            val next = AtomicInteger(); val done = AtomicLong(); val fail = java.util.concurrent.atomic.AtomicReference<Throwable>()
            val workers = if (enc == "libx264") 1 else 2
            val pool = Executors.newFixedThreadPool(workers)
            repeat(workers) {
                pool.execute {
                    try {
                        while (fail.get() == null && !cancelled) {
                            val i = next.getAndIncrement(); if (i >= list.size) break
                            piece(list[i], files[i], enc, rate)
                            progress = 0.08f + 0.87f * done.addAndGet(list[i].n1 - list[i].n0) / tl.frames
                        }
                    } catch (t: Throwable) { fail.compareAndSet(null, t) }
                }
            }
            pool.shutdown(); pool.awaitTermination(1, java.util.concurrent.TimeUnit.DAYS)
            check(); fail.get()?.let { throw it }
            step = "عم نركّب الفيديو"
            val txt = File(tmp, "list.txt"); txt.writeText(files.joinToString("\n") { "file '${it.name}'" })
            val made = File(tmp, "out.mp4")
            val e = ff(listOf("-y", "-f", "concat", "-safe", "0", "-i", txt.path, "-i", wav.path, "-map", "0:v", "-map", "1:a", "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", made.path))
            check(); if (e.isNotEmpty()) return "تركيب الفيديو فشل: $e"
            val len = Ff.info(made).duration
            if (Math.abs(len - tl.dur) > 0.25) return "طول الفيديو طلع غلط (${len.toInt()} ثانية بدل ${tl.dur.toInt()})"
            java.nio.file.Files.move(made.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            progress = 1f; step = "خلص"
            return null
        } catch (_: Stop) { return "" } catch (t: Throwable) { return if (cancelled) "" else t.message ?: t.toString() } finally { tmp.deleteRecursively() }
    }

    private fun piece(pc: Piece, f: File, enc: String, rate: Int) {
        val n = pc.n1 - pc.n0
        var err = ""
        // محاولة ثانية: آخر الملف بدون صورة، أو كرت الشاشة رفض → بنرجع شوي وبنضغط بالمعالج
        val gpu = enc == "h264_qsv" && tl.gpuFit(pc, pc.n0, pc.n1)
        for ((g, e, back) in listOf(Triple(gpu, enc, 0.0), Triple(false, enc, 0.0), Triple(false, "libx264", 1.5))) {
            if (gpu && !g && e == enc) slow++
            check()
            val keep = g && tl.gpuKeep(pc)
            err = ff(listOf("-y") + tl.graph(pc, pc.n0, pc.n1, back, g, keep) + listOf("-map", "[v]", "-frames:v", "$n", "-r", "$FPS") + encArgs(e, rate, keep) + listOf("-an", f.path))
            if (err.isEmpty() && f.length() > 500 && Math.abs(Ff.info(f).duration - n.toDouble() / FPS) < 0.02) return
            if (err.isEmpty()) err = "قطعة ناقصة"
        }
        check()
        throw IllegalStateException("قطعة عند ${pc.o.toInt()} ثانية فشلت: $err")
    }

    private fun mix(f: File) {
        val m = PodMixer(ctx, tl.d.s, tl.d.setup, tl.d.an, tl.job.segs); warnings += m.warnings
        try {
            val total = Math.round(tl.dur * m.rate); val n = 4096
            val l = FloatArray(n); val r = FloatArray(n); val b = java.nio.ByteBuffer.allocate(n * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            BufferedOutputStream(f.outputStream(), 1 shl 18).use { o ->
                o.write(wavHead(total, m.rate))
                var k = 0L
                while (k < total) {
                    check()
                    val c = min(n.toLong(), total - k).toInt(); l.fill(0f); r.fill(0f); m.mix(k, c, 0, l, r)
                    b.clear(); for (i in 0 until c) { b.putShort(PodMixer.s16(l[i])); b.putShort(PodMixer.s16(r[i])) }
                    o.write(b.array(), 0, c * 4); k += c
                    progress = 0.08f * k / total
                }
            }
        } finally { m.close() }
    }

    private fun wavHead(frames: Long, rate: Int): ByteArray {
        val data = (frames * 4).coerceAtMost(0xFFFFFFFFL - 44).toInt()
        return java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(data + 36).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(data).array()
    }

    companion object {
        @Volatile private var best: String? = null

        /** أسرع ضاغط شغّال على هالجهاز: كرت الشاشة، وإلا المعالج */
        fun encoder(): String = best ?: (listOf("h264_qsv", "h264_nvenc", "h264_amf").firstOrNull { e ->
            try { Ff.run(listOf("-f", "lavfi", "-i", "testsrc2=s=1280x720:r=30", "-frames:v", "5") + encArgs(e, 6000) + listOf("-f", "null", "-"), 20).isEmpty() } catch (_: Throwable) { false }
        } ?: "libx264").also { best = it }

        fun encArgs(e: String, rate: Int, gpu: Boolean = false): List<String> = listOf("-c:v", e) + when (e) {
            "h264_qsv" -> listOf("-preset", "medium") + (if (gpu) emptyList() else listOf("-pix_fmt", "nv12")) + listOf("-b:v", "${rate}k", "-maxrate", "${rate * 3 / 2}k", "-bufsize", "${rate * 2}k")
            "libx264" -> listOf("-preset", "veryfast", "-pix_fmt", "yuv420p", "-crf", "20", "-maxrate", "${rate * 3 / 2}k", "-bufsize", "${rate * 2}k")
            else -> listOf("-pix_fmt", "yuv420p", "-b:v", "${rate}k", "-maxrate", "${rate * 3 / 2}k")
        } + listOf("-profile:v", "high", "-bf", "0", "-g", "60", "-video_track_timescale", "30000", "-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709")
    }
}
