package com.reactionrecorder.studio

import android.content.Context
import com.reactionrecorder.*
import org.json.JSONObject
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

const val FPS = 30

/** كاميرا وصل فيديوها: وين صورتها على زمن الجلسة */
class Cam(val key: String, val dev: String, val name: String, val file: File, private val time: SessionClock.SatVideoTime, firstMs: Double) {
    private val inf = Ff.info(file)
    val w = inf.w
    val h = inf.h
    val lo = max(0.0, firstMs)
    val hi = inf.duration * 1000
    /** بيقدر كرت الشاشة يفكّه مباشرة */
    val gpuOk = inf.codec == "h264" && inf.rotation % 360 == 0
    fun ms(t: Double): Double = time.fileMs((t * 1e9).toLong())
    private fun at(ms: Double): Double { var t = (ms - ms(0.0)) / 1000; repeat(3) { t += (ms - ms(t)) / 1000 }; return t }
    /** أول وآخر لحظة فيها صورة (ثواني الجلسة) */
    val from = at(lo)
    val to = at(hi)
    /** أول وآخر ثانيتين ونص بنثبّت الصورة بدل ما نقلب (زي الجوال) */
    fun has(t: Double) = hi > 200 && t > from - HOLD && t < to + HOLD

    companion object { const val HOLD = 2.5 }
}

/** مستطيل بالشاشة: كاميرا (أو بطاقة اسم إذا cam=null)، والجزء المقصوص من صورتها. fit = كاملة على خلفية مموّهة */
data class Cell(val cam: String?, val name: String, val x: Int, val y: Int, val w: Int, val h: Int, val crop: List<Int>, val fit: Boolean)
data class Layout(val cells: List<Cell>, val bg: Int, val radius: Int)

/** قطعة متصلة من الفيديو الناتج بشكل واحد: الإطارات [n0,n1)، وبتبلش عند a من الجلسة وعند o من الناتج */
class Piece(val a: Double, val o: Double, val len: Double, val n0: Long, val n1: Long, val look: Layout) {
    fun session(n: Long): Double = a + (n.toDouble() / FPS - o)
}

/**
 * المونتاج جاهز للرسم: نفس قرارات الجوال (PodStudio.buildJob) مقسومة لقطع بيرسمها ffmpeg.
 * المعاينة والتصدير من نفس المكان؛ الفرق بس الدقة.
 */
class Timeline(private val ctx: Context, val d: PodStudio.Data, val p: PodProject, val outH0: Int, val vertical: Boolean = p.st.orient == "v") {
    val job = PodStudio.buildJob(ctx, d, p, vertical, preview = false)
    private val base = outH0
    val outW = if (vertical) base else base * 16 / 9 / 2 * 2
    val outH = if (vertical) base * 16 / 9 / 2 * 2 else base
    val cams: Map<String, Cam> = camsOf(ctx, d)
    val map = PodEngine.TimeMap(job.segs)
    val dur = map.outDur
    val frames: Long = (dur * FPS).roundToLong()
    val pieces: List<Piece> = build()

