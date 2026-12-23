package com.reactionrecorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** اللي بتعمله غرفة التحكم وقت التسجيل لازم يوصل للمونتاج: الإيقاف المؤقت وكتم المايك */
class PodHandOffTest {
    private fun data(vlog: Boolean): PodStudio.Data {
        val setup = PodSetup().also { it.vlog = vlog; it.people.add(PodPerson("أ", "cam", "cam")) }
        val an = PodAnalysis(0.05, arrayOf(BooleanArray(1200) { true }), FloatArray(1) { -20f }, 60.0)
        return PodStudio.Data(SessionInfo("p1"), setup, an, null, null, emptyList()).also { it.pauses = listOf(20.0 to 30.0) }
    }

    @Test
    fun pauseIsCutInPodcastEpisodeAndReel() {
        for (vlog in listOf(false, true)) {
            val d = data(vlog)
            val ep = PodStudio.newEpisode(d)
            assertEquals(1, ep.cuts.count { it.kind == PCut.PAUSE })
            val segs = PodStudio.keepSegs(d, ep)
            assertTrue("الإيقاف ما انقص (vlog=$vlog): ${segs.map { it.toList() }}", segs.none { it[0] < 29.9 && it[1] > 20.1 })
            assertEquals(50.0, segs.sumOf { it[1] - it[0] }, 0.01)
            // بترجّعه من المونتاج → بيرجع الوقت كامل
            ep.cuts.clear()
            assertEquals(60.0, PodStudio.keepSegs(d, ep).sumOf { it[1] - it[0] }, 0.01)
        }
        val reel = PodStudio.newReel(data(false), 10.0, 40.0, "", "", 30f)
        assertTrue(reel.cuts.any { it.kind == PCut.PAUSE })
    }

    @Test
    fun mutedMicIsNotPicked() {
        val p = PodPerson("أ", "cam", "mic")
        val all = { _: String -> true }
        assertEquals("mic", PodcastAnalyzer.pickMic(p, all, all))
        assertEquals("cam", PodcastAnalyzer.pickMic(p, all) { it != "mic" })
        // مايكه مكتوم وما في غيره: بنضل نعرف منه مين بيحكي (والخلط بيتركه)
        assertEquals("mic", PodcastAnalyzer.pickMic(p, { it == "mic" }) { false })
        // ملف المايك ما وصل → كاميرته
        assertEquals("cam", PodcastAnalyzer.pickMic(p, { it == "cam" }, all))
    }

    @Test
    fun mutedPersonDoesNotLowerTheOthers() {
        val talking = setOf(1)
        // شخص 1 بيحكي ومايكه مسموع → مايك 0 بيوطى
        assertEquals(0.35f, PodcastAnalyzer.micLevel(listOf(0), setOf(0, 1), { it in talking }, 0.35f), 0f)
        // شخص 1 مكتوم: مايك 0 هو الوحيد اللي سامعه → ما بيوطى
        assertEquals(1f, PodcastAnalyzer.micLevel(listOf(0), setOf(0), { it in talking }, 0.35f), 0f)
        assertEquals(1f, PodcastAnalyzer.micLevel(listOf(1), setOf(0, 1), { it in talking }, 0.35f), 0f)
    }

    /** بالوقفات: المايك الساكت بيضل واطي (ما بينفتح ويعمل صدى)، واللي كان بيحكي بيضل مفتوح */
    @Test
    fun micsStayPutInPauses() {
        val all = setOf(0, 1); val nobody = { _: Int -> false }
        assertEquals(0.15f, PodcastAnalyzer.micLevel(listOf(0), all, nobody, 0.15f, prev = 0.15f), 0f)
        assertEquals(1f, PodcastAnalyzer.micLevel(listOf(1), all, nobody, 0.15f, prev = 1f), 0f)
        assertEquals(1f, PodcastAnalyzer.micLevel(listOf(0), all, { it == 0 }, 0.15f, prev = 0.15f), 0f)
        assertEquals(PodSetup.DUCK, PodSetup.fromJson(org.json.JSONObject("{\"duck\":0.35}")).duck, 0f)
        assertEquals(PodSetup.DUCK, PodSetup.fromJson(org.json.JSONObject("{}")).duck, 0f)
    }
}
