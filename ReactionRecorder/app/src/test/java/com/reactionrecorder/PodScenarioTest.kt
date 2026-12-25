package com.reactionrecorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** سيناريوهات الحوار اللي فوق القاعدة الأساسية (طبقات PodPlan): واحد لكل حالة من مراجعة 2026-12-24 */
class PodScenarioTest {
    private val fs = 0.05
    private val seg = ArrayList<Triple<Int, Double, Double>>()
    private fun say(p: Int, a: Double, b: Double) { seg += Triple(p, a, b) }
    private fun an(n: Int, dur: Double): PodAnalysis {
        val len = Math.round(dur / fs).toInt()
        val act = Array(n) { BooleanArray(len) }
        for ((p, a, b) in seg) for (i in Math.round(a / fs).toInt() until minOf(len, Math.round(b / fs).toInt())) act[p][i] = true
        return PodAnalysis(fs, act, FloatArray(n) { -20f }, dur)
    }
    private val def = PodPlan.Cfg(together = "both")
    /** قالب صاحب البرنامج */
    private val own = PodPlan.Cfg(pace = "calm", together = "both", togetherAfter = 2.0, firstHold = 6.5)
    private fun cams(n: Int) = IntArray(n) { it }

    private fun plan(n: Int, dur: Double, cfg: PodPlan.Cfg, wide: Boolean = false, cam: IntArray = cams(n)): List<PodShot> {
        val r = PodPlan.plan(an(n, dur), cam, wide, cfg, 0.0, dur)
        assertEquals(0.0, r.first().start, 1e-6); assertEquals(dur, r.last().end, 1e-6)
        for (k in 1 until r.size) assertEquals(show(r), r[k - 1].end, r[k].start, 1e-6)
        assertTrue(show(r), r.all { it.dur >= 0.95 })
        assertTrue("مربع عائم", r.none { it.type == PodShot.PIP })
        return r
    }
    private fun show(r: List<PodShot>) = r.joinToString(" | ") { "%.1f-%.1f %s%s".format(java.util.Locale.US, it.start, it.end, when (it.type) { PodShot.FULL -> "ABCDEF"[it.main].toString(); PodShot.WIDE -> "WIDE"; else -> it.others.joinToString("+") { o -> "ABCDEF"[o].toString() } }, "(${it.why})") }
    private fun at(r: List<PodShot>, t: Double) = r.first { t >= it.start && t < it.end }
    private fun on(r: List<PodShot>, t: Double, p: Int) { val s = at(r, t); assertTrue("$t: ${show(r)}", s.type == PodShot.FULL && s.main == p) }
    private fun all(r: List<PodShot>, t: Double, n: Int) { val s = at(r, t); assertTrue("$t: ${show(r)}", s.type == PodShot.MULTI && s.others.size == n) }

    // ── أول ظهور
    @Test fun introsEverybodyIsSeen() {
        for (i in 0..3) say(i, i * 3.1, i * 3.1 + 3.0); say(0, 12.6, 40.0)
        for (c in listOf(def, PodPlan.Cfg(together = "both", firstHold = 5.0), own)) { val r = plan(4, 40.0, c); for (i in 0..3) on(r, i * 3.1 + 1.8, i) }
    }
    @Test fun holdOnlyDelaysSplitsNeverSpeakers() {
        say(0, 0.0, 6.0); say(1, 2.0, 5.0); say(1, 6.2, 30.0)
        val r = plan(2, 30.0, PodPlan.Cfg(together = "both", firstHold = 5.0))
        assertTrue(show(r), r.none { it.type == PodShot.MULTI && it.start < 5.0 }); on(r, 8.0, 1)
        seg.clear(); say(0, 0.0, 3.0); say(1, 3.2, 30.0)
        on(plan(2, 30.0, own), 4.0, 1)
    }

