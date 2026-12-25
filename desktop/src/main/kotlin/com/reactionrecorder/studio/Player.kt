package com.reactionrecorder.studio

import android.content.Context
import com.reactionrecorder.PodMixer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.min

/** إطار جاهز للعرض (BGRA) */
class Frame(val w: Int, val h: Int, val px: ByteArray) { @Volatile var n = 0L }

/**
 * معاينة حيّة: نفس القطع اللي بيصدّرها ffmpeg بس بدقة خفيفة، والصوت بينخلط مباشرة وهو اللي بيمشّي الوقت.
 * القطعة الجاي بتنفتح قبل وقتها عشان ما توقف الصورة عند القطع.
 */
class Player(private val ctx: Context) {
    @Volatile var frame: Frame? = null; private set
    @Volatile var playing = false; private set
    /** وين إحنا بالناتج (ثواني) */
    @Volatile var pos = 0.0; private set
    @Volatile var silent = false; private set
    /** إطارات وصلت متأخرة (للتشخيص) */
    @Volatile var late = 0; private set
    @Volatile private var tl: Timeline? = null
    private var run: Run? = null
    private val stills = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "still").apply { isDaemon = true } }
    @Volatile private var stillId = 0
    @Volatile private var stillProc: Process? = null

    @Synchronized fun load(t: Timeline, at: Double) { stop(); tl = t; seek(at) }

    @Synchronized fun seek(t: Double) {
        val l = tl ?: return
        val was = playing; stop()
        pos = t.coerceIn(0.0, maxOf(0.0, l.dur - 1.0 / FPS))
        if (was) play() else still()
    }

    @Synchronized fun play() {
        val l = tl ?: return
        if (playing || l.pieces.isEmpty()) return
        if (pos >= l.dur - 0.1) pos = 0.0
        stillId++; stillProc?.destroyForcibly()
        playing = true; run = Run(l, pos).also { it.start() }
    }

    @Synchronized fun stop() { playing = false; run?.end(); run = null }

    fun close() { stop(); stillId++; stillProc?.destroyForcibly(); stills.shutdownNow() }

    /** صورة وحدة لمكان الوقوف (آخر طلب بس) */
    private fun still() {
        val l = tl ?: return; val id = ++stillId; val at = pos
        stillProc?.destroyForcibly()
        stills.execute {
            if (id != stillId || l.pieces.isEmpty()) return@execute
            val n = (at * FPS).toLong().coerceIn(0, l.frames - 1); val pc = l.pieces[l.pieceAt(n)]
            try {
                val fr = Frame(l.outW, l.outH, ByteArray(l.outW * l.outH * 4))
                val p = open(l, pc, n, n + 1, false); stillProc = p
                val ok = p.inputStream.use { it.readNBytes(fr.px, 0, fr.px.size) } == fr.px.size
                if (ok && id == stillId) { fr.n = n; frame = fr }
            } catch (_: Throwable) {}
        }
    }

    private fun open(l: Timeline, pc: Piece, n0: Long, n1: Long, gpu: Boolean): Process =
        Ff.start(l.graph(pc, n0, n1, 0.0, gpu) + listOf("-map", "[v]", "-frames:v", "${n1 - n0}", "-r", "$FPS", "-pix_fmt", "bgra", "-f", "rawvideo", "pipe:1"))

    private inner class Run(val l: Timeline, val from: Double) {
        @Volatile var on = true
        private val size = l.outW * l.outH * 4
        private val free = ArrayBlockingQueue<Frame>(16).also { q -> repeat(14) { q.add(Frame(l.outW, l.outH, ByteArray(size))) } }
        private val ready = ArrayBlockingQueue<Frame>(16)
        private val procs = java.util.Collections.synchronizedSet(HashSet<Process>())
        private val first = java.util.concurrent.CountDownLatch(1)
        @Volatile private var line: SourceDataLine? = null
        @Volatile private var t0 = 0L

        fun start() { for ((n, f) in listOf("feed" to ::feed, "sound" to ::sound, "show" to ::show)) Thread({ try { f() } catch (_: InterruptedException) {} catch (_: Throwable) {} }, "player-$n").apply { isDaemon = true }.start() }

        fun end() { on = false; first.countDown(); synchronized(procs) { procs.forEach { it.destroyForcibly() } }; try { line?.stop(); line?.flush() } catch (_: Throwable) {} }

        private fun clock(): Double {
            if (t0 == 0L) return from
            val x = line
            return from + if (x != null) x.longFramePosition / 44100.0 else (System.nanoTime() - t0) / 1e9
        }

        /** بيقرأ الإطارات بالترتيب، وفاتح القطعة الجاي مسبقًا */
        private fun feed() {
            val gpu = Exporter.encoder() == "h264_qsv"
            var i = l.pieceAt((from * FPS).toLong()); var n = (from * FPS).toLong()
            val open = java.util.ArrayDeque<Pair<Piece, Process>>()
            fun fill() { while (on && open.size < 2 && i < l.pieces.size) { val pc = l.pieces[i++]; val a = maxOf(n, pc.n0); val p = open(l, pc, a, pc.n1, gpu && l.gpuFit(pc, a, pc.n1)); procs += p; if (!on) p.destroyForcibly(); open.add(pc to p) } }
            fill()
            while (on) {
                val (pc, p) = open.poll() ?: break
                n = maxOf(n, pc.n0); fill()
                p.inputStream.use { s ->
                    while (on && n < pc.n1) {
                        val f = free.take()
                        if (s.readNBytes(f.px, 0, size) < size) { free.add(f); break }
                        f.n = n++; ready.put(f); first.countDown()
                    }
                }
                n = pc.n1; procs -= p
            }
            first.countDown()
        }

        private fun sound() {
            val m = PodMixer(ctx, l.d.s, l.d.setup, l.d.an, l.job.segs)
            try {
                val fmt = AudioFormat(44100f, 16, 2, true, false)
                val x = try { AudioSystem.getSourceDataLine(fmt).also { it.open(fmt, 44100 * 4 / 4) } } catch (_: Throwable) { null }
                silent = x == null
                first.await(8, TimeUnit.SECONDS)
                if (!on) { x?.close(); return }
                line = x; t0 = System.nanoTime(); x?.start()
                if (x == null) return
                val total = Math.round(l.dur * m.rate); var k = Math.round(from * m.rate); val n = 2048
                val a = FloatArray(n); val b = FloatArray(n); val o = ByteArray(n * 4)
                while (on && k < total) {
                    val c = min(n.toLong(), total - k).toInt(); a.fill(0f); b.fill(0f); m.mix(k, c, 0, a, b)
                    for (i in 0 until c) { val u = PodMixer.s16(a[i]).toInt(); val v = PodMixer.s16(b[i]).toInt(); o[i * 4] = u.toByte(); o[i * 4 + 1] = (u shr 8).toByte(); o[i * 4 + 2] = v.toByte(); o[i * 4 + 3] = (v shr 8).toByte() }
                    x.write(o, 0, c * 4); k += c
                }
                if (on) x.drain()
                x.stop(); while (on) Thread.sleep(20); x.close()
            } finally { m.close(); if (!on) try { line?.close() } catch (_: Throwable) {} }
        }

        private fun show() {
            while (on) {
                val t = clock(); val n = (t * FPS + 0.001).toLong()
                pos = min(t, l.dur)
                var f: Frame? = null
                while (true) { val h = ready.peek() ?: break; if (h.n > n && frame != null && t0 != 0L) break; ready.poll(); if (f != null) { late++; free.offer(f) }; f = h; if (h.n >= n) break }
                if (f != null) { val old = frame; frame = f; if (old != null && old.w == l.outW && old.px.size == size) hold.addLast(old); if (hold.size > 2) free.offer(hold.removeFirst()) }
                if (t >= l.dur - 0.02) { this@Player.finish(this); return }
                Thread.sleep(6)
            }
        }
        /** آخر إطارين بيضلوا شوي عشان الشاشة ممكن لسا بترسمهم */
        private val hold = java.util.ArrayDeque<Frame>()
    }

    @Synchronized private fun finish(r: Run) { if (run === r) { playing = false; r.end(); run = null; tl?.let { pos = it.dur } } }
}
