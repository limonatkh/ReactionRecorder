package com.reactionrecorder.studio

import android.content.Context
import com.reactionrecorder.*
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** محرّر جلسة على اللابتوب: نفس مشروع الجوال (proj/episode.json) ونفس القواعد، وهون بس الأوامر */
class Editor(val ctx: Context, val sid: String) {
    lateinit var d: PodStudio.Data; private set
    lateinit var p: PodProject; private set
    /** مونتاج المعاينة (دقة خفيفة) */
    lateinit var tl: Timeline; private set
    @Volatile var rev = 0; private set
    val player = Player(ctx)
    private val undo = UndoStack()
    val canUndo get() = undo.canUndo()
    val canRedo get() = undo.canRedo()

    /** @return null = تمام، وإلا سبب الفشل */
    fun load(progress: (Float) -> Unit, cancelled: () -> Boolean): String? {
        if (Ff.exe == null) return "أداة الفيديو (ffmpeg) مش موجودة جنب البرنامج"
        d = PodStudio.load(ctx, sid, progress, cancelled) ?: return if (cancelled()) "" else "ما قدرت أفتح الجلسة"
        if (d.setup.people.isEmpty()) return "ما في أشخاص بهالجلسة"
        p = ProjectStore.episode(ctx, sid) ?: PodStudio.newEpisode(d).also { ProjectStore.save(ctx, sid, it) }
        tl = Timeline(ctx, d, p, PREVIEW)
        if (tl.cams.isEmpty()) return "ما وصل ولا فيديو لهالجلسة"
        player.load(tl, 0.0)
        return null
    }

    /** أي تعديل: بينحفظ للتراجع، وبينكتب، والمعاينة بتضل على نفس اللحظة من التسجيل */
    @Synchronized fun edit(f: (PodProject) -> Unit) {
        val before = p.toJson().toString(); f(p)
        if (p.toJson().toString() == before) return
        undo.push(before); applied()
    }

    @Synchronized fun undo() { undo.undo(p.toJson().toString())?.let { set(it) } }
    @Synchronized fun redo() { undo.redo(p.toJson().toString())?.let { set(it) } }
    private fun set(s: String) { p = PodProject.fromJson(org.json.JSONObject(s)); applied() }

    private fun applied() {
        val t = now(); ProjectStore.save(ctx, sid, p)
        tl = Timeline(ctx, d, p, PREVIEW); rev++
        player.load(tl, tl.map.toOutNearest(t))
    }

    /** اللحظة الظاهرة هلأ بزمن التسجيل */
    fun now(): Double = tl.map.toSession(min(player.pos, max(0.0, tl.dur - 1.0 / FPS)))
    /** روح للحظة من التسجيل (المقصوص: لأقرب إشي ظاهر) */
    fun go(t: Double) = player.seek(tl.map.toOutNearest(t))

    // ───────── التعديلات ─────────

    /** مين ممكن يظهر: كل شخص إله كاميرا، «الكل»، والعامة */
    val cams: List<Int> get() = d.setup.people.indices.filter { d.hasCam(it) && tl.cams.containsKey("p$it") }.distinctBy { d.setup.people[it].camDev }
    fun camName(i: Int): String = d.setup.people[i].camDev.let { c -> d.setup.people.indices.filter { d.setup.people[it].camDev == c }.joinToString(" و") { d.names[it] } }

    /** بهالمدى بيظهر: [who] رقم شخص، ALL = الكل مع بعض، WIDE = العامة. مثبّت */
    fun show(a: Double, b: Double, who: Int) = edit { p ->
        val c = cams
        val sh = when {
            who == WIDE -> PodShot(a, b, PodShot.WIDE, 0, IntArray(0))
            who == ALL -> PodShot(a, b, PodShot.MULTI, c[0], c.toIntArray())
            else -> PodShot(a, b, PodShot.FULL, who, IntArray(0))
        }
        sh.locked = true; sh.tag = "manual"
        p.shots = PodEngine.tidy(PodEngine.overlay(p.shots, listOf(sh)))
    }

    fun cut(a: Double, b: Double) = edit { p -> p.cuts.add(PCut(a, b, PCut.MANUAL, true)); p.cuts.sortBy { it.a } }

    /** رجّع كل المقصوص بهالمدى */
    fun restore(a: Double, b: Double) = edit { p ->
        val out = ArrayList<PCut>()
        for (c in p.cuts) if (c.b <= a + 1e-6 || c.a >= b - 1e-6) out += c else {
            if (c.a < a - 0.05) out += c.copy().also { it.b = a }
            if (c.b > b + 0.05) out += c.copy().also { it.a = b }
        }
        p.cuts.clear(); p.cuts.addAll(out)
    }

    /** رجّع المونتاج التلقائي بهالمدى (أو للكل). القص بيضل */
    fun auto(a: Double?, b: Double?) = edit { p ->
        for (s in p.shots) if (a == null || (s.end > a && s.start < b!!)) s.locked = false
        PodStudio.regenerate(d, p, a, b)
    }

    fun cutAt(t: Double): PCut? = PodStudio.liveCuts(p).firstOrNull { t >= it.a && t < it.b }
    fun shotAt(t: Double): PodShot? = p.shots.lastOrNull { it.start <= t && it.end > t }

    fun vertical(on: Boolean) = edit { p -> p.st.orient = if (on) "v" else "h"; p.st.ov.add("orient") }

    // ───────── المراجعة ─────────

    fun moments(): List<PodReview.Item> = ReviewFiles.pending(ctx, sid, d, p).filter { it.kind != PodReview.STAR }
    fun gaps(): List<PCut> = ReviewFiles.gaps(ctx, sid, d, p)
    fun decide(key: String, f: ((PodProject) -> Unit)?) { ReviewFiles.remember(ctx, sid, p.id, key, true); if (f != null) edit(f) else rev++ }
    fun gapsDone(list: List<PCut>, cut: Boolean) {
        if (cut) edit { p -> for (g in list) p.cuts.add(PCut(g.a, g.b, PCut.GAP, true)); p.cuts.sortBy { it.a } }
        else { for (g in list) ReviewFiles.remember(ctx, sid, p.id, ReviewFiles.gapKey(g), true); rev++ }
    }

    // ───────── التصدير ─────────

    fun exporter(height: Int, out: File) = Exporter(ctx, Timeline(ctx, d, p, height), out)

    fun close() = player.close()

    companion object {
        const val PREVIEW = 360
        const val ALL = -1
        const val WIDE = -2

        fun exportFile(dir: File, sid: String, wall: Long, vertical: Boolean, h: Int): File {
            val day = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm", java.util.Locale.US).format(java.util.Date(wall))
            val base = "podcast_$day" + (if (vertical) "_v" else "") + "_$h"
            var f = File(dir, "$base.mp4"); var i = 2
            while (f.exists()) f = File(dir, "${base}_${i++}.mp4")
            return f
        }
    }
}
