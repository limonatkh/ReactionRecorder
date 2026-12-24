package com.reactionrecorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** المراجعة السريعة: شو بينسأل عنه، وشو بيصير لما تجاوب */
class PodReviewTest {
    private val fs = 0.05
    private fun lane(sec: Double, vararg r: Pair<Double, Double>) = BooleanArray((sec / fs).toInt()) { i -> r.any { i * fs >= it.first && i * fs < it.second } }
    private fun an(sec: Double, vararg lanes: BooleanArray) = PodAnalysis(fs, arrayOf(*lanes), FloatArray(lanes.size) { -20f }, sec)
    private fun full(a: Double, b: Double, p: Int) = PodShot(a, b, PodShot.FULL, p, IntArray(0))
    private val twoCams = intArrayOf(0, 1)

    @Test
    fun mistakeIsCutFromTheSentenceStartToTheRetake() {
        // جملة غلط 10–18، علامة عند 19، الإعادة من 21
        val an = an(60.0, lane(60.0, 0.0 to 8.0, 10.0 to 18.0, 21.0 to 40.0))
        val it = PodReview.items(an, listOf(full(0.0, 60.0, 0)), listOf(PMarker(19.0, "oops")), emptyList(), intArrayOf(0), 0.0, 60.0, true).single()
        assertEquals(PodReview.OOPS, it.kind)
        assertEquals(9.9, it.a, 0.15); assertEquals(20.85, it.b, 0.15)
        val p = PodProject("episode", PodProject.EPISODE)
        PodReview.cut(p, it); it.a -= 2; PodReview.cut(p, it) // عدّل وقص كمان مرة: قص واحد مش اثنين
        assertEquals(1, p.cuts.size); assertEquals(7.9, p.cuts[0].a, 0.15)
        // بعد ما انقصت ما بترجع تنسأل
        assertTrue(PodReview.items(an, listOf(full(0.0, 60.0, 0)), listOf(PMarker(19.0, "oops")), p.cuts, intArrayOf(0), 0.0, 60.0, true).isEmpty())
    }

    @Test
    fun mistakeMarkedWhileStillTalking() {
        val an = an(60.0, lane(60.0, 0.0 to 50.0))
        val it = PodReview.items(an, listOf(full(0.0, 60.0, 0)), listOf(PMarker(30.0, "oops")), emptyList(), intArrayOf(0), 0.0, 60.0, true).single()
        assertEquals(22.0, it.a, 0.1); assertEquals(30.0, it.b, 0.1) // ما في وقفة: آخر 8 ثواني
    }

    @Test
    fun starBecomesAWholeReelRange() {
        val an = an(120.0, lane(120.0, 40.0 to 55.0, 56.0 to 70.0))
        val it = PodReview.items(an, listOf(full(0.0, 120.0, 0)), listOf(PMarker(58.0, "star")), emptyList(), intArrayOf(0), 0.0, 120.0, true).single()
        assertEquals(PodReview.STAR, it.kind); assertTrue("${it.a}..${it.b}", it.a in 37.0..56.0 && it.b in 69.5..70.6)
    }

    @Test
    fun someoneTalkingOffScreen() {
        val an = an(60.0, lane(60.0, 0.0 to 20.0, 30.0 to 60.0), lane(60.0, 20.0 to 26.0, 40.0 to 40.8))
        val shots = listOf(full(0.0, 60.0, 0))
        val it = PodReview.items(an, shots, emptyList(), emptyList(), twoCams, 0.0, 60.0, true).single() // «آه» عند 40 ما بتنسأل
        assertEquals(PodReview.WRONG, it.kind); assertEquals(listOf(1), it.who); assertEquals(0, it.shown)
        assertEquals(20.0, it.a, 0.1); assertEquals(26.0, it.b, 0.1)
        val p = PodProject("episode", PodProject.EPISODE).also { x -> x.shots = shots.map { s -> s.copy() }.toMutableList() }
        PodReview.show(p, it, listOf(1))
        assertEquals(listOf(0, 1, 0), p.shots.map { s -> s.main }); assertTrue(p.shots[1].locked)
        assertEquals(60.0, p.shots.sumOf { s -> s.dur }, 1e-6)
        // بعد الجواب ما في سؤال ثاني
        assertTrue(PodReview.items(an, p.shots, emptyList(), emptyList(), twoCams, 0.0, 60.0, true).isEmpty())
        // نفس الكمرة، أو الفلوق: ما في سؤال
        assertTrue(PodReview.items(an, shots, emptyList(), emptyList(), intArrayOf(0, 0), 0.0, 60.0, true).isEmpty())
        assertTrue(PodReview.items(an, shots, emptyList(), emptyList(), twoCams, 0.0, 60.0, false).isEmpty())
    }

    @Test
    fun talkingTogetherCanShowBoth() {
        val an = an(30.0, lane(30.0, 0.0 to 30.0), lane(30.0, 10.0 to 15.0))
        val it = PodReview.items(an, listOf(full(0.0, 30.0, 0)), emptyList(), emptyList(), twoCams, 0.0, 30.0, true).single()
        assertEquals(PodReview.BOTH, it.kind)
        val p = PodProject("episode", PodProject.EPISODE).also { x -> x.shots = mutableListOf(full(0.0, 30.0, 0)) }
        PodReview.show(p, it, listOf(0, 1))
        assertEquals(PodShot.MULTI, p.shots[1].type); assertTrue(p.shots.none { s -> s.type == PodShot.PIP })
        assertEquals(setOf("x"), PodReview.left(listOf(it), setOf("x")).map { "x" }.toSet()); assertTrue(PodReview.left(listOf(it), setOf(it.key)).isEmpty())
    }

