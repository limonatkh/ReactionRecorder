package com.reactionrecorder

import android.content.Context

/** قراءة اللي انكتب وقت التسجيل (إيقافات، اختيارات الكاميرا) بزمن الجلسة. مشترك مع برنامج اللابتوب. */
object RecFiles {
    /** فترات الإيقاف المؤقت بزمن الجلسة (ثوانٍ) */
    fun pauseList(ctx: Context, s: SessionInfo): List<Pair<Double, Double>> = try {
        val f = java.io.File(SessionStore.dir(ctx, s.id), "pauses.json")
        if (!f.exists()) emptyList() else {
            val a = org.json.JSONArray(f.readText())
            val end = if (s.endElapsedNs > 0) s.endElapsedNs else Long.MAX_VALUE
            List(a.length()) { i -> val o = a.getJSONObject(i); Pair((o.optLong("a") - s.startElapsedNs) / 1e9, (minOf(o.optLong("b", end), end) - s.startElapsedNs) / 1e9) }
                .filter { it.second > it.first && it.first >= 0 }.sortedBy { it.first }
        }
    } catch (_: Throwable) { emptyList() }

    /** اختيارات الكاميرا وقت التصوير بزمن الجلسة (ثوانٍ) */
    fun liveList(ctx: Context, s: SessionInfo): List<Pair<Double, Int>> = try {
        val f = java.io.File(SessionStore.dir(ctx, s.id), "vlog_live.json")
        if (!f.exists()) emptyList() else {
            val a = org.json.JSONArray(f.readText())
            List(a.length()) { i -> val o = a.getJSONObject(i); Pair((o.optLong("e") - s.startElapsedNs) / 1e9, o.optInt("k")) }.sortedBy { it.first }
        }
    } catch (_: Throwable) { emptyList() }
}
