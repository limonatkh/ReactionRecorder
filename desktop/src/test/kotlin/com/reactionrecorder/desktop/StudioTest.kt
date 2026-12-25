package com.reactionrecorder.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.reactionrecorder.PodShot
import com.reactionrecorder.studio.Editor
import com.reactionrecorder.studio.FPS
import com.reactionrecorder.studio.Ff
import com.reactionrecorder.studio.Timeline
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * مونتاج اللابتوب على جلسة مصنوعة: كمرتين (حمرا وزرقا)، سطوعهم بيزيد كل ثانية (فبنعرف الوقت من الصورة)،
 * وساعة كل جوال مختلفة عن اللابتوب. الشخصين بيحكوا بالتناوب.
 */
class StudioTest {
    /** شغل الشاشة كله على خيط الاختبار، زي البرنامج (خيط الواجهة واحد). بدونه في احتمال تعليق وقت الرسم */
    private class OneThread : kotlinx.coroutines.CoroutineDispatcher() {
        private val q = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { q += block }
        fun drain() { while (true) (q.poll() ?: return).run() }
    }

    private val start = 5_000_000_000_000L
    private val dur = 24.0
    private fun turn(p: Int, t: Double) = if (p == 0) t < 8 || t in 16.0..20.0 else t in 8.2..15.8 || t > 20.2

    /** late = الفيديو بلّش قبل الجلسة بكم ثانية (سالب = بلّش بعدها) */
    private fun device(dir: File, id: String, p: Int, red: Boolean, theta: Long, before: Double): JSONObject {
        val d = File(dir, id).also { it.mkdirs() }
        val vid = dur + 1.0 + before
        val c = if (red) "r='60+6*floor(T)':g=20:b=20" else "r=20:g=20:b='60+6*floor(T)'"
        val e = Ff.run(listOf("-y", "-f", "lavfi", "-i", "color=c=black:s=32x18:r=30:d=$vid", "-vf", "format=rgb24,geq=$c,scale=320:180:flags=neighbor:out_color_matrix=bt709,format=yuv420p", "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-c:v", "libx264", "-preset", "ultrafast", "-qp", "8", "-g", "30", "-bf", "0", File(d, "video.mp4").path))
        assertEquals("", e)
        val rate = 44100; val n = ((dur + 1) * rate).toInt(); val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
        // "كلام": نغمة بتهتز (مقاطع) لما يكون دوره، وغير هيك شوية هوا
        val rnd = java.util.Random(p + 1L)
        for (i in 0 until n) {
            val t = i.toDouble() / rate; val syl = 0.55 + 0.45 * sin(2 * PI * 4 * t)
            val v = if (turn(p, t)) syl * (0.25 * sin(2 * PI * (120 + 40 * p) * t) + 0.12 * sin(2 * PI * (480 + 90 * p) * t)) else rnd.nextGaussian() * 0.0008
            b.putShort((v * 32767).toInt().toShort())
        }
        File(d, "audio.wav").writeBytes(b.array())
        val boot = start + theta
        File(d, "meta.json").writeText(JSONObject().put("v", 1).put("session", dir.name).put("dev", id).put("role", "both").put("name", id)
            .put("audio", JSONObject().put("file", "audio.wav").put("rate", rate).put("frames", n).put("f0", 0).put("t0", boot).put("f1", n).put("t1", boot + n * 1_000_000_000L / rate).put("tsOk", true).put("fallbackStart", boot))
            .put("video", JSONObject().put("file", "video.mp4").put("startBoot", boot - (before * 1e9).toLong()).put("first", boot - (before * 1e9).toLong()).put("w", 320).put("h", 180).put("flips", JSONArray())).toString())
        return JSONObject().put("id", id).put("name", id).put("role", "both").put("started", true).put("stopped", true).put("uploaded", true).put("vlat", 0)
            .put("samples", JSONArray().put(JSONArray().put(start).put(theta).put(1_000_000L)).put(JSONArray().put(start + 20_000_000_000L).put(theta).put(1_000_000L)))
    }

    private fun session(id: String, before1: Double = 2.0): File {
        val dir = File(SessionStore.root, id); dir.deleteRecursively(); dir.mkdirs()
        val devs = JSONArray().put(device(dir, "camA", 0, true, 7_000_000_000_000L, 1.0)).put(device(dir, "camB", 1, false, -3_000_000_000_000L, before1))
        val people = JSONArray().put(JSONObject().put("n", "أحمد").put("c", "camA").put("m", "camA")).put(JSONObject().put("n", "سامي").put("c", "camB").put("m", "camB"))
        File(dir, "session.json").writeText(JSONObject().put("id", id).put("wall", 1_790_000_000_000L).put("kind", "podcast").put("start", start).put("end", start + (dur * 1e9).toLong()).put("ended", true)
            .put("devices", devs).put("extra", JSONObject().put("people", people).put("wides", JSONArray()).toString()).toString())
        return dir
    }

