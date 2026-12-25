package com.reactionrecorder

import kotlin.math.max
import kotlin.math.min

/**
 * منهج المونتاج — محرّك واحد، قوانين ثابتة، وخيارات قليلة (كلها بالقالب ← الإيقاع):
 *
 * ١. كل لحظة (كل عُشر ثانية) بنحسب لكل شخص: قديش حكى بآخر W ثواني (W ≈ ١٫٦ × سرعة التقليب).
 *    • واحد حكيه أكثر من النص والباقي قليل → «الدور معه»: الكاميرا عليه.
 *    • اثنين على كاميرات مختلفة بيحكوا بنفس اللحظة ١٫٥ث من آخر ٣ث → «بيحكوا مع بعض» (نقاش، مقاطعة متبادلة).
 *      أو «تبادل سريع»: الدور تنقّل بينهم ٣ مرات بآخر ٤ ثواني.
 *      (ضحكة مع بعض، أو تسليم دور فيه تداخل نص ثانية: مش «مع بعض».)
 *    • ولا حدا ماسك الدور بوضوح (وقفة بنص الكلام، «آه» من الثاني) → الكاميرا بتضل مكانها.
 *    • ولا حدا (أقل من ١٢٪) → «سكوت»: الكاميرا بتضل مكانها (أو العامة إذا السكوت طويل وفي كاميرا عامة).
 * ٢. التعليقات القصيرة (آه، صح، ضحكة) ما بتوصل للنسبة، فما بتقلب الكاميرا أبدًا.
 *    (اختياري: بتطلع بمربع عائم صغير فوق اللي ماسك الدور.)
 * ٣. القطع بيصير على بداية كلام الشخص الجديد (مش بعد ما نتأكد)، وأقل لقطة حسب السرعة.
 * ٤. الكاميرا هي الوحدة: شخصين على نفس الكاميرا → تبادل الدور بينهم ما بيقلب.
 * ٥. لما يحكوا مع بعض: يا بتضل على اللي كان، يا الاثنين مع بعض (تقسيم — بس للكاميرتين اللي بيحكوا)،
 *    يا الكاميرا العامة إذا موجودة.
 *
 * وفوق هالقاعدة طبقات، كل وحدة لسيناريو (بالترتيب):
 * ٦. سؤال وبعده سكوت: بعد ثانية من آخر كلمة الكاميرا على اللي رح يجاوب (وهو بيفكر).
 * ٧. جواب أو سؤال قصير لحاله (المتكلم سكت عشانه): لقطة قصيرة على صاحبه. «آه» فوق كلام غيره: لا.
 * ٨. ثلاثة وأكثر مع بعض، ضحكة جماعية، ردود سريعة بين ثلاثة: العامة، وإلا الكل مقسومين (أكثر من ٤ كاميرات = آخر ٤ حكوا).
 * ٩. اللي بيحكي ما إله كاميرا: العامة أو الكل، بدل ما نضل على واحد ساكت.
 * ١٠. لقطة مشتركة طويلة: كل ١٢ ث لقطة على الأقوى حكي وبترجع.
 * ١١. كسر الملل (اختياري): بالكلام الطويل لقطة على المستمع كل N ثانية عند وقفة، وبتدور على المستمعين؛
 *     و٣ كاميرات وأكثر: كل ٣ دقايق تقريبًا لقطة للكل.
 * ١٢. أول ظهور ببداية الفيديو بيطوّل، بس عمره ما بيأخّر الكاميرا عن حدا ثاني أخد الحكي.
 * ١٣. أول الحلقة وآخرها لقطة للكل ([ends]، بتنضاف للحلقة الكاملة بس).
 * ٨ و٩ و١٣ بيقسموا الشاشة بس إذا خيار ٥ «مع بعض» أو «العامة» (يعني التقسيم مسموح).
 */
object PodPlan {
    class Cfg(
        /** calm / balanced / lively */
        val pace: String = "balanced",
        /** stay = بتضل على اللي كان / switch = بتنتقل على اللي دخل / both = الاثنين مع بعض / wide = العامة */
        val together: String = "stay",
        /** بعد قديش من حكيهم مع بعض بيصير هاد (ثواني) */
        val togetherAfter: Double = 0.0,
        /** التعليقات القصيرة بمربع عائم */
        val commentBox: Boolean = false,
        /** كسر الملل كل كم ثانية (0 = مطفي) */
        val breakEvery: Int = 0,
        val breakLen: Double = 2.5,
        val firstHold: Double = 0.0,
        /** لقطة للكل بأول الحلقة وآخرها */
        val ends: Boolean = true,
    ) {
        /** مسموح تنقسم الشاشة؟ (ستايل «بتضل» و«بتنتقل» = ولا تقسيم) */
        val split: Boolean get() = together == "both" || together == "wide"
        val take: Double get() = when (pace) { "calm" -> 1.8; "lively" -> 0.8; else -> 1.2 }
        val minShot: Double get() = when (pace) { "calm" -> 2.5; "lively" -> 1.2; else -> 1.8 }
        val window: Double get() = (take * 1.6).coerceIn(1.2, 4.0)

        companion object {
            fun of(st: ProjSettings) = Cfg(
                pace = st.intensity,
                together = when (st.overlap) { "both", "split" -> "both"; "wide" -> "wide"; "switch" -> "switch"; else -> "stay" },
                togetherAfter = st.ovAfter.toDouble().coerceIn(0.0, 10.0),
                commentBox = st.pip,
                breakEvery = st.brk,
                breakLen = st.brkLen.toDouble(),
                firstHold = st.firstHold.toDouble(),
                ends = st.ends,
            )
        }
    }

