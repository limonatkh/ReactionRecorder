package com.reactionrecorder

import android.content.Context
import org.json.JSONArray
import java.io.File
import kotlin.math.max

/** المراجعة السريعة: شو ضايل بدّه رأيك، وشو قررت فيه (review.json). مشترك بين الجوال واللابتوب. */
object ReviewFiles {
    private fun file(ctx: Context, sid: String) = File(SessionStore.dir(ctx, sid), "review.json")

    fun done(ctx: Context, sid: String, projId: String): Set<String> = try {
        val a = org.json.JSONObject(file(ctx, sid).readText()).optJSONArray(projId) ?: JSONArray()
        (0 until a.length()).map { a.getString(it) }.toSet()
    } catch (_: Throwable) { emptySet() }

    /** اللحظات اللي لسا ما قررت فيها */
    fun pending(ctx: Context, sid: String, d: PodStudio.Data, p: PodProject): List<PodReview.Item> {
        val shotsToo = !d.setup.vlog && p.st.layout != "grid"
        val all = PodReview.items(d.an, p.shots, d.markers, PodStudio.liveCuts(p), PodPlan.camOf(d.setup) { d.hasCam(it) }, p.a, p.end(d.duration), shotsToo)
        return PodReview.left(all, done(ctx, sid, p.id))
    }

    /** سكتات طويلة بالحلقة لسا ما انقصت */
    fun gaps(ctx: Context, sid: String, d: PodStudio.Data, p: PodProject): List<PCut> = if (p.kind == PodProject.REEL) emptyList() else {
        val cuts = PodStudio.liveCuts(p); val done = done(ctx, sid, p.id)
        PodReview.gapsLeft(PodEngine.longGaps(d.an, p.st.gapMin.toDouble(), p.a, p.end(d.duration)), cuts, max(0.5, p.st.gapMin - 0.6)).filter { gapKey(it) !in done }
    }
    fun gapKey(g: PCut) = "gap:${Math.round(g.a * 10)}"

    fun remember(ctx: Context, sid: String, projId: String, key: String, on: Boolean) = try {
        val f = file(ctx, sid)
        val o = try { org.json.JSONObject(f.readText()) } catch (_: Throwable) { org.json.JSONObject() }
        val s = LinkedHashSet<String>(); o.optJSONArray(projId)?.let { a -> for (i in 0 until a.length()) s += a.getString(i) }
        if (on) s += key else s -= key
        f.writeText(o.put(projId, JSONArray(s.toList())).toString())
    } catch (_: Throwable) {}
}