    /** متوسط (أحمر، أزرق) لإطار بمستطيل من الناتج */
    private fun colors(f: File, vararg ns: Long, x: String = "iw/2-20", w: Int = 40): List<Pair<Int, Int>> = ns.map { n ->
        val p = Ff.start(listOf("-ss", String.format(java.util.Locale.US, "%.4f", (n + 0.1) / FPS), "-i", f.path, "-frames:v", "1", "-vf", "crop=$w:40:$x:ih/2-20,scale=1:1:flags=area,format=rgb24", "-f", "rawvideo", "pipe:1"))
        val b = p.inputStream.use { it.readNBytes(3) }; (b[0].toInt() and 255) to (b[2].toInt() and 255)
    }

    @Test
    fun editsAndExports() {
        assumeTrue(Ff.exe != null, "ffmpeg")
        val dir = session("ptest1"); val e = Editor(Studio.ctx, "ptest1")
        assertNull(e.load({}, { false }))
        try {
            // المونتاج التلقائي: بيفتح بالكل، وكل واحد بيظهر وهو بيحكي
            assertEquals(PodShot.MULTI, e.p.shots.first().type)
            assertEquals(1, e.shotAt(12.0)!!.main); assertEquals(PodShot.FULL, e.shotAt(12.0)!!.type)
            assertTrue(File(dir, "proj/episode.json").exists())
            // القطع ورا بعض بدون فراغ
            fun solid(t: Timeline) { assertEquals(0L, t.pieces.first().n0); assertEquals(t.frames, t.pieces.last().n1); assertTrue(t.pieces.zipWithNext().all { it.first.n1 == it.second.n0 }) }
            solid(e.tl)
            // تعديل، قص، تراجع، إعادة، ترجيع
            val full = e.tl.dur
            e.show(10.0, 12.0, 0); assertEquals(0, e.shotAt(11.0)!!.main); assertTrue(e.shotAt(11.0)!!.locked)
            e.cut(4.0, 6.0); assertEquals(full - 2, e.tl.dur, 0.001); solid(e.tl)
            e.undo(); assertEquals(full, e.tl.dur, 0.001); e.redo(); assertEquals(full - 2, e.tl.dur, 0.001)
            e.cut(18.0, 19.0); e.restore(18.0, 18.5); assertEquals(full - 2.5, e.tl.dur, 0.001)
            assertNotNull(e.cutAt(18.7)); assertNull(e.cutAt(18.2))
            // انفتحت من جديد: نفس التعديلات
            val again = Editor(Studio.ctx, "ptest1"); assertNull(again.load({}, { false })); assertEquals(e.tl.dur, again.tl.dur, 0.001); assertEquals(0, again.shotAt(11.0)!!.main); again.close()

            val out = File(dir, "out.mp4"); val ex = e.exporter(360, out)
            assertNull(ex.run(), "export")
            assertEquals(e.tl.dur, Ff.duration(out), 0.06)
            assertTrue(Studio.ctx.cacheDir.listFiles()!!.none { it.name.startsWith("export_") })
            // الصورة: الكاميرا الصح، بالوقت الصح (السطوع = ثانية الملف)
            for (t in listOf(2.5, 7.5, 10.5, 13.5, 17.5, 22.5)) {
                val sh = e.shotAt(t)!!; if (sh.type != PodShot.FULL) continue
                val n = Math.round(e.tl.map.toOut(t)!! * FPS); val (r, b) = colors(out, n)[0]
                val sec = if (sh.main == 0) t + 1.0 else t + 2.0; val want = 60 + 6 * sec.toInt()
                val got = if (sh.main == 0) r else b
                assertTrue(abs(got - want) <= 3 && (if (sh.main == 0) b else r) < 60, "t=$t cam=${sh.main} rgb=$r,$b want=$want")
            }
            // الصوت: عند 11 بيحكي سامي، والقص ما خرّب التزامن
            val lv = level(out, e.tl.map.toOut(12.0)!!); assertTrue(lv > -35, "audio $lv")
        } finally { e.close() }
    }

