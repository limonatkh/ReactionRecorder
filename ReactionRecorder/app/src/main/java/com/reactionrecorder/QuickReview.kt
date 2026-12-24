package com.reactionrecorder

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * شاشة المراجعة السريعة: سؤال سؤال، مع الصوت وصورة اللي ظاهر (واللي ممكن يظهر). كل جواب بيتطبق فورًا وبيتراجع عنه بـ «السابق».
 * الأسئلة نفسها من PodReview.
 */
class QuickReview(
    private val act: Activity, private val sid: String, private val d: PodStudio.Data, private val proj: () -> PodProject?,
    private val edit: ((PodProject) -> Unit) -> Unit, private val undo: () -> Unit,
    private val frame: (String, Double) -> Bitmap?, private val onSounds: () -> Unit, private val onDone: () -> Unit,
) {
    companion object {
        private fun file(act: Activity, sid: String) = File(SessionStore.dir(act, sid), "review.json")

        fun done(act: Activity, sid: String, projId: String): Set<String> = try {
            val a = org.json.JSONObject(file(act, sid).readText()).optJSONArray(projId) ?: JSONArray()
            (0 until a.length()).map { a.getString(it) }.toSet()
        } catch (_: Throwable) { emptySet() }

        /** اللحظات اللي لسا ما قررت فيها */
        fun pending(act: Activity, sid: String, d: PodStudio.Data, p: PodProject): List<PodReview.Item> {
            val shotsToo = !d.setup.vlog && p.st.layout != "grid"
            val all = PodReview.items(d.an, p.shots, d.markers, PodStudio.liveCuts(p), PodPlan.camOf(d.setup) { d.hasCam(it) }, p.a, p.end(d.duration), shotsToo)
            return PodReview.left(all, done(act, sid, p.id))
        }

        /** سكتات طويلة بالحلقة لسا ما انقصت */
        fun gaps(act: Activity, sid: String, d: PodStudio.Data, p: PodProject): List<PCut> = if (p.kind == PodProject.REEL) emptyList() else {
            val cuts = PodStudio.liveCuts(p); val done = done(act, sid, p.id)
            PodReview.gapsLeft(PodEngine.longGaps(d.an, p.st.gapMin.toDouble(), p.a, p.end(d.duration)), cuts, max(0.5, p.st.gapMin - 0.6)).filter { gapKey(it) !in done }
        }
        private fun gapKey(g: PCut) = "gap:${Math.round(g.a * 10)}"

        /** سكتة وحدة، سكتتين، 5 سكتات، 12 سكتة */
        private fun count(n: Int, one: String, two: String, few: String, many: String) = when { n == 1 -> one; n == 2 -> two; n % 100 in 3..10 -> "$n $few"; else -> "$n $many" }
        private fun secs(n: Int) = count(n, "ثانية وحدة", "ثانيتين", "ثواني", "ثانية")
    }

    private val ui = Handler(Looper.getMainLooper())
    private fun dp(v: Int) = UiKit.dp(act, v)
    private fun fmt(t: Double): String { val s = max(0.0, t).toLong(); return "${s / 60}:${String.format(Locale.US, "%02d", s % 60)}" }
    private fun name(i: Int) = d.names.getOrNull(i) ?: "?"

    private fun remember(projId: String, key: String, on: Boolean) = try {
        val f = file(act, sid)
        val o = try { org.json.JSONObject(f.readText()) } catch (_: Throwable) { org.json.JSONObject() }
        val s = LinkedHashSet<String>(); o.optJSONArray(projId)?.let { a -> for (i in 0 until a.length()) s += a.getString(i) }
        if (on) s += key else s -= key
        f.writeText(o.put(projId, JSONArray(s.toList())).toString())
    } catch (_: Throwable) {}

    /** البداية: السكتات والأصوات مرة وحدة للكل، وبعدها اللحظات */
    fun start() {
        val p = proj() ?: return
        val items = pending(act, sid, d, p)
        val gaps = gaps(act, sid, d, p)
        val ov = PodVoice.overrides(act, sid)
        val sounds = d.an.events.count { it.verdict == VEvent.UNSURE && it.key !in ov.accept && it.key !in ov.reject }
        if (gaps.isEmpty() && sounds == 0) { if (items.isEmpty()) { UiKit.done(act, tx("ما في إشي بدّه مراجعة", "Nothing needs review")); return }; moments(items); return }
        UiKit.sheet(act, tx("مراجعة سريعة", "Quick review")) { col, dlg ->
            fun line(s: String) = col.addView(UiKit.text(act, s, 15f).apply { setPadding(0, dp(12), 0, dp(2)) })
            if (gaps.isNotEmpty()) {
                val sec = gaps.sumOf { it.b - it.a }
                line(tx(count(gaps.size, "سكتة طويلة وحدة", "سكتتين طوال", "سكتات طويلة", "سكتة طويلة") + "، المجموع ${fmt(sec)}. بعد القص بيضل نص ثانية تقريبًا مكان السكتة.", "${gaps.size} long silences, ${fmt(sec)} in total. About half a second of each is kept."))
                val b = UiKit.primary(act, if (gaps.size == 1) tx("قصّها", "Cut it") else tx("قصّهم كلهم", "Cut them all")) {
                    edit { q -> for (g in gaps) q.cuts.add(g.copy().also { it.locked = true }); q.cuts.sortBy { it.a } }
                    UiKit.done(act, tx("انقص ${fmt(sec)}", "Cut ${fmt(sec)}")); dlg.dismiss(); start()
                }
                col.addView(b, UiKit.full(act, b, 6))
                val k = UiKit.chip(act, if (gaps.size == 1) tx("خلّيها", "Keep it") else tx("خلّيهم", "Keep them")) { for (g in gaps) remember(p.id, gapKey(g), true); dlg.dismiss(); onDone(); start() }
                col.addView(k, UiKit.full(act, k, 8, 50))
            }
            if (sounds > 0) {
                line(tx(count(sounds, "صوت قصير واحد", "صوتين قصار", "أصوات قصيرة", "صوت قصير") + " مش أكيد إذا كلام (آه، سعال…).", "$sounds short sounds we're not sure are speech (uh-huh, cough…)."))
                val b = UiKit.chip(act, tx("راجع الأصوات", "Review the sounds")) { dlg.dismiss(); onSounds() }
                col.addView(b, UiKit.full(act, b, 6, 52))
            }
            if (items.isNotEmpty()) {
                line(tx(count(items.size, "لحظة وحدة", "لحظتين", "لحظات", "لحظة") + (if (items.size == 2) " بدهم رأيك." else " بدها رأيك."), "${items.size} moments need your call."))
                val b = UiKit.primary(act, tx("ابدأ", "Start"), UiKit.ACCENT) { dlg.dismiss(); moments(items) }
                col.addView(b, UiKit.full(act, b, 6))
            }
        }
    }

    // ───────── اللحظات ─────────

    private var track: android.media.AudioTrack? = null
    private fun stop() { try { track?.stop() } catch (_: Throwable) {}; try { track?.release() } catch (_: Throwable) {}; track = null }

    private var req = 0
    /** يشغّل أجزاء من مايك واحد ورا بعض (لسماع القص قبل ما تعمله) */
    private fun play(p: Int, parts: List<DoubleArray>, showing: () -> Boolean) {
        val my = ++req
        stop()
        Thread {
            val got = parts.mapNotNull { PodVoice.clip(act, d.s, d.setup, p, it[0], it[1]) }
            ui.post {
                if (my != req || !showing() || got.isEmpty()) return@post
                try {
                    val pcm = ShortArray(got.sumOf { it.first.size }); var o = 0
                    for (g in got) { System.arraycopy(g.first, 0, pcm, o, g.first.size); o += g.first.size }
                    val tr = android.media.AudioTrack.Builder()
                        .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(got[0].second).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
                        .setTransferMode(android.media.AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
                    tr.write(pcm, 0, pcm.size); tr.play(); track = tr
                } catch (_: Throwable) {}
            }
        }.start()
    }

    private fun moments(list: List<PodReview.Item>) {
        val pid = proj()?.id ?: return
        var idx = 0
        /** لكل جواب: غيّر المونتاج؟ (عشان «السابق» يتراجع عنه) */
        val changed = HashMap<Int, Boolean>()
        /** الريل اللي انعمل من السؤال: «السابق» بيشيله (وإلا بينعمل مرتين) */
        val reels = HashMap<Int, String>()
        val dlg = UiKit.sheet(act, tx("مراجعة سريعة", "Quick review")) { col, dlg ->
            val head = UiKit.text(act, "", 13f, UiKit.SUB)
            val q = UiKit.text(act, "", 17f, UiKit.TEXT, true).apply { setPadding(0, dp(4), 0, dp(8)) }
            val pics = LinearLayout(act).apply { gravity = Gravity.CENTER }
            val opts = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            col.addView(head); col.addView(q)
            col.addView(pics, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            col.addView(opts)

            fun show() {
                stop()
                val e = list.getOrNull(idx)
                if (e == null) { UiKit.done(act, tx("خلصت المراجعة", "Review finished")); dlg.dismiss(); return }
                head.text = tx("${idx + 1} من ${list.size} · عند ${fmt(e.t)}", "${idx + 1} of ${list.size} · at ${fmt(e.t)}")
                fun next(f: ((PodProject) -> Unit)?) {
                    if (f != null) edit(f)
                    changed[idx] = f != null
                    remember(pid, e.key, true)
                    idx++; show()
                }
                opts.removeAllViews()
                fun big(label: String, run: () -> Unit) = UiKit.primary(act, label) { run() }.also { opts.addView(it, UiKit.full(act, it, 8, 52)) }
                fun small(label: String, run: () -> Unit) = UiKit.chip(act, label) { run() }.also { opts.addView(it, UiKit.full(act, it, 8, 50)) }
                fun hear() = when (e.kind) {
                    PodReview.OOPS -> play(e.hear, listOf(doubleArrayOf(e.a, min(e.b, e.a + 11)))) { dlg.isShowing }
                    PodReview.STAR -> play(e.hear, listOf(doubleArrayOf(e.t - 5, e.t + 3))) { dlg.isShowing }
                    else -> play(e.hear, listOf(doubleArrayOf(e.a - 0.7, min(e.b + 0.7, e.a + 9)))) { dlg.isShowing }
                }
                // الصور: اللي ظاهر هلأ، وجنبه اللي ممكن يظهر
                pics.removeAllViews()
                val mid = if (e.kind == PodReview.OOPS) (e.a + e.b) / 2 else if (e.kind == PodReview.STAR) e.t else (e.a + e.b) / 2
                for ((k, who) in (listOf(e.shown) + e.who.take(1)).withIndex()) {
                    val cell = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                    val img = ImageView(act).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.parseColor(UiKit.CARD2)) }
                    cell.addView(img, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (e.who.isEmpty()) 180 else 120)))
                    cell.addView(UiKit.text(act, name(who) + if (e.who.isEmpty()) "" else if (k == 0) tx(" (ظاهر)", " (showing)") else tx(" (مش ظاهر)", " (not showing)"), 12.5f, UiKit.SUB).apply { gravity = Gravity.CENTER })
                    pics.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
                    val dev = d.setup.people.getOrNull(who)?.camDev ?: ""
                    if (dev.isNotEmpty()) Thread { val b = frame(dev, mid); ui.post { if (dlg.isShowing && list.getOrNull(idx) === e) img.setImageBitmap(b) } }.start()
                }
                val n = max(1, Math.round(e.b - e.a).toInt()); val len = "$n"; val lenAr = secs(n)
                val o = e.who.firstOrNull() ?: 0
                when (e.kind) {
                    PodReview.OOPS -> {
                        q.text = tx("✖ حطيت علامة غلطة. نقص آخر $lenAr؟", "✖ You marked a mistake. Cut the last $len s?")
                        big(tx("قصّها", "Cut it")) { next { p -> PodReview.cut(p, e) } }
                        val r = UiKit.row(act,
                            UiKit.chip(act, tx("من أبكر بثانيتين", "Start 2 s earlier")) { e.a = max(max(proj()?.a ?: 0.0, e.lo), e.a - 2); show() },
                            UiKit.chip(act, tx("من أقرب بثانيتين", "Start 2 s later")) { if (e.b - e.a > 2.5) e.a += 2; show() })
                        opts.addView(r)
                        small(tx("اسمع كيف بتصير بعد القص", "Hear it after the cut")) { play(e.hear, listOf(doubleArrayOf(e.a - 3, e.a), doubleArrayOf(e.b, e.b + 3))) { dlg.isShowing } }
                        small(tx("خلّيها", "Keep it")) { next(null) }
                    }
                    PodReview.STAR -> {
                        q.text = tx("⭐ لحظة حلوة. نعمل منها ريل ($lenAr)؟", "⭐ A good moment. Make a reel of it ($len s)?")
                        big(tx("اعمل ريل", "Make a reel")) {
                            val title = name(e.hear); val target = (proj()?.st?.targetLen ?: 30f)
                            try {
                                val r = PodStudio.starReel(d, e.a, e.b, title, tx("علامة ⭐ عند ${fmt(e.t)}", "⭐ mark at ${fmt(e.t)}"), target)
                                ProjectStore.save(act, sid, r); reels[idx] = r.id
                                UiKit.done(act, tx("الريل جاهز بـ «المزيد ← الريلز»", "The reel is under “More → Reels”"))
                            } catch (_: Throwable) { UiKit.done(act, tx("ما زبط عمل الريل", "Could not make the reel")) }
                            next(null)
                        }
                        small(tx("مش هلأ", "Not now")) { next(null) }
                    }
                    PodReview.WRONG -> {
                        q.text = tx("${name(o)} بيحكي لحاله $lenAr، بس الظاهر ${name(e.shown)}.", "${name(o)} talks alone for $len s, but ${name(e.shown)} is showing.")
                        big(tx("اعرض ${name(o)}", "Show ${name(o)}")) { next { p -> PodReview.show(p, e, listOf(o)) } }
                        small(tx("الاثنين مع بعض", "Both together")) { next { p -> PodReview.show(p, e, listOf(e.shown, o)) } }
                        small(tx("خلّي ${name(e.shown)}", "Keep ${name(e.shown)}")) { next(null) }
                    }
                    else -> {
                        q.text = tx("${name(e.shown)} و${name(o)} بيحكوا مع بعض $lenAr. مين يظهر؟", "${name(e.shown)} and ${name(o)} talk together for $len s. Who shows?")
                        big(tx("الاثنين مع بعض", "Both together")) { next { p -> PodReview.show(p, e, listOf(e.shown, o)) } }
                        opts.addView(UiKit.row(act,
                            UiKit.chip(act, name(e.shown) + tx(" (زي ما هو)", " (as is)")) { next(null) },
                            UiKit.chip(act, name(o)) { next { p -> PodReview.show(p, e, listOf(o)) } }))
                    }
                }
                opts.addView(UiKit.row(act,
                    UiKit.chip(act, tx("السابق", "Previous")) {
                        if (idx > 0) { idx--; if (changed.remove(idx) == true) undo(); reels.remove(idx)?.let { ProjectStore.delete(act, sid, it) }; remember(pid, list[idx].key, false); show() }
                    }.apply { isEnabled = idx > 0; alpha = if (idx > 0) 1f else 0.4f },
                    UiKit.chip(act, tx("▶ اسمع كمان مرة", "▶ Play again")) { hear() }))
                hear()
            }
            col.post { show() }
        }
        dlg.setOnDismissListener { req++; stop(); onDone() }
    }
}