    fun pieceAt(n: Long): Int {
        var lo = 0; var hi = pieces.size - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (pieces[m].n0 <= n) lo = m else hi = m - 1 }
        return lo
    }

    private fun build(): List<Piece> {
        class Raw(val a: Double, var b: Double, val look: Layout)
        val out = ArrayList<Piece>()
        val shots = job.shots.sortedBy { it.start }
        var o = 0.0
        for (sg in job.segs) {
            val raw = ArrayList<Raw>()
            var t = sg[0]
            while (t < sg[1] - 1e-6) {
                val i = shots.indexOfLast { it.start <= t + 1e-6 }.coerceAtLeast(0)
                val sh = shots.getOrNull(i)
                // لحد اللقطة الجاي، أو لحد ما كاميرا تبلش/تخلص
                var e = min(sg[1], shots.getOrNull(i + 1)?.start?.takeIf { it > t + 1e-6 } ?: sg[1])
                for (c in cams.values) for (x in doubleArrayOf(c.from - Cam.HOLD, c.to + Cam.HOLD)) if (x > t + 0.02 && x < e - 0.02) e = x
                val look = if (sh == null) Layout(emptyList(), BLACK, 0) else lookOf(sh, (t + e) / 2)
                val l = raw.lastOrNull()
                if (l != null && l.look == look) l.b = e else raw += Raw(t, e, look)
                t = e
            }
            for (r in raw) {
                // قطعة طويلة: كل دقيقة بنرجع نظبط الساعة
                val k = max(1, Math.ceil((r.b - r.a) / 60.0).toInt()); val step = (r.b - r.a) / k
                for (j in 0 until k) {
                    val a = r.a + j * step; val oo = o + (a - sg[0])
                    val n0 = (oo * FPS).roundToLong(); val n1 = ((oo + step) * FPS).roundToLong()
                    if (n1 > n0) out += Piece(a, oo, step, n0, n1, r.look)
                }
            }
            o += sg[1] - sg[0]
        }
        return out
    }

    // ───────── شكل الشاشة: نفس حساب PodcastRenderer (الكادر الثابت) ─────────

    private fun even(v: Float) = (v / 2f).roundToInt() * 2

    private fun lookOf(sh: PodShot, t: Double): Layout {
        val W = outW.toFloat(); val H = outH.toFloat()
        if (sh.type == PodShot.FULL || sh.type == PodShot.PIP || sh.type == PodShot.WIDE) {
            val key = (if (sh.type == PodShot.WIDE) "w" else "p") + sh.main
            val c = cams[key]?.takeIf { it.has(t) }
                ?: if (job.fill == "other") others(key).firstOrNull { it.has(t) } else if (job.fill == "freeze") cams[key] else null
            return Layout(listOf(cell(c, nameOf(key), 0f, 0f, W, H, false, if (sh.tag == "zoom") 1.3f else 1f)), BLACK, 0)
        }
        val people = d.setup.people
        val who0 = (if (sh.others.isNotEmpty()) sh.others else intArrayOf(sh.main)).toList()
        var who = who0.filter { people.getOrNull(it)?.camDev?.isNotEmpty() == true }.distinctBy { people[it].camDev }.ifEmpty { who0 }.sorted()
        val all = people.indices.filter { people[it].camDev.isNotEmpty() }.distinctBy { people[it].camDev }
        val crowd = all.any { "p$it" in job.crowd || (job.count["p$it"] ?: 0) >= 2 }
        val tp = job.tpl
        val byPeople = tp.follow && (crowd || tp.multi == "people")
        if (byPeople && crowd) who = all
        val boxes = byPeople || tp.multi == "boxes"
        val pad = if (boxes) H * 0.03f else 0f
        val gap = if (boxes) H * 0.02f else if (tp.gap <= 0f) 0f else max(1f, H * tp.gap)
        val g = max(gap, min(W - 2 * pad, H - 2 * pad) * 0.015f)
        val cells = if (tp.multiMain && who.size >= 3) SplitLayout.mainPlus(who.size - 1, pad, pad, W - 2 * pad, H - 2 * pad, g)
            else SplitLayout.equal(who.size, pad, pad, W - 2 * pad, H - 2 * pad, g, tp.splitDir)
        return Layout(cells.mapIndexed { i, c ->
            val key = "p${who[i]}"
            cell(cams[key]?.takeIf { it.has(t) || job.fill == "freeze" }, nameOf(key), c[0], c[1], c[2], c[3], true, 1f)
        }, if (boxes) tp.bgColor else tp.gapColor, if (boxes) (H * tp.boxRadius).roundToInt() else 0)
    }

    private fun others(except: String): List<Cam> = cams.values.filter { it.key != except }.sortedBy { if (it.key[0] == 'w') 0 else 1 }

    private fun nameOf(key: String): String = if (key[0] == 'p') d.setup.people.getOrNull(key.drop(1).toInt())?.name ?: "" else "العامة"

    private fun cell(c: Cam?, name: String, x: Float, y: Float, w: Float, h: Float, split: Boolean, zoom: Float): Cell {
        val X = even(x); val Y = even(y); val CW = max(2, even(w)); val CH = max(2, even(h))
        if (c == null || c.w <= 0) return Cell(null, name, X, Y, CW, CH, emptyList(), false)
        val dm = SrcGeo.dims(c.w, c.h, d.setup.srcRot[c.key] ?: 0, d.setup.srcCrop[c.key])
        val sa = dm[0].toFloat() / dm[1]; val da = CW.toFloat() / CH
        val ratio = if (sa > da) sa / da else da / sa
        val fm = d.setup.srcFill[c.key] ?: "auto"
        val fit = when {
            split || fm == "zoom" -> false
            fm == "blur" || fm == "color" || fm == "image" -> ratio > 1.02f
            else -> job.frame == "fit" || (job.frame == "smart" && ratio > 1.3f)
        }
        if (fit) return Cell(c.key, name, X, Y, CW, CH, emptyList(), true)
        var kw = 1f; var kh = 1f
        if (sa > da) kw = da / sa else kh = sa / da
        val z = min(zoom, max(1f, PodEngine.zoomLimit((kw * dm[0]).toDouble(), CW.toDouble(), zoom)))
        kw /= z; kh /= z
        val cx = (0.5f + (d.setup.panX[c.key] ?: 0f).coerceIn(-1f, 1f) * 0.5f).coerceIn(kw / 2, 1 - kw / 2)
        val cy = (0.5f + (d.setup.panY[c.key] ?: 0f).coerceIn(-1f, 1f) * 0.5f).coerceIn(kh / 2, 1 - kh / 2)
        val pw = min(dm[0] / 2 * 2, max(2, even(kw * dm[0]))); val ph = min(dm[1] / 2 * 2, max(2, even(kh * dm[1])))
        val px = (even((cx - kw / 2) * dm[0])).coerceIn(0, dm[0] / 2 * 2 - pw); val py = (even((cy - kh / 2) * dm[1])).coerceIn(0, dm[1] / 2 * 2 - ph)
        return Cell(c.key, name, X, Y, CW, CH, listOf(pw, ph, px, py), false)
    }

    // ───────── أوامر ffmpeg ─────────

    private fun f(v: Double) = String.format(Locale.US, "%.4f", v)
    private fun hex(c: Int) = String.format("0x%06X", c and 0xFFFFFF)

    /**
     * مدخلات ورسم الإطارات [n0,n1) من قطعة؛ الناتج اسمه [v].
     * @param back رجوع إضافي بالثواني إذا آخر الملف ما فيه صورة (بعد فشل أول محاولة)
     * @param gpu فك وتصغير على كرت الشاشة (للقطع البسيطة: gpuFit)؛ keep = الناتج بيضل عليه للضغط مباشرة
     */
    fun graph(pc: Piece, n0: Long, n1: Long, back: Double = 0.0, gpu: Boolean = false, keep: Boolean = false): List<String> {
        val inp = ArrayList<String>(); val fc = StringBuilder()
        var k = 0
        val secs = (n1 - n0).toDouble() / FPS
        for ((i, c) in pc.look.cells.withIndex()) {
            val cam = c.cam?.let { cams[it] }
            if (cam == null) {
                inp += listOf("-i", card(c).path)
                fc.append("[$k:v]scale=out_color_matrix=bt709,format=yuv420p,fps=$FPS,tpad=stop=-1:stop_mode=clone,setsar=1[l$i];")
            } else {
                val ms = cam.ms(pc.session(n0))
                val at = ms.coerceIn(cam.lo, max(cam.lo, cam.hi - 120 - back * 1000)) / 1000
                val wait = ((cam.lo - ms) / 1000).coerceAtLeast(0.0)
                if (gpu) {
                    // async_depth 1 ضروري: بدونها الفك بيرجّع الصورة متأخرة ٣ إطارات عن وقتها
                    inp += listOf("-hwaccel", "qsv", "-hwaccel_output_format", "qsv", "-async_depth", "1", "-c:v", "h264_qsv")
                }
                inp += listOf("-seek_timestamp", "1", "-ss", f(at), "-t", f(secs + 0.5), "-i", cam.file.path)
                fc.append("[$k:v]")
                if (wait > 0.01) fc.append("setpts=PTS+${f(wait)}/TB,")
                fc.append("fps=$FPS:start_time=0,")
                if (gpu) {
                    val full = pc.look.cells.size == 1 && c.w == outW && c.h == outH
                    val down = if (keep && full && !c.fit) "" else ",hwdownload,format=nv12,format=yuv420p,setsar=1"
                    if (c.fit) {
                        val sa = cam.w.toFloat() / cam.h; val da = c.w.toFloat() / c.h
                        val fw = if (sa > da) c.w else even(c.h * sa); val fh = if (sa > da) even(c.w / sa) else c.h
                        val sw = max(16, c.w / 32 * 2); val shh = max(16, c.h / 32 * 2)
                        fc.append("vpp_qsv=w=$fw:h=$fh$down,split[b$i][s$i];[b$i]scale=$sw:$shh:force_original_aspect_ratio=increase,crop=$sw:$shh,boxblur=2:2,scale=${c.w}:${c.h}:flags=bilinear,setsar=1[bb$i];[bb$i][s$i]overlay=${(c.w - fw) / 2}:${(c.h - fh) / 2}:format=yuv420[l$i];")
                    } else fc.append("vpp_qsv=cw=${c.crop[0]}:ch=${c.crop[1]}:cx=${c.crop[2]}:cy=${c.crop[3]}:w=${c.w}:h=${c.h}$down[l$i];")
                    k++; continue
                }
                fc.append("tpad=stop=-1:stop_mode=clone,")
                when ((((d.setup.srcRot[cam.key] ?: 0) % 360) + 360) % 360) { 90 -> fc.append("transpose=1,"); 180 -> fc.append("hflip,vflip,"); 270 -> fc.append("transpose=2,") }
                d.setup.srcCrop[cam.key]?.let { r -> fc.append("crop=iw*${f(r[2].toDouble())}:ih*${f(r[3].toDouble())}:iw*${f(r[0].toDouble())}:ih*${f(r[1].toDouble())},") }
                if (c.fit) {
                    val dm = SrcGeo.dims(cam.w, cam.h, d.setup.srcRot[cam.key] ?: 0, d.setup.srcCrop[cam.key])
                    val sa = dm[0].toFloat() / dm[1]; val da = c.w.toFloat() / c.h
                    val fw = if (sa > da) c.w else even(c.h * sa); val fh = if (sa > da) even(c.w / sa) else c.h
                    val color = d.setup.srcFill[cam.key].let { if (it == null || it == "auto") job.tpl.fitBg else it } == "color"
                    fc.append("split[b$i][s$i];")
                    val sw = max(16, c.w / 32 * 2); val shh = max(16, c.h / 32 * 2)
                    if (color) fc.append("[b$i]scale=${c.w}:${c.h},drawbox=c=${hex(job.tpl.bgColor)}:t=fill[bb$i];")
                    else fc.append("[b$i]scale=$sw:$shh:force_original_aspect_ratio=increase,crop=$sw:$shh,boxblur=2:2,scale=${c.w}:${c.h}:flags=bicubic,setsar=1[bb$i];")
                    fc.append("[s$i]scale=$fw:$fh:flags=bicubic,setsar=1[ss$i];[bb$i][ss$i]overlay=${(c.w - fw) / 2}:${(c.h - fh) / 2}[l$i];")
                } else {
                    val r = c.crop
                    fc.append("crop=${r[0]}:${r[1]}:${r[2]}:${r[3]},scale=${c.w}:${c.h}:flags=bicubic,setsar=1[l$i];")
                }
            }
            k++
        }
        val one = pc.look.cells.singleOrNull()
        if (one != null && one.w == outW && one.h == outH) fc.append(if (gpu && keep && !one.fit) "[l0]null[v]" else "[l0]format=yuv420p[v]")
        else {
            fc.append("color=c=${hex(pc.look.bg)}:s=${outW}x$outH:r=$FPS[c0]")
            for ((i, c) in pc.look.cells.withIndex()) fc.append(";[c$i][l$i]overlay=${c.x}:${c.y}[c${i + 1}]")
            val n = pc.look.cells.size
            if (pc.look.radius > 0 && n > 0) {
                inp += listOf("-i", mask(pc.look).path)
                fc.append(";[$k:v]scale=out_color_matrix=bt709,format=yuva420p[m];[c$n][m]overlay=0:0:eof_action=repeat,format=yuv420p[v]")
            } else fc.append(";[c$n]format=yuv420p[v]")
        }
        return inp + listOf("-filter_complex", fc.toString().trimEnd(';'))
    }

    /** القطعة بتنرسم على كرت الشاشة؟ (بدون تدوير/قص يدوي، ومش على طرف الملف) */
    fun gpuFit(pc: Piece, n0: Long, n1: Long): Boolean = pc.look.cells.isNotEmpty() && pc.look.cells.all { c ->
        val cam = c.cam?.let { cams[it] } ?: return false
        cam.gpuOk && (d.setup.srcRot[cam.key] ?: 0) % 360 == 0 && d.setup.srcCrop[cam.key] == null && cam.ms(pc.session(n1)) < cam.hi - 300 &&
            !(c.fit && (d.setup.srcFill[cam.key] == "color" || job.tpl.fitBg == "color"))
    }

    /** الناتج بيضل على كرت الشاشة (لقطة كاملة بدون خلفية) */
    fun gpuKeep(pc: Piece) = pc.look.cells.singleOrNull()?.let { !it.fit && it.w == outW && it.h == outH } == true

    /** زوايا دائرية: صورة بلون الخلفية، مفرّغة مكان المربعات */
    private fun mask(l: Layout): File = png("mask" + Integer.toHexString(("$outW$outH" + l.cells.map { listOf(it.x, it.y, it.w, it.h) } + l.bg + l.radius).hashCode()), outW, outH) { g ->
        g.color = Color(l.bg or (0xFF shl 24), true); g.fillRect(0, 0, outW, outH)
        g.composite = java.awt.AlphaComposite.Clear
        for (c in l.cells) g.fill(RoundRectangle2D.Float(c.x.toFloat(), c.y.toFloat(), c.w.toFloat(), c.h.toFloat(), l.radius * 2f, l.radius * 2f))
    }

    /** بطاقة اسم: الكاميرا ما وصل منها صورة بهاللحظة */
    private fun card(c: Cell): File = png("card" + Integer.toHexString("${c.name}${c.w}x${c.h}".hashCode()), c.w, c.h) { g ->
        g.color = Color(0x1B1D24); g.fillRect(0, 0, c.w, c.h)
        g.color = Color(0xECEEF2); g.font = Font("Segoe UI", Font.BOLD, max(14, (min(c.w, c.h) * 0.12f).roundToInt()))
        val fm = g.fontMetrics
        g.drawString(c.name, (c.w - fm.stringWidth(c.name)) / 2, (c.h - fm.height) / 2 + fm.ascent)
    }

    private fun png(name: String, w: Int, h: Int, draw: (java.awt.Graphics2D) -> Unit): File {
        val f = File(ctx.cacheDir, "$name.png")
        if (f.length() > 0) return f
        val im = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB); val g = im.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); draw(g); g.dispose()
        javax.imageio.ImageIO.write(im, "png", f)
        return f
    }

    companion object {
        const val BLACK = 0xFF000000.toInt()

        fun camsOf(ctx: Context, d: PodStudio.Data): Map<String, Cam> {
            val out = LinkedHashMap<String, Cam>()
            fun add(key: String, dev: String, name: String) {
                val dv = d.s.devices[dev] ?: return
                val dir = SessionStore.devDir(ctx, d.s.id, dev)
                val vf = File(dir, "video.mp4"); val mf = File(dir, "meta.json")
                if (!vf.exists() || !mf.exists()) return
                try {
                    val v = JSONObject(mf.readText()).optJSONObject("video") ?: return
                    val sb = v.optLong("startBoot"); val first = v.optLong("first", 0L)
                    out[key] = Cam(key, dev, name, vf, SessionClock.SatVideoTime(d.s, dv, sb), if (first > 0) (first - sb) / 1e6 else 0.0)
                } catch (_: Throwable) {}
            }
            for ((i, p) in d.setup.people.withIndex()) if (p.camDev.isNotEmpty() && i !in d.absent) add("p$i", p.camDev, p.name)
            for ((i, w) in d.setup.wides.withIndex()) add("w$i", w, "العامة")
            return out.filterValues { it.w > 0 && it.hi > 200 }
        }
    }
}