    private fun level(f: File, at: Double): Double {
        val p = Ff.start(listOf("-ss", String.format(java.util.Locale.US, "%.3f", at), "-t", "1", "-i", f.path, "-ac", "1", "-f", "s16le", "pipe:1"))
        val b = ByteBuffer.wrap(p.inputStream.use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var s = 0.0; for (i in 0 until b.limit()) s += b[i].toDouble() * b[i]
        return 10 * Math.log10(s / b.limit() / (32768.0 * 32768) + 1e-12)
    }

    /** كمرة بلّشت متأخرة 6 ثواني: لحد ما تيجي صورتها بتظهر الكمرة الثانية، مش شاشة سودا */
    @Test
    fun lateCamera() {
        assumeTrue(Ff.exe != null, "ffmpeg")
        session("ptest2", before1 = -6.0); val e = Editor(Studio.ctx, "ptest2")
        assertNull(e.load({}, { false }))
        try {
            e.restore(0.0, dur); e.show(0.5, 2.0, 1); e.show(12.0, 14.0, 1)
            fun cam(t: Double) = e.tl.pieces[e.tl.pieceAt(Math.round(e.tl.map.toOut(t)!! * FPS))].look.cells.single().cam
            assertEquals("p0", cam(1.0)); assertEquals("p1", cam(13.0))
        } finally { e.close() }
    }

    /** الشاشة بتنرسم (صورة للمعاينة: build/studio.png) */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun screen() {
        assumeTrue(Ff.exe != null, "ffmpeg")
        session("ptest3"); val e = Editor(Studio.ctx, "ptest3")
        assertNull(e.load({}, { false }))
        try {
            e.cut(18.0, 19.5); Studio.editor.value = e; Studio.sel.value = 8.3 to 15.8
            var w = 0; while (e.player.frame == null && w++ < 400) Thread.sleep(20)
            assertNotNull(e.player.frame)
            val ui = OneThread(); val scene = ImageComposeScene(1350, 690, coroutineContext = ui) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel)) { Column(Modifier.fillMaxSize().background(Bg).padding(12.dp)) { EditorScreen("ptest3") } }
                }
            }
            var img = scene.render(0); for (i in 1..20) { Thread.sleep(60); ui.drain(); img = scene.render(i * 16_000_000L) }
            File("build/studio.png").writeBytes(img.encodeToData()!!.bytes); scene.close()
        } finally { Studio.editor.value = null; Studio.sel.value = null; e.close() }
    }

    /**
     * الشغل كله من الشاشة بالماوس: فتح، تحديد لقطة، قص، تراجع، سحب، تشغيل، تصدير.
     * لجلسة حقيقية (نسخة!): RR_TRY=مجلد الجلسة. الصور: build/ui/edit-*.png
     */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun wholeEditByMouse() {
        assumeTrue(Ff.exe != null, "ffmpeg")
        val real = System.getenv("RR_TRY")?.let { File(it) }; val sid = real?.name ?: "ptest4"
        if (real == null) session(sid) else File(SessionStore.root, sid).let { it.deleteRecursively(); real.copyRecursively(it) }
        val out = File("build/test-data/out"); out.deleteRecursively(); Settings.put("exportDir", out.absolutePath); Settings.put("exportH", 720)
        // شاشة بدون نافذة، وبنعرف منها مكان كل زر
        val owners = ArrayList<androidx.compose.ui.semantics.SemanticsOwner>()
        val platform = object : androidx.compose.ui.platform.PlatformContext by androidx.compose.ui.platform.PlatformContext.Empty {
            override val semanticsOwnerListener = object : androidx.compose.ui.platform.PlatformContext.SemanticsOwnerListener {
                override fun onSemanticsOwnerAppended(semanticsOwner: androidx.compose.ui.semantics.SemanticsOwner) { owners += semanticsOwner }
                override fun onSemanticsOwnerRemoved(semanticsOwner: androidx.compose.ui.semantics.SemanticsOwner) { owners -= semanticsOwner }
                override fun onSemanticsChange(semanticsOwner: androidx.compose.ui.semantics.SemanticsOwner) {}
                override fun onLayoutChange(semanticsOwner: androidx.compose.ui.semantics.SemanticsOwner, semanticsNodeId: Int) {}
            }
        }
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(1350, 690)
        val ui = OneThread()
        val scene = androidx.compose.ui.scene.CanvasLayersComposeScene(size = androidx.compose.ui.unit.IntSize(1350, 690), coroutineContext = ui, composeSceneContext = object : androidx.compose.ui.scene.ComposeSceneContext { override val platformContext = platform })
        fun draw(ns: Long) { ui.drain(); scene.render(surface.canvas.asComposeCanvas(), ns); ui.drain() }
        scene.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel)) { EditorScreen(sid) }
            }
        }
        var t = 0L
        fun pump(ms: Int) { repeat(ms / 20) { Thread.sleep(20); t += 20_000_000; draw(t) } }
        fun until(what: String, sec: Int = 60, f: () -> Boolean) { val e = System.nanoTime() + sec * 1_000_000_000L; while (!f()) { assertTrue(System.nanoTime() < e, "ما صار: $what"); pump(100) } }
        fun shot(n: String) { pump(400); File("build/ui").mkdirs(); File("build/ui/edit-$n.png").writeBytes(surface.makeImageSnapshot().encodeToData()!!.bytes) }
        fun nodes(): List<androidx.compose.ui.semantics.SemanticsNode> { val l = ArrayList<androidx.compose.ui.semantics.SemanticsNode>(); fun go(n: androidx.compose.ui.semantics.SemanticsNode) { l += n; n.children.forEach(::go) }; owners.forEach { go(it.unmergedRootSemanticsNode) }; return l }
        fun find(x: String) = nodes().filter { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.any { it.text == x } == true && n.boundsInRoot.width > 0 }
        fun ev(k: androidx.compose.ui.input.pointer.PointerEventType, x: Float, y: Float) { scene.sendPointerEvent(k, androidx.compose.ui.geometry.Offset(x, y)); t += 20_000_000; draw(t) }
        fun press(x: Float, y: Float, x2: Float = x) {
            ev(androidx.compose.ui.input.pointer.PointerEventType.Move, x, y); ev(androidx.compose.ui.input.pointer.PointerEventType.Press, x, y)
            if (x2 != x) for (i in 1..8) ev(androidx.compose.ui.input.pointer.PointerEventType.Move, x + (x2 - x) * i / 8, y)
            ev(androidx.compose.ui.input.pointer.PointerEventType.Release, x2, y); pump(200)
        }
        fun click(x: String) { val n = find(x); assertTrue(n.isNotEmpty(), "ما في زر: $x"); val b = n.first().boundsInRoot; press(b.center.x, b.center.y) }
        try {
            Studio.open(sid); pump(300); shot("0-load")
            until("انفتحت") { Studio.editor.value != null }
            val e = Studio.editor.value!!; until("أول صورة") { e.player.frame != null }; shot("1-open")
            val total = e.d.duration; val n0 = PodShotCuts(e)
            // خط الزمن: عرضه كل الشاشة ناقص الهوامش (14 + 8)، واللقطات بأول سطر
            val y = find("كله").first().boundsInRoot.top - 60f; val w = 1350f - 44f; fun x(s: Double) = 22f + (s / total * w).toFloat()
            val s1 = e.p.shots.maxByOrNull { it.end - it.start }!!; press(x((s1.start + s1.end) / 2), y)
            val sel = assertNotNull(Studio.sel.value); assertTrue(abs(sel.first - s1.start) < 0.3 && abs(sel.second - s1.end) < 0.3, "$sel ${s1.start}-${s1.end}"); shot("2-shot")
            click("قصّ هالجزء"); until("انقص") { PodShotCuts(e) == n0 + 1 }; shot("3-cut")
            click("تراجع"); until("رجع") { PodShotCuts(e) == n0 }
            press(x(total * 0.3), y, x(total * 0.5)); val dr = assertNotNull(Studio.sel.value); assertTrue(abs(dr.first - total * 0.3) < 0.6 && abs(dr.second - total * 0.5) < 0.6, "$dr"); shot("4-drag")
            click("الكل مع بعض"); until("الكل") { e.shotAt(total * 0.4)?.type == PodShot.MULTI }; shot("5-all")
            Studio.run { it.go(0.0) }; pump(500); click("شغّل"); until("شغّال", 20) { e.player.playing && e.player.pos > 2 }; shot("6-play"); click("وقّف"); until("وقف") { !e.player.playing }
            click("صدّر الفيديو"); shot("7-export"); click("ابدأ التصدير"); until("بلّش التصدير") { Studio.export.value != null }; shot("8-running")
            until("خلص التصدير", 300) { Studio.export.value!!.done.value }; assertEquals("", Studio.export.value!!.error.value); shot("9-done")
            val f = out.listFiles()!!.single(); assertTrue(abs(Ff.duration(f) - e.tl.dur) < 0.1, "${Ff.duration(f)} ${e.tl.dur}")
        } finally { Studio.close(); pump(300); scene.close(); Studio.export.value = null; Studio.sel.value = null }
    }
    private fun PodShotCuts(e: Editor) = com.reactionrecorder.PodStudio.liveCuts(e.p).count { it.kind == "manual" }
}