    /** وصف شو بيعمل كل خيار (للشاشات): قانون واحد لكل خيار */
    private const val DT = 0.1

    /**
     * @param camOf لكل شخص: رقم كاميرته (أشخاص على نفس الجهاز = نفس الرقم)، أو -1 إذا ما إله كاميرا
     * @param hasWide في كاميرا عامة؟
     */
    fun plan(an: PodAnalysis, camOf: IntArray, hasWide: Boolean, cfg: Cfg, a: Double, b: Double): MutableList<PodShot> {
        val n0 = min(camOf.size, an.active.size)
        val cams = (0 until n0).map { camOf[it] }.filter { it >= 0 }.distinct().sorted()
        if (cams.size == (0 until n0).count { camOf[it] >= 0 }) return core(an, camOf, hasWide, cfg, a, b)
        // ── أكثر من شخص على نفس الكاميرا: الكاميرا هي «المتكلم». حكي أي واحد فيهم = حكي كاميرته
        //    (هيك اثنين بيتبادلوا على نفس الكاميرا بيحسبوا مع بعض، وما بتضيع عليهم الكاميرا)
        val len = an.active.maxOf { it.size }
        //    آخر صف: كل اللي ما إلهم كاميرا
        val rows = Array(cams.size + 1) { BooleanArray(len) }
        for (p in 0 until n0) { val c = cams.indexOf(camOf[p]).let { if (it < 0) cams.size else it }; val r = an.active[p]; for (i in r.indices) if (r[i]) rows[c][i] = true }
        val camAn = PodAnalysis(an.frameSec, rows, FloatArray(cams.size + 1) { -20f }, an.duration)
        val res = core(camAn, IntArray(cams.size + 1) { if (it < cams.size) it else -1 }, hasWide, cfg, a, b)
        // نرجّع لكل لقطة شخص من الكاميرا (اللي حكى أكثر فيها) — الصورة نفسها، بس عشان الاسم والقص
        fun rep(c: Int, s0: Double, s1: Double): Int {
            val ps = (0 until n0).filter { camOf[it] == cams[c] }
            val i0 = (s0 / an.frameSec).toInt(); val i1 = (s1 / an.frameSec).toInt()
            return ps.maxByOrNull { p -> val r = an.active[p]; var k = 0; for (i in max(0, i0) until min(r.size, i1)) if (r[i]) k++; k } ?: ps.first()
        }
        for (sh in res) {
            if (sh.type == PodShot.WIDE) continue
            val m = rep(sh.main, sh.start, sh.end)
            sh.others = IntArray(sh.others.size) { rep(sh.others[it], sh.start, sh.end) }
            sh.main = m
        }
        return res
    }