    // ── شخصين
    @Test fun guestThinksBeforeAnswering() {
        say(0, 0.0, 12.0); say(1, 18.0, 40.0)
        for (c in listOf(def, own)) for (w in listOf(false, true)) { val r = plan(2, 40.0, c, w); on(r, 12.5, 0); on(r, 13.5, 1); on(r, 17.0, 1); assertEquals(show(r), 2, r.size) }
        // «اممم» بالنص ما بتخرّب
        say(1, 14.5, 15.2); on(plan(2, 40.0, def), 13.5, 1)
    }
    @Test fun longSilenceStillGoesWide() {
        say(0, 0.0, 12.0); say(1, 26.0, 40.0)
        assertEquals(PodShot.WIDE, at(plan(2, 40.0, def, true), 20.0).type)
        on(plan(2, 40.0, def), 20.0, 1) // بلا عامة: اللي رح يحكي
    }
    @Test fun samePersonPausingKeepsTheCamera() {
        say(0, 0.0, 12.0); say(0, 18.0, 40.0)
        assertEquals(1, plan(2, 40.0, def).size)
    }
    @Test fun oneWordAnswerIsSeen() {
        say(0, 0.0, 15.0); say(1, 15.8, 16.3); say(0, 17.2, 40.0)
        for (c in listOf(def, own)) { val r = plan(2, 40.0, c); on(r, 16.0, 1); on(r, 18.0, 0); on(r, 14.0, 0) }
    }
    @Test fun shortQuestionIsSeenEvenInCalm() {
        say(0, 0.0, 7.0); say(1, 7.0, 25.0); say(0, 25.3, 26.7); say(1, 27.0, 40.0)
        for (c in listOf(def, own)) { val r = plan(2, 40.0, c); on(r, 26.0, 0); on(r, 29.0, 1) }
    }
    @Test fun nodsStillNeverMoveTheCamera() {
        say(0, 0.0, 40.0); for (x in listOf(8.0, 14.0, 21.0, 30.0)) say(1, x, x + 0.6)
        assertEquals(1, plan(2, 40.0, def).size)
    }
    @Test fun longDebateBreathes() {
        say(0, 0.0, 75.0); say(1, 15.0, 90.0)
        for (c in listOf(def, own)) {
            val r = plan(2, 90.0, c)
            assertTrue(show(r), r.filter { it.type == PodShot.MULTI }.all { it.dur <= 20.0 })
            val solo = r.filter { it.why == "solo" }
            assertTrue(show(r), solo.size >= 2 && solo.map { it.main }.distinct().size == 2)
        }
    }

    // ── كلام طويل
    @Test fun breaksLandOnPausesAndRotate() {
        var x = 0.0
        while (x < 200.0) { say(0, x, minOf(200.0, x + 7.2)); x += 8.0 }
        say(1, 7.3, 7.9); say(2, 23.3, 23.9)
        val br = plan(3, 200.0, PodPlan.Cfg(breakEvery = 45)).filter { it.tag == "break" }
        assertTrue(br.size >= 3)
        for (k in 1 until br.size) assertTrue(show(br), br[k].main != br[k - 1].main)
        assertEquals("آخر واحد حكى أول", 2, br[0].main)
        for (b in br) assertEquals(show(br), 7.2, b.start % 8.0, 0.11)
    }
    @Test fun everyFewMinutesEveryoneIsShown() {
        say(0, 0.0, 420.0)
        val c = PodPlan.Cfg(together = "both", breakEvery = 45)
        assertTrue(plan(3, 420.0, c).count { it.why == "break-all" } == 2)
        assertTrue(plan(3, 420.0, c, true).any { it.why == "break-all" && it.type == PodShot.WIDE })
        assertTrue(plan(3, 420.0, PodPlan.Cfg(breakEvery = 45)).none { it.type != PodShot.FULL }) // التقسيم ممنوع
        assertEquals(1, plan(3, 420.0, def).size) // مطفي
    }

