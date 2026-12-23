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

    /** الكمرة بتفتح بعد ما بلّش التسجيل: البودكاست ما بيبلّش بسواد */
    @Test
    fun podcastDoesNotStartBlack() {
        val setup = PodSetup().also { it.people.add(PodPerson("أ", "cam", "cam")) }
        val d = PodStudio.Data(SessionInfo("p1"), setup, an(60.0, lane(60.0, 0.0 to 60.0)), null, null, emptyList()).also { it.vFirst = 1.2 }
        assertEquals(1.3, PodStudio.keepSegs(d, PodStudio.newEpisode(d)).first()[0], 1e-6)
    }
}