    private fun core(an: PodAnalysis, camOf: IntArray, hasWide: Boolean, cfg: Cfg, a: Double, b: Double): MutableList<PodShot> {
        val n = min(camOf.size, an.active.size)
        val out = ArrayList<PodShot>()
        if (b - a <= 0.05 || n == 0) return out
        val fs = an.frameSec
        // مجموع تراكمي لنشاط كل شخص (عشان «قديش حكى بآخر W ثانية» يكون سريع)
        val pre = Array(n) { p ->
            val row = an.active[p]
            IntArray(row.size + 1).also { c -> for (i in row.indices) c[i + 1] = c[i] + if (row[i]) 1 else 0 }
        }
        fun talk(p: Int, t0: Double, t1: Double): Double {
            val c = pre[p]
            val i0 = (t0 / fs).toInt().coerceIn(0, c.size - 1); val i1 = (t1 / fs).toInt().coerceIn(0, c.size - 1)
            return if (i1 <= i0) 0.0 else (c[i1] - c[i0]) * fs
        }
        fun activeAt(p: Int, t: Double): Boolean { val r = an.active[p]; val i = (t / fs).toInt(); return i in r.indices && r[i] }
        /** بداية كلام p المتصل لحد t (فراغات أقل من ٠٫٤ث ما بتقطع) */
        fun turnStart(p: Int, t: Double): Double {
            var x = t; var gap = 0.0
            while (x > a) {
                if (activeAt(p, x)) gap = 0.0 else { gap += fs; if (gap > 0.4) return x + gap }
                x -= fs
            }
            return a
        }
        /** قديش الاثنين حكوا بنفس اللحظة بين t0 وt1 (ثواني) */
        fun both(p: Int, q: Int, t0: Double, t1: Double): Double {
            val r1 = an.active[p]; val r2 = an.active[q]
            var c = 0
            for (i in max(0, (t0 / fs).toInt()) until min(min(r1.size, r2.size), (t1 / fs).toInt())) if (r1[i] && r2[i]) c++
            return c * fs
        }
        /** كم مرة الدور انتقل بين p وq (لما واحد بس بيحكي) بين t0 وt1 */
        fun pingPong(p: Int, q: Int, t0: Double, t1: Double): Int {
            if (camOf[p] == camOf[q]) return 0
            val r1 = an.active[p]; val r2 = an.active[q]
            var last = -1; var k = 0
            for (i in max(0, (t0 / fs).toInt()) until min(min(r1.size, r2.size), (t1 / fs).toInt())) {
                val w = if (r1[i] && !r2[i]) 0 else if (r2[i] && !r1[i]) 1 else continue
                if (last >= 0 && w != last) k++
                last = w
            }
            return k
        }
        /** آخر لحظة حكى فيها حدا مش على هالكاميرا (لحد t) */
        fun lastOther(cam: Int, t: Double): Double {
            var x = t
            while (x > a) { for (p in 0 until n) if (camOf[p] >= 0 && camOf[p] != cam && activeAt(p, x)) return x; x -= fs }
            return a
        }
        val withCam = (0 until n).filter { camOf[it] >= 0 }
        if (withCam.isEmpty()) return out

        // ── شو المفروض يطلع بكل لحظة
        class View(val type: Int, val main: Int, val others: IntArray, var why: String = "floor") {
            fun same(o: View) = type == o.type && (if (type == PodShot.FULL) camOf[main] == camOf[o.main] else if (type == PodShot.MULTI) others.map { camOf[it] }.toSet() == o.others.map { camOf[it] }.toSet() else true)
        }
        val W = cfg.window
        var cur: View? = null
        var curStart = a
        var cand: View? = null
        var candSince = a
        var silentSince = -1.0
        var togSince = -1.0
        var lastTogWant = false
        var togFrom = -1
        var t = a
        while (t < b) {
            val shares = withCam.associateWith { talk(it, max(a, t - W), t) / max(DT, min(W, t - a + DT)) }
            val ranked = withCam.sortedByDescending { shares[it] ?: 0.0 }
            val d = ranked[0]; val sd = shares[d] ?: 0.0
            // التاني الأقوى على كاميرا ثانية
            val q = ranked.drop(1).firstOrNull { camOf[it] != camOf[d] }
            val sq = q?.let { shares[it] } ?: 0.0
            var want: View? = null
            if (sd < 0.12) {
                if (silentSince < 0) silentSince = t
                if (hasWide && t - silentSince > 4.0) want = View(PodShot.WIDE, 0, IntArray(0), "silence-wide")
            } else {
                silentSince = -1.0
                // «مع بعض» = الاثنين بيحكوا بنفس اللحظة ثانية ونص على الأقل من آخر ٣ ثواني (ضحكة أو تسليم دور ما بيكفّوا)
                //  أو «تبادل سريع»: بآخر ٤ ثواني الدور تنقّل بينهم ٣ مرات أو أكثر (جمل قصيرة ورا بعض)
                val together = q != null && ((sq >= 0.35 && sd >= 0.35 && both(d, q, t - 3.0, t) >= 1.5) || (pingPong(d, q, t - 4.0, t) >= 3 && talk(q, t - 4.0, t) >= 1.2 && talk(d, t - 4.0, t) >= 1.2))
                if (together) { if (togSince < 0) { togSince = t - 1.5; togFrom = cur?.takeIf { it.type == PodShot.FULL }?.let { camOf[it.main] } ?: -1 } } else togSince = -1.0
                lastTogWant = together
                // لسا ما مرّ الوقت اللي اخترته → بتضل على اللي كان
                val togMode = if (together && t - togSince >= cfg.togetherAfter) cfg.together else "stay"
                want = if (together && q != null) {
                    when {
                        // بتنتقل على اللي دخل (مش اللي كانت عليه)
                        //  (مرة وحدة لكل نقاش: اللي كانت عليه لما بلّشوا ← الثاني، وبتضل عليه)
                        togMode == "switch" -> when (togFrom) {
                            camOf[d] -> View(PodShot.FULL, q, IntArray(0), "tog-switch")
                            camOf[q] -> View(PodShot.FULL, d, IntArray(0), "tog-switch")
                            else -> cur ?: View(PodShot.FULL, d, IntArray(0))
                        }
                        togMode == "stay" -> cur?.takeIf { it.type == PodShot.FULL && (camOf[it.main] == camOf[d] || camOf[it.main] == camOf[q]) } ?: View(PodShot.FULL, d, IntArray(0), "tog-stay")
                        togMode == "wide" && hasWide -> View(PodShot.WIDE, 0, IntArray(0), "tog-wide")
                        togMode == "both" || togMode == "wide" -> View(PodShot.MULTI, min(d, q), intArrayOf(d, q).sortedBy { camOf[it] }.toIntArray(), "tog-both")
                        // بتضل على اللي كان (إذا اللي كان واحد منهم)، وإلا على الأقوى
                        else -> cur?.takeIf { it.type == PodShot.FULL && (camOf[it.main] == camOf[d] || camOf[it.main] == camOf[q]) } ?: View(PodShot.FULL, d, IntArray(0))
                    }
                } else if (sd >= 0.5 || cur == null) View(PodShot.FULL, d, IntArray(0))
                // ما حدا ماسك الدور بوضوح (وقفة، «آه»، كلام متقطع) → بتضل مكانها
                else null
            }
            if (cur == null) {
                cur = want ?: View(PodShot.FULL, d, IntArray(0)); cur.why = "start"; curStart = a
            } else if (want != null && !want.same(cur)) {
                if (cand == null || !cand.same(want)) { cand = want; candSince = t }
                // تأكدنا (ربع W) ومرّت أقل لقطة → قطع
                if (t - candSince >= W * 0.25 && t - curStart >= cfg.minShot) {
                    // القطع على بداية كلامه — بس مش أبعد من نافذة وحدة قبل ما بيّن (لو كان بيحكي من زمان مع غيره)
                    // وإذا كانوا مقسومين: القطع لما الثاني سكت
                    var cut = if (lastTogWant && cfg.togetherAfter > 0) max(candSince - W * 0.25, togSince + cfg.togetherAfter)
                        else if (want.type == PodShot.FULL) maxOf(turnStart(want.main, t) - 0.15, (if (cur.type == PodShot.MULTI) lastOther(camOf[want.main], t) + 0.1 else a), candSince - W) else candSince - W * 0.3
                    cut = cut.coerceIn(curStart + cfg.minShot, t)
                    val c0 = cur
                    out.add(PodShot(curStart, cut, c0.type, c0.main, c0.others.copyOf()).also { it.why = c0.why })
                    cur = want; curStart = cut; cand = null
                }
            } else cand = null
            t += DT
        }
        val cl = cur!!
        out.add(PodShot(curStart, b, cl.type, cl.main, cl.others.copyOf()).also { it.why = cl.why })
        var res: MutableList<PodShot> = merge(out)

        // ── التعليقات القصيرة بمربع عائم (اختياري)
        if (cfg.commentBox && withCam.map { camOf[it] }.distinct().size >= 2) {
            val tops = ArrayList<PodShot>()
            val ts = PodEngine.turns(an, n)
            for (tn in ts) {
                if (camOf.getOrElse(tn.p) { -1 } < 0 || tn.dur < 0.35 || tn.dur >= cfg.take) continue
                if (tn.a < a + 3.0 || tn.b > b) continue
                val host = res.firstOrNull { (tn.a + tn.b) / 2 >= it.start && (tn.a + tn.b) / 2 < it.end } ?: continue
                if (host.type != PodShot.FULL || camOf[host.main] == camOf[tn.p]) continue
                val s0 = max(host.start, tn.a - 0.1); val s1 = min(host.end, tn.b + 1.0)
                if (s1 - s0 < 0.8) continue
                if (tops.lastOrNull()?.let { s0 < it.end + 1.0 } == true) continue
                tops.add(PodShot(s0, s1, PodShot.PIP, host.main, intArrayOf(tn.p)).also { it.tag = "short" })
            }
            if (tops.isNotEmpty()) res = PodEngine.overlay(res, tops)
        }
        // ── السيناريوهات (طبقات فوق القاعدة)
        val k = Talk(an, camOf, withCam)
        res = thinking(res, k, cfg)
        res = replies(res, k, cfg)
        res = groups(res, k, hasWide, cfg, a, b)
        res = longShared(res, k, cfg)
        if (cfg.breakEvery > 0) res = breaks(res, k, hasWide, cfg, a)
        if (cfg.firstHold > 0) res = hold(res, camOf, cfg.firstHold)
        return PodEngine.tidy(merge(res))
    }