    // ── ثلاثة وأكثر
    @Test fun threeAtOnceShowsAll() {
        say(0, 0.0, 27.0); say(1, 15.0, 27.0); say(2, 15.0, 50.0)
        for (c in listOf(def, own)) { val r = plan(3, 50.0, c); all(r, 19.0, 3); all(r, 25.0, 3); on(r, 35.0, 2) }
        assertEquals(PodShot.WIDE, at(plan(3, 50.0, def, true), 20.0).type)
        assertTrue(plan(3, 50.0, PodPlan.Cfg()).none { it.type == PodShot.MULTI }) // «بتضل»
    }
    @Test fun groupLaughShowsEveryoneWithTheJoker() {
        say(0, 0.0, 15.0); for (i in 1..3) say(i, 15.0, 21.0); say(0, 21.0, 40.0)
        for (c in listOf(def, own)) { val r = plan(4, 40.0, c); all(r, 19.0, 4); on(r, 30.0, 0) }
    }
    @Test fun oneSecondLaughIsNothing() {
        say(0, 0.0, 40.0); for (i in 1..3) say(i, 15.0, 16.0)
        assertEquals(1, plan(4, 40.0, def).size)
    }
    @Test fun quickRoundDoesNotFlicker() {
        say(0, 0.0, 10.0); for (i in 0 until 12) say((i + 1) % 3, 10.0 + i * 1.5, 11.4 + i * 1.5); say(0, 28.2, 50.0)
        for (c in listOf(def, own)) { val r = plan(3, 50.0, c); all(r, 15.0, 3); assertTrue(show(r), r.size <= 6); on(r, 40.0, 0) }
    }
    @Test fun twoArguingInAGroupStayTheTwo() {
        say(0, 0.0, 25.0); say(1, 10.0, 25.0); say(2, 26.0, 45.0)
        val r = plan(3, 45.0, def); assertEquals(setOf(0, 1), at(r, 17.0).others.toSet()); on(r, 35.0, 2)
    }
    @Test fun normalTurnsOfThreeAreNotAGroup() {
        say(0, 0.0, 8.0); say(1, 8.2, 13.0); say(2, 13.2, 17.0); say(0, 17.2, 21.5); say(1, 21.7, 40.0)
        assertTrue(plan(3, 40.0, def).all { it.type == PodShot.FULL })
    }
    @Test fun talkerWithoutCamera() {
        say(0, 0.0, 15.0); say(2, 15.0, 30.0); say(1, 30.0, 45.0)
        val cam = intArrayOf(0, 1, -1)
        all(plan(3, 45.0, def, cam = cam), 20.0, 2)
        val w = plan(3, 45.0, def, true, cam); assertEquals(PodShot.WIDE, at(w, 16.5).type); assertEquals(PodShot.WIDE, at(w, 25.0).type); on(w, 35.0, 1)
        // اثنين على كاميرا وحدة + واحد بلا كاميرا
        seg.clear(); say(0, 0.0, 10.0); say(1, 10.0, 15.0); say(3, 15.0, 30.0); say(2, 30.0, 45.0)
        val r = plan(4, 45.0, def, cam = intArrayOf(0, 0, 1, -1)); all(r, 20.0, 2); on(r, 40.0, 2)
    }
    @Test fun moreThanFourShowsTheLastFour() {
        for (i in 0..5) say(i, i * 5.0, i * 5.0 + 5.0); for (i in 3..5) say(i, 40.0, 50.0); say(1, 33.0, 39.0); say(5, 50.0, 60.0)
        val s = at(plan(6, 60.0, def), 45.0)
        assertEquals(PodShot.MULTI, s.type); assertEquals(listOf(1, 3, 4, 5), s.others.toList())
    }

