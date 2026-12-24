package com.reactionrecorder

import kotlin.math.max
import kotlin.math.min

/**
 * المراجعة السريعة: بدل ما تحضر الحلقة كلها، بس اللحظات اللي بدها رأيك.
 *  • OOPS ✖ علامة غلطة وقت التسجيل → نقص من بداية الجملة لحد ما رجع حكى؟
 *  • STAR ⭐ لحظة حلوة → نعمل منها ريل؟
 *  • WRONG حدا بيحكي لحاله ومش ظاهر → نقلب عليه؟
 *  • BOTH اثنين بيحكوا مع بعض → مين يظهر؟
 * منطق خالص (بدون أندرويد)؛ الشاشة بـ QuickReview.
 */
object PodReview {
    const val OOPS = "oops"; const val STAR = "star"; const val WRONG = "wrong"; const val BOTH = "both"

    /** [a,b] = الجزء المقصود. shown = اللي ظاهر هلأ، who = اللي ممكن يظهروا بداله، hear = مايك مين نسمع */
    class Item(val kind: String, val t: Double, var a: Double, var b: Double, val shown: Int, val who: List<Int>, val hear: Int, val lo: Double = 0.0) {
        val key get() = "$kind:${Math.round(t * 10)}"
    }

    private const val MIN_RUN = 2.0
    const val MAX_MOMENTS = 40

    /** @param camOf رقم كاميرا كل شخص (-1 = بدون)؛ @param shotsToo false = فلوق أو شاشة مقسومة طول الوقت: العلامات بس */
    fun items(an: PodAnalysis, shots: List<PodShot>, markers: List<PMarker>, cuts: List<PCut>, camOf: IntArray, a: Double, b: Double, shotsToo: Boolean): List<Item> {
        val out = ArrayList<Item>()
        fun gone(t: Double) = cuts.any { t >= it.a && t < it.b }
        for (m in markers) {
            if (m.t < a || m.t > b || gone(m.t)) continue
            val near = shots.firstOrNull { m.t >= it.start && m.t < it.end }?.main ?: 0
            if (m.kind == "star") {
                val s0 = speechStart(an, m.t - 6, a, 14.0) ?: max(a, m.t - 15); val s1 = pauseAfter(an, m.t + 4, b, 12.0) ?: min(b, m.t + 10)
                if (s1 - s0 >= 3) out += Item(STAR, m.t, s0, s1, near, emptyList(), loudest(an, s0, s1, near))
            } else {
                // ما بنرجع لورا لجزء مقصوص أصلًا (إيقاف مؤقت، سكتة…)
                val lo = max(a, cuts.filter { it.b <= m.t }.maxOfOrNull { it.b } ?: a)
                val s0 = speechStart(an, m.t - 1, lo, 20.0) ?: max(lo, m.t - 8); val s1 = speechResumes(an, m.t, b, 6.0)
                if (s1 - s0 >= 0.3) out += Item(OOPS, m.t, s0, s1, near, emptyList(), loudest(an, s0, s1, near), lo)
            }
        }
        if (shotsToo) {
            val moments = ArrayList<Item>()
            for (sh in shots) {
                if (sh.type != PodShot.FULL || sh.locked || sh.tag == "break" || sh.tag == "manual" || sh.dur < MIN_RUN) continue
                val cam = camOf.getOrElse(sh.main) { -1 }
                val others = an.active.indices.filter { p -> camOf.getOrElse(p) { -1 }.let { it >= 0 && it != cam } }
                if (others.isEmpty()) continue
                val mine = an.active.indices.filter { camOf.getOrElse(it) { -1 } == cam }
                val x0 = max(a, sh.start); val x1 = min(b, sh.end)
                for (q in others.distinctBy { camOf[it] }) { // شخصين على نفس الكمرة = سؤال واحد
                    // لحاله، واللي ظاهر ساكت
                    for (r in runs(an, x0, x1) { f -> on(an, q, f) && mine.none { on(an, it, f) } })
                        moments += Item(WRONG, r[0], r[0], r[1], sh.main, listOf(q), q)
                    for (r in runs(an, x0, x1) { f -> on(an, q, f) && mine.any { on(an, it, f) } })
                        moments += Item(BOTH, r[0], r[0], r[1], sh.main, listOf(q), q)
                }
            }
            // الأطول أهم؛ والمحذوف ما بيهم
            out += moments.filter { !gone((it.a + it.b) / 2) }.sortedByDescending { (it.b - it.a) * (if (it.kind == WRONG) 2 else 1) }.take(MAX_MOMENTS)
        }
        return out.sortedBy { it.t }
    }

    private fun on(an: PodAnalysis, p: Int, f: Int): Boolean { val r = an.active.getOrNull(p) ?: return false; return f in r.indices && r[f] }