    // ═══════════ السيناريوهات ═══════════

    /** مين حكى ومتى. [cam] = واحد لكل كاميرا (الأشخاص اللي على نفس الكاميرا مجموعين قبل) */
    private class Talk(val an: PodAnalysis, val camOf: IntArray, val cam: List<Int>) {
        val fs = an.frameSec
        /** جمل كل شخص (فراغ أقل من نص ثانية ما بيقطع، وأقل من ٠٫٣ ث ما بينحسب) */
        val utts: List<List<DoubleArray>> = List(min(camOf.size, an.active.size)) { p ->
            val r = an.active[p]; val l = ArrayList<DoubleArray>(); var i = 0
            while (i < r.size) {
                if (!r[i]) { i++; continue }
                var j = i; while (j < r.size && r[j]) j++
                val last = l.lastOrNull()
                if (last != null && i * fs - last[1] < 0.5) last[1] = j * fs else l.add(doubleArrayOf(i * fs, j * fs))
                i = j
            }
            l.filter { it[1] - it[0] >= 0.3 - 1e-6 }
        }
        /** اللي ما إلهم كاميرا */
        val off: List<Int> get() = utts.indices.filter { camOf[it] < 0 }
        /** قديش p حكى بين t0 وt1 (ثواني) */
        fun secs(p: Int, t0: Double, t1: Double): Double {
            val r = an.active[p]; var c = 0
            for (i in max(0, Math.round(t0 / fs).toInt()) until min(r.size, Math.round(t1 / fs).toInt())) if (r[i]) c++
            return c * fs
        }
        /** آخر لحظة حكى فيها p قبل t (أو null) */
        fun lastBefore(p: Int, t: Double): Double? {
            val r = an.active[p]; var i = min(r.size, Math.round(t / fs).toInt()) - 1
            while (i >= 0) { if (r[i]) return (i + 1) * fs; i-- }
            return null
        }
        fun firstAfter(p: Int, t: Double): Double? {
            val r = an.active[p]; var i = max(0, Math.round(t / fs).toInt())
            while (i < r.size) { if (r[i]) return i * fs; i++ }
            return null
        }
    }