    // ── أول الحلقة وآخرها والأسماء
    @Test fun openingAndClosing() {
        say(0, 0.0, 30.0); say(1, 30.0, 60.0)
        val a = an(2, 60.0); val p = plan(2, 60.0, def)
        val r = PodPlan.ends(p, a, cams(2), false, def, 1.4, 59.0)
        assertEquals("open", r.first().why); assertEquals(3.9, r.first().end, 1e-6); assertEquals("close", r.last().why); assertEquals(56.0, r.last().start, 1e-6)
        for (k in 1 until r.size) assertEquals(r[k - 1].end, r[k].start, 1e-6)
        assertEquals(PodShot.WIDE, PodPlan.ends(p, a, cams(2), true, def, 0.0, 60.0).first().type)
        assertEquals(p.size, PodPlan.ends(p, a, cams(2), false, PodPlan.Cfg(together = "both", ends = false), 0.0, 60.0).size)
        assertEquals(p.size, PodPlan.ends(p, a, cams(2), false, PodPlan.Cfg(), 0.0, 60.0).size) // التقسيم ممنوع
    }
    @Test fun openingNeverHidesAShortFirstSpeaker() {
        for (i in 0..3) say(i, i * 3.1, i * 3.1 + 3.0); say(0, 12.6, 40.0)
        val r = PodPlan.ends(plan(4, 40.0, def), an(4, 40.0), cams(4), false, def, 0.0, 40.0)
        on(r, 1.0, 0)
    }
    @Test fun nameWaitsForAShotLongEnough() {
        fun s(a: Double, b: Double, p: Int) = PodShot(a, b, PodShot.FULL, p, IntArray(0))
        val l = listOf(s(0.0, 1.3, 1), s(1.3, 9.0, 0), s(9.0, 12.0, 1), s(12.0, 13.0, 2), s(13.0, 20.0, 1))
        assertEquals(setOf(1, 2, 3), PodPlan.nameShots(l, listOf(doubleArrayOf(0.0, 20.0)), 2.0))
        assertEquals(setOf(1, 3, 4), PodPlan.nameShots(l, listOf(doubleArrayOf(0.0, 9.0), doubleArrayOf(11.0, 20.0)), 2.0))
    }

    /** أي حوار عشوائي: بلا فراغات، بلا تداخل، بلا لقطات أقصر من ثانية، واللي بيحكي لحاله ٤ ث بيبان */
    @Test fun randomTalksAlwaysMakeSense() {
        for (seed in 1..60) {
            val rnd = java.util.Random(seed.toLong()); val n = 2 + rnd.nextInt(4); seg.clear()
            var x = 0.0; val solo = ArrayList<Triple<Int, Double, Double>>()
            while (x < 180.0) {
                val p = rnd.nextInt(n); val d = listOf(0.4, 1.0, 1.8, 4.5, 9.0, 25.0)[rnd.nextInt(6)] * (0.8 + rnd.nextDouble() * 0.4)
                say(p, x, x + d)
                val over = rnd.nextInt(4) == 0
                if (over) say((p + 1) % n, x + d * 0.3, x + d) else if (d >= 4.0) solo += Triple(p, x, x + d)
                x += d + listOf(0.0, 0.2, 0.6, 3.0)[rnd.nextInt(4)]
            }
            for (c in listOf(def, own, PodPlan.Cfg(pace = "lively", together = "both", firstHold = 5.0, breakEvery = 30), PodPlan.Cfg(together = "stay", breakEvery = 45))) for (w in listOf(false, true)) {
                val r = plan(n, x + 5.0, c, w)
                for ((p, a, b) in solo) {
                    val seen = r.sumOf { s -> if (s.type == PodShot.WIDE || s.main == p || p in s.others) maxOf(0.0, minOf(b, s.end) - maxOf(a, s.start)) else 0.0 }
                    assertTrue("seed $seed ${"ABCDEF"[p]} $a-$b seen $seen: ${show(r)}", seen > 0.8)
                }
            }
        }
        assertFalse(seg.isEmpty())
    }
}