    @Test
    fun longEpisodeStaysShort() {
        // ساعة فيها 200 مقاطعة: بنسأل عن الأهم بس
        val r = (0 until 200).map { it * 18.0 + 5 to it * 18.0 + 5 + 2.2 + it % 5 }.toTypedArray()
        val an = an(3600.0, lane(3600.0), lane(3600.0, *r))
        val l = PodReview.items(an, listOf(full(0.0, 3600.0, 0)), emptyList(), emptyList(), twoCams, 0.0, 3600.0, true)
        assertEquals(PodReview.MAX_MOMENTS, l.size); assertTrue(l.all { it.b - it.a > 5 }); assertEquals(l.map { it.t }.sorted(), l.map { it.t })
    }

    /** الاقتراح ما بيرجع لجوّا الإيقاف المؤقت */
    @Test
    fun mistakeStopsAtThePause() {
        val cuts = listOf(PCut(12.7, 20.6, PCut.PAUSE, true))
        val it = PodReview.items(an(40.0, lane(40.0)), listOf(full(0.0, 40.0, 0)), listOf(PMarker(27.7, "oops")), cuts, intArrayOf(0), 0.0, 40.0, true).single()
        assertEquals(20.6, it.a, 1e-6); assertEquals(27.7, it.b, 0.05); assertEquals(20.6, it.lo, 1e-6)
    }

    /** سكتة بتلمس جزء مقصوص: الباقي منها بيضل بالقائمة */
    @Test
    fun silencePartlyCutIsStillOffered() {
        val gaps = listOf(PCut(0.3, 12.0, PCut.GAP), PCut(20.0, 22.0, PCut.GAP), PCut(30.0, 31.0, PCut.GAP))
        val cuts = listOf(PCut(0.0, 2.0, PCut.PAUSE, true), PCut(19.0, 21.7, PCut.MANUAL, true))
        val l = PodReview.gapsLeft(gaps, cuts, 0.9)
        assertEquals(listOf(2.0 to 12.0, 30.0 to 31.0), l.map { it.a to it.b }); assertTrue(l.all { it.kind == PCut.GAP })
        assertTrue(PodReview.gapsLeft(gaps, l + cuts, 0.9).isEmpty())
    }

    /** أرقام جلسة حقيقية من الجوال: أول صورة بعد 1.9 ثانية (كانت الحسبة تطلع صفر دايمًا) */
    @Test
    fun firstPictureOfARealSession() {
        val s = SessionInfo("p1798112794171").also { it.startElapsedNs = 4934458657800L; it.endElapsedNs = 4975136467400L }
        val dv = DevInfo("d030940d607a", "أ", "both")
        for (x in listOf(4929924681400L to 251725147662866L, 4940460849800L to 251725160619246L, 4966512509800L to 251725147420093L, 4968938082350L to 251725144773022L)) dv.samples.add(DevSample(x.first, x.second, 5_000_000L))
        val v = org.json.JSONObject("{\"startBoot\":256659449462782,\"first\":256661583550357}")
        assertEquals(1.9, PodStudio.firstPicSec(s, dv, v), 0.03)
        assertEquals(0.0, PodStudio.firstPicSec(s, dv, org.json.JSONObject("{\"startBoot\":256659449462782,\"first\":256659449462782}")), 0.0)
    }

    /** ⭐ على لحظة بدون كلام: قص الصمت ما بيخلي الريل ثانية وحدة */
    @Test
    fun starReelIsNotEatenBySilence() {
        val setup = PodSetup().also { it.people.add(PodPerson("أ", "cam", "cam")) }
        fun reel(l: BooleanArray) = PodStudio.Data(SessionInfo("p1"), setup, an(60.0, l), null, null, emptyList()).let { d -> PodStudio.keepSegs(d, PodStudio.starReel(d, 0.0, 10.0, "أ", "", 30f)).sumOf { it[1] - it[0] } }
        assertEquals(10.0, reel(lane(60.0, 1.0 to 1.4)), 0.01)
        assertTrue(reel(lane(60.0, 0.0 to 4.0, 6.0 to 10.0)) in 7.0..9.5) // فيها كلام: الصمت بينقص عادي
    }

    /** الكمرة بتفتح بعد ما بلّش التسجيل: البودكاست ما بيبلّش بسواد */
    @Test
    fun podcastDoesNotStartBlack() {
        val setup = PodSetup().also { it.people.add(PodPerson("أ", "cam", "cam")) }
        val d = PodStudio.Data(SessionInfo("p1"), setup, an(60.0, lane(60.0, 0.0 to 60.0)), null, null, emptyList()).also { it.vFirst = 1.2 }
        assertEquals(1.3, PodStudio.keepSegs(d, PodStudio.newEpisode(d)).first()[0], 1e-6)
    }
}