    private fun full(p: Int, a: Double, b: Double, tag: String, why: String) = PodShot(a, b, PodShot.FULL, p, IntArray(0)).also { it.tag = tag; it.why = why }

    /** لقطة للكل: العامة إذا موجودة، وإلا الكاميرات كلها مقسومة (أكثر من ٤ = آخر ٤ حكوا لحد [b]). null = التقسيم ممنوع أو ما في إلا كاميرا */
    private fun everyone(k: Talk, hasWide: Boolean, cfg: Cfg, a: Double, b: Double, why: String): PodShot? {
        if (hasWide) return PodShot(a, b, PodShot.WIDE, 0, IntArray(0)).also { it.why = why }
        if (!cfg.split || k.cam.size < 2) return null
        val who = (if (k.cam.size <= 4) k.cam else k.cam.sortedByDescending { k.lastBefore(it, b) ?: -1.0 }.take(4)).sortedBy { k.camOf[it] }
        return PodShot(a, b, PodShot.MULTI, who.min(), who.toIntArray()).also { it.why = why }
    }

    /** يحط لقطات فوق اللقطات، والبواقي القصيرة (أقل من [frag]) من لقطة انقصّت بتروح للّقطة الجديدة اللي جنبها */
    private fun lay(base: List<PodShot>, tops: List<PodShot>, frag: Double): MutableList<PodShot> {
        if (tops.isEmpty()) return base.toMutableList()
        val res = PodEngine.overlay(base, tops)
        fun isTop(x: PodShot) = tops.any { it.why == x.why && it.type == x.type && x.start < it.end && x.end > it.start }
        var i = 0
        while (i < res.size) {
            val x = res[i]
            if (x.dur >= frag || isTop(x) || base.any { kotlin.math.abs(it.start - x.start) < 1e-6 && kotlin.math.abs(it.end - x.end) < 1e-6 }) { i++; continue }
            val nx = res.getOrNull(i + 1); val pv = res.getOrNull(i - 1)
            if (nx != null && isTop(nx)) { nx.start = x.start; res.removeAt(i) }
            else if (pv != null && isTop(pv)) { pv.end = x.end; res.removeAt(i) }
            else i++
        }
        return res
    }

    /** ٦. واحد خلّص (سؤال) وسكتوا ثانيتين وأكثر، وبعدها الثاني جاوب → الكاميرا على الثاني بعد ثانية */
    private fun thinking(list: List<PodShot>, k: Talk, cfg: Cfg): MutableList<PodShot> {
        val res = list.map { it.copy() }.toMutableList()
        var i = 0
        while (i + 1 < res.size) {
            val c = res[i]
            val wide = res[i + 1].takeIf { it.type == PodShot.WIDE && it.why == "silence-wide" }
            val nx = if (wide != null) res.getOrNull(i + 2) else res[i + 1]
            i++
            if (c.type != PodShot.FULL || nx == null || nx.type != PodShot.FULL || k.camOf[nx.main] == k.camOf[c.main]) continue
            val tb = k.utts[nx.main].lastOrNull { it[0] <= nx.start + 0.5 && it[1] > nx.start }?.get(0) ?: continue
            // آخر واحد حكى غيره («اممم» منه هو ما بتغيّر إشي)
            val last = k.utts.indices.filter { it != nx.main }.mapNotNull { p -> k.lastBefore(p, tb)?.let { p to it } }.maxByOrNull { it.second } ?: continue
            if (last.first != c.main || tb - last.second < 2.0) continue
            if (wide != null && tb - last.second > 8.0) continue // سكوت طويل: العامة أحسن
            val s = max(last.second + 1.0, c.start + cfg.minShot)
            if (nx.start - s < 0.5) continue
            if (wide != null) res.remove(wide)
            c.end = s; nx.start = s; nx.why = "think"
        }
        return res
    }