    /** فترات الشرط متحقق فيها (فراغ أقل من 0.4ث ما بيقطعها) وطولها MIN_RUN على الأقل */
    private fun runs(an: PodAnalysis, a: Double, b: Double, ok: (Int) -> Boolean): List<DoubleArray> {
        val fs = an.frameSec; val gap = (0.4 / fs).toInt()
        val res = ArrayList<DoubleArray>(); var s = -1; var last = -1
        val f1 = min(an.frames, (b / fs).toInt())
        fun close() { if (s >= 0 && (last + 1 - s) * fs >= MIN_RUN) res += doubleArrayOf(s * fs, (last + 1) * fs); s = -1 }
        for (f in max(0, (a / fs).toInt()) until f1) {
            if (ok(f)) { if (s < 0) s = f; last = f } else if (s >= 0 && f - last > gap) close()
        }
        close()
        return res
    }

    private fun anyone(an: PodAnalysis, f: Int) = an.active.indices.any { on(an, it, f) }

    /** بداية الجملة اللي قبل t: أول كلام بعد وقفة نص ثانية (بنرجع لورا max ثانية بالكثير). null = ما في وقفة */
    private fun speechStart(an: PodAnalysis, t: Double, lo: Double, back: Double): Double? {
        val fs = an.frameSec; val need = (0.5 / fs).toInt(); var quiet = 0
        var f = min(an.frames - 1, (t / fs).toInt()); val end = max(0, (max(lo, t - back) / fs).toInt())
        while (f >= 0 && !anyone(an, f)) f-- // إحنا بوقفة: بنرجع للجملة اللي قبلها
        while (f >= end) {
            if (anyone(an, f)) quiet = 0 else if (++quiet >= need) return max(lo, (f + need) * fs - 0.1)
            f--
        }
        return if (end == 0 || max(lo, t - back) <= lo + 1e-6) lo else null
    }

    private fun pauseAfter(an: PodAnalysis, t: Double, hi: Double, fwd: Double): Double? {
        val fs = an.frameSec; val need = (0.5 / fs).toInt(); var quiet = 0
        for (f in max(0, (t / fs).toInt()) until min(an.frames, (min(hi, t + fwd) / fs).toInt())) if (anyone(an, f)) quiet = 0 else if (++quiet >= need) return min(hi, (f - need + 1) * fs + 0.2)
        return null
    }

    /** بعد العلامة: أول كلام بعد وقفة (الإعادة). ما في وقفة قريبة → عند العلامة نفسها */
    private fun speechResumes(an: PodAnalysis, t: Double, hi: Double, fwd: Double): Double {
        val fs = an.frameSec; val need = (0.4 / fs).toInt(); var quiet = 0
        for (f in max(0, (t / fs).toInt()) until min(an.frames, (min(hi, t + fwd) / fs).toInt())) {
            if (!anyone(an, f)) quiet++ else { if (quiet >= need) return max(t, f * fs - 0.15); quiet = 0 }
        }
        return min(hi, t)
    }

    private fun loudest(an: PodAnalysis, a: Double, b: Double, or: Int): Int {
        val fs = an.frameSec
        val n = an.active.indices.map { p -> (max(0, (a / fs).toInt()) until min(an.frames, (b / fs).toInt())).count { on(an, p, it) } }
        return n.indices.maxByOrNull { n[it] }?.takeIf { n[it] > 0 } ?: or
    }

    // ───────── الجواب ─────────

    /** قص الجزء (بيرجع من «تراجع» أو من الخط الزمني) */
    fun cut(p: PodProject, it: Item) {
        p.cuts.removeAll { c -> c.kind == PCut.MANUAL && c.ref == refOf(it) }
        p.cuts.add(PCut(it.a, it.b, PCut.MANUAL, true, refOf(it)))
        p.cuts.sortBy { c -> c.a }
    }

    private fun refOf(it: Item) = Math.round(it.t * 10).toInt()

    /** يظهر هدول بهالجزء (واحد = بملء الشاشة، أكثر = مع بعض). مثبّت: إعادة المونتاج ما بتغيّره */
    fun show(p: PodProject, it: Item, who: List<Int>) {
        val a = max(p.a, it.a - 0.15); val b = max(it.b, a + 1.2)
        val sh = if (who.size == 1) PodShot(a, b, PodShot.FULL, who[0], IntArray(0)) else PodShot(a, b, PodShot.MULTI, who.min(), who.sorted().toIntArray())
        sh.locked = true; sh.tag = "manual"
        p.shots = PodEngine.tidy(PodEngine.overlay(p.shots, listOf(sh)))
    }

    /** السكتات بعد ما نشيل منها اللي مقصوص أصلًا (سكتة نصها إيقاف مؤقت: بنسأل عن الباقي بس) */
    fun gapsLeft(gaps: List<PCut>, cuts: List<PCut>, minLen: Double): List<PCut> = gaps.flatMap { g ->
        PodEngine.keepSegments(g.a, g.b, cuts).filter { it[1] - it[0] >= minLen }.map { PCut(it[0], it[1], PCut.GAP) }
    }

    fun left(all: List<Item>, done: Set<String>) = all.filter { it.key !in done }
}