    /** ٧. جملة قصيرة لحالها والمتكلم ساكت عشانها («لا»، «كم سنة؟») → لقطة قصيرة على صاحبها */
    private fun replies(list: List<PodShot>, k: Talk, cfg: Cfg): MutableList<PodShot> {
        val tops = ArrayList<PodShot>()
        val words = k.cam.flatMap { p -> k.utts[p].filter { it[1] - it[0] < 3.0 }.map { p to it } }.sortedBy { it.second[0] }
        for ((p, w) in words) {
            val h = list.firstOrNull { w[0] >= it.start && w[0] < it.end } ?: continue
            if (h.type != PodShot.FULL || k.camOf[h.main] == k.camOf[p] || w[1] > h.end) continue
            // صاحب الدور كان بيحكي جملة حقيقية وسكت (تبادل سريع: لا)
            val hu = k.utts[h.main].lastOrNull { it[0] < w[0] } ?: continue
            if (hu[1] > w[0] + 0.05 || hu[1] - hu[0] < 2.0 || w[0] - hu[1] > 4.0) continue
            val back = k.firstAfter(h.main, hu[1] + fsEps) ?: continue
            if (back < w[1] - 0.05) continue
            // كلمة قصيرة بوقفة قصيرة = «آه» عادية
            if (back - hu[1] < 2.0 && w[1] - w[0] < 1.0) continue
            if (k.utts.indices.any { it != p && k.secs(it, hu[1], back) > 0.1 }) continue
            if ((tops.lastOrNull()?.end ?: -99.0) > w[0] - 8.0) continue
            val s = max(w[0] - 0.3, hu[1]); val e = max(s + 1.3, min(w[1] + 0.4, max(back, w[1])))
            if (s - h.start < cfg.minShot) continue
            tops.add(full(p, s, e, "break", "reply"))
        }
        return lay(list, tops, min(cfg.minShot, 1.5))
    }
    private const val fsEps = 0.01

    /** ٨ و٩. وقت الكل: ثلاثة وأكثر مع بعض، ردود سريعة بين ثلاثة، أو المتكلم ما إله كاميرا */
    private fun groups(list: List<PodShot>, k: Talk, hasWide: Boolean, cfg: Cfg, a: Double, b: Double): MutableList<PodShot> {
        val tops = ArrayList<PodShot>()
        if (cfg.split && k.cam.size >= 3) {
            val rs = ArrayList<DoubleArray>()
            // ثلاث كاميرات وأكثر بيحكوا بنفس الوقت ثانيتين على الأقل (فراغ لحد ثانية ونص ما بيقطع)
            var t = a; var s = -1.0; var last = -1.0
            fun close() { if (s >= 0 && last - s >= 2.0) rs.add(doubleArrayOf(s, last)); s = -1.0 }
            while (t < b) {
                if (k.cam.count { k.secs(it, t - 0.5, t + 0.5) >= 0.3 } >= 3) { if (s < 0) s = t; last = t } else if (s >= 0 && t - last > 1.5) close()
                t += DT
            }
            close()
            // ردود سريعة: ٤ جمل قصيرة ورا بعض بأقل من ٨ ثواني، من ثلاثة على الأقل
            val all = k.cam.flatMap { p -> k.utts[p].filter { it[1] - it[0] >= 0.5 }.map { p to it } }.sortedBy { it.second[0] }
            val solo = all.filter { (p, u) -> all.none { (q, v) -> q != p && v[1] - v[0] > u[1] - u[0] && min(u[1], v[1]) - max(u[0], v[0]) > (u[1] - u[0]) * 0.7 } }
            for (i in 0..solo.size - 4) {
                val g = solo.subList(i, i + 4)
                if (g.any { it.second[1] - it.second[0] > 3.0 } || g.map { it.first }.distinct().size < 3) continue
                if ((1..3).any { g[it].first == g[it - 1].first } || g[3].second[1] - g[0].second[0] > 8.0) continue
                rs.add(doubleArrayOf(g[0].second[0], g[3].second[1]))
            }
            val joined = ArrayList<DoubleArray>()
            for (r in rs.sortedBy { it[0] }) { val l = joined.lastOrNull(); if (l != null && r[0] <= l[1] + 1.5) l[1] = max(l[1], r[1]) else joined.add(r.copyOf()) }
            for (r in joined) {
                val s0 = max(a, r[0] + cfg.togetherAfter); val e = min(b, r[1])
                if (e - s0 >= 1.5) everyone(k, hasWide, cfg, s0, e, "group")?.let { tops.add(it) }
            }
        }
        // واحد بمايك بدون كاميرا ماخد الحكي لحاله
        for (p in k.off) for (u in k.utts[p]) {
            val s0 = max(a, u[0] - 0.15); val e = min(b, u[1])
            if (e - s0 < max(2.0, cfg.take) || k.cam.sumOf { k.secs(it, s0, e) } > (e - s0) * 0.25) continue
            if (tops.any { it.start < e && it.end > s0 }) continue
            everyone(k, hasWide, cfg, s0, e, "offcam")?.let { tops.add(it) }
        }
        return lay(list, tops, cfg.minShot)
    }

    /** ١٠. لقطة مشتركة (اثنين أو الكل) طويلة → كل ١٢ ث لقطة على الأقوى حكي، وبترجع */
    private fun longShared(list: List<PodShot>, k: Talk, cfg: Cfg): MutableList<PodShot> {
        if (k.cam.size < 2) return list.toMutableList()
        val tops = ArrayList<PodShot>()
        var prev = -1
        for (sh in list) {
            if ((sh.type != PodShot.MULTI && sh.type != PodShot.WIDE) || sh.why == "silence-wide") continue
            val who = if (sh.type == PodShot.MULTI) sh.others.toList() else k.cam
            var x = sh.start + SHARED
            while (x + SOLO + 3.0 <= sh.end) {
                // بداية جملة حقيقية قريبة من الموعد، وإلا اللي بيحكي أكثر بوقتها. إذا متعادلين تقريبًا: بالدور
                val near = who.flatMap { p -> k.utts[p].filter { it[0] >= x - 2 && it[0] <= x + 3 && it[1] - it[0] >= 1.5 }.map { p to it } }
                val pick = near.filter { it.first != prev }.maxByOrNull { it.second[1] - it.second[0] } ?: near.firstOrNull()
                val s = (pick?.let { it.second[0] - 0.15 } ?: x).coerceIn(sh.start + 5.0, sh.end - SOLO - 2.0)
                val p = pick?.first ?: who.sortedByDescending { k.secs(it, s, s + SOLO) }.let { o ->
                    if (o[0] == prev && k.secs(o[1], s, s + SOLO) >= k.secs(o[0], s, s + SOLO) * 0.7) o[1] else o[0]
                }
                tops.add(full(p, s, s + SOLO, "break", "solo"))
                prev = p; x = s + SOLO + SHARED
            }
        }
        return lay(list, tops, 1.0)
    }
    private const val SHARED = 12.0
    private const val SOLO = 4.0

    /** ١١. كسر الملل: لقطة على المستمع بالكلام الطويل، عند وقفة قريبة من الموعد، وبتدور على المستمعين */
    private fun breaks(list: List<PodShot>, k: Talk, hasWide: Boolean, cfg: Cfg, a: Double): MutableList<PodShot> {
        val tops = ArrayList<PodShot>()
        val shown = HashMap<Int, Double>()
        var lastAll = a
        for (sh in list.sortedBy { it.start }) {
            if (sh.type == PodShot.MULTI || sh.type == PodShot.WIDE) lastAll = sh.end
            if (sh.type != PodShot.FULL || sh.tag == "break" || sh.dur < cfg.breakEvery * 1.3) continue
            val others = k.cam.filter { k.camOf[it] != k.camOf[sh.main] }
            var x = sh.start + cfg.breakEvery
            while (x + cfg.breakLen < sh.end - cfg.minShot) {
                // وقفة بكلامه (ثلث ثانية وأكثر) أقرب إشي للموعد، بحدود ٥ ث
                val us = k.utts[sh.main]
                var s = x
                var best = 5.0
                for (i in 1 until us.size) {
                    val p0 = us[i - 1][1]
                    val d = kotlin.math.abs(p0 - x)
                    if (d < best && p0 > sh.start + cfg.minShot && p0 + cfg.breakLen < sh.end - cfg.minShot) { best = d; s = p0 }
                }
                val e = s + cfg.breakLen
                val all = if (k.cam.size >= 3 && s - lastAll >= ALL_EVERY) everyone(k, hasWide, cfg, s, e, "break-all") else null
                if (all != null) { tops.add(all.also { it.tag = "break" }); lastAll = e }
                else {
                    // اللي ما ظهر كمستمع من زمان؛ وإذا متساويين اللي حكى آخر مرة
                    val l = others.minWithOrNull(compareBy<Int>({ shown[it] ?: -1.0 }, { -(k.lastBefore(it, s) ?: -1.0) })) ?: break
                    shown[l] = s
                    tops.add(full(l, s, e, "break", "break"))
                }
                x = e + cfg.breakEvery
            }
        }
        return lay(list, tops, 1.0)
    }
    private const val ALL_EVERY = 180.0

    /**
     * ١٢. أول مرة كل كاميرا بتطلع (بأول دقيقة ونص): بتضل [hold] ثواني حتى لو صار تقسيم أو لقطة مستمع بالنص.
     * بس إذا حدا ثاني أخد الحكي، بنروح عليه بوقته — ولا مرة بنخبّي اللي بيحكي.
     */
    private fun hold(list: List<PodShot>, camOf: IntArray, hold: Double): MutableList<PodShot> {
        val res = list.sortedBy { it.start }.map { it.copy() }.toMutableList()
        val t0 = res.firstOrNull()?.start ?: return res
        val seen = HashSet<Int>()
        var i = 0
        while (i < res.size) {
            val s = res[i++]
            if (s.start > t0 + 90) break
            if (s.type != PodShot.FULL || s.tag == "break" || !seen.add(camOf[s.main])) continue
            val want = s.start + hold
            while (i < res.size && s.end < want) {
                val n = res[i]
                if (n.type == PodShot.FULL && n.tag != "break" && camOf[n.main] != camOf[s.main] || n.why == "reply" || n.why == "offcam") break
                if (n.end <= want + 1.2 || (n.type == PodShot.FULL && camOf[n.main] == camOf[s.main])) { s.end = n.end; res.removeAt(i); continue }
                s.end = want; n.start = want
            }
        }
        return res
    }

    /**
     * ١٣. أول الحلقة وآخرها لقطة للكل. [x0] و[x1] = أول وآخر إشي ظاهر بعد القص.
     * إذا أول (أو آخر) لقطة قصيرة ما بنلمسها: صاحبها أولى.
     */
    fun ends(list: List<PodShot>, an: PodAnalysis, camOf: IntArray, hasWide: Boolean, cfg: Cfg, x0: Double, x1: Double): MutableList<PodShot> {
        val cam = camOf.indices.filter { camOf[it] >= 0 && it < an.active.size }.distinctBy { camOf[it] }
        val res = list.sortedBy { it.start }.map { it.copy() }.toMutableList()
        if (!cfg.ends || cam.size < 2 || x1 - x0 < 20.0) return res
        val k = Talk(an, camOf, cam)
        val f = res.firstOrNull { it.end > x0 + 0.05 } ?: return res
        if (f.type == PodShot.FULL && f.end - x0 >= OPEN + cfg.minShot) everyone(k, hasWide, cfg, f.start, x0 + OPEN, "open")?.let { o -> f.start = o.end; res.add(res.indexOf(f), o) }
        val l = res.lastOrNull { it.start < x1 - 0.05 } ?: return res
        if (l.type == PodShot.FULL && x1 - l.start >= CLOSE + cfg.minShot) everyone(k, hasWide, cfg, x1 - CLOSE, l.end, "close")?.let { o -> l.end = o.start; res.add(res.indexOf(l) + 1, o) }
        return res
    }
    /**
     * الاسم مرة وحدة لكل شخص: بأول لقطة إله بتكفي ليبين الاسم كامل ([secs])، وإذا كلهم أقصر فبأطول وحدة.
     * [kept] = الأجزاء اللي بتضل بعد القص.
     */
    fun nameShots(shots: List<PodShot>, kept: List<DoubleArray>, secs: Double): Set<Int> {
        // الاسم بيبلش مع اللقطة: بنحسب أول جزء ظاهر من بدايتها
        fun seen(s: PodShot) = kept.sumOf { max(0.0, min(it[1], s.end) - max(it[0], s.start)) }
        val by = shots.withIndex().filter { (it.value.type == PodShot.FULL || it.value.type == PodShot.PIP) && seen(it.value) > 0.08 }.groupBy { it.value.main }
        return by.values.mapNotNull { l -> (l.firstOrNull { seen(it.value) >= secs } ?: l.maxByOrNull { seen(it.value) })?.index }.toSet()
    }

    private const val OPEN = 2.5
    private const val CLOSE = 3.0

    /** لقطات ورا بعض لنفس الكاميرا (حتى لو شخص ثاني على نفس الكاميرا) = لقطة وحدة */
    private fun merge(list: List<PodShot>): MutableList<PodShot> {
        val res = ArrayList<PodShot>()
        for (x in list.sortedBy { it.start }) {
            if (x.end - x.start <= 1e-4) continue
            val l = res.lastOrNull()
            if (l != null && l.same(x) && l.tag == x.tag && kotlin.math.abs(l.end - x.start) < 1e-3) { l.end = x.end; continue }
            res.add(x.copy())
        }
        return res
    }

    /** رقم الكاميرا لكل شخص من الإعداد (نفس الجهاز = نفس الرقم) */
    fun camOf(setup: PodSetup, hasCam: (Int) -> Boolean): IntArray {
        val devs = ArrayList<String>()
        return IntArray(setup.people.size) { i ->
            val dev = setup.people[i].camDev
            if (dev.isEmpty() || !hasCam(i)) -1 else { var k = devs.indexOf(dev); if (k < 0) { devs.add(dev); k = devs.size - 1 }; k }
        }
    }
}
