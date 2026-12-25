package com.reactionrecorder.desktop

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** توقيت مايك الكمبيوتر: الانجراف وقت التسجيل، والضبط بالصوت بعده */
class MicTimingTest {
    /** ويندوز وهمي: دفعات كل 60ms، تأخير أساسي 80ms وتذبذب، والبداية متأخرة زيادة 50ms */
    private fun clock(secs: Int, ppm: Double): Pair<MicClock, (Long) -> Double> {
        val rate = 44100; val r = Random(5); val c = MicClock(rate)
        val true0 = 7_000_000_000_000L
        fun real(n: Long) = true0 + n * 1e9 / (rate * (1 + ppm / 1e6))
        val block = rate / 50L; var n = 0L
        while (n < secs * rate.toLong()) {
            val burst = real(n + block * 3) + 80e6 + r.nextDouble() * 25e6 + (if (n < rate / 2) 50e6 else 0.0) + (if (r.nextInt(400) == 0) 120e6 else 0.0)
            repeat(3) { n += block; c.add(n, burst.toLong()) }
        }
        return c to { k -> (c.timeOf(k) - real(k)) / 1e6 }
    }

    @Test
    fun clockHasNoDrift() {
        for ((secs, ppm) in listOf(10 to 0.0, 65 to 20.0, 3600 to 35.0)) {
            val (_, err) = clock(secs, ppm)
            val e = (0..10).map { err(secs * 44100L * it / 10) }
            println("clock ${secs}s ${ppm}ppm: error ${e.min()}..${e.max()} ms")
            assertTrue(e.max() - e.min() < 6, "انجراف: $e")
            assertTrue(e.all { it in 70.0..95.0 }, "التأخير الثابت لازم يضل ثابت: $e")
        }
    }

    private fun speech(secs: Int, seed: Long): FloatArray {
        val r = Random(seed); val out = FloatArray(secs * 44100); var i = 0
        while (i < out.size) {
            val n = 2000 + r.nextInt(9000); val amp = if (r.nextInt(3) == 0) 0.002f else 0.05f + r.nextFloat() * 0.25f
            for (k in 0 until n) if (i + k < out.size) out[i + k] = (r.nextGaussian() * amp * 0.3).toFloat()
            i += n
        }
        return out
    }

    private fun wav(f: File, x: FloatArray) {
        val b = java.nio.ByteBuffer.allocate(44 + x.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.position(44); for (v in x) b.putShort((v * 32000).toInt().coerceIn(-32000, 32000).toShort())
        f.writeBytes(b.array())
    }

    /** جلسة فيها جوال (ساعته مختلفة) ومايك كمبيوتر متأخر lateMs */
    private fun session(id: String, lateMs: Double, sameSound: Boolean): SessionInfo {
        val secs = 40; val start = 5_000_000_000_000L; val theta = 111_222_333_444L
        val a = speech(secs, 1); val b = if (sameSound) a else speech(secs, 99)
        val r = Random(3)
        File(SessionStore.root, id).deleteRecursively() // بقايا تشغيل قديم (sync.json) بتخلي المزامنة تنط
        val s = SessionStore.create(id)
        s.startElapsedNs = start; s.endElapsedNs = start + (secs - 1) * 1_000_000_000L; s.ended = true; s.kind = "podcast"
        s.devices["ph"] = DevInfo("ph", "جوال", "both").also { d -> d.started = true; d.uploaded = true; for (i in 0 until 20) d.samples += DevSample(start + i * 2_000_000_000L, theta, 5_000_000) }
        s.devices["pc-t"] = DevInfo("pc-t", "مايك", "mic").also { it.started = true; it.uploaded = true; it.samples += DevSample(start, 0, 0) }
        SessionStore.save(s)
        fun put(dev: String, x: FloatArray, t0: Long) {
            val d = SessionStore.devDir(id, dev); wav(File(d, "audio.wav"), x)
            File(d, "meta.json").writeText(JSONObject().put("audio", JSONObject().put("rate", 44100).put("frames", x.size).put("tsOk", true)
                .put("f0", 0).put("t0", t0).put("f1", x.size).put("t1", t0 + x.size * 1_000_000_000L / 44100).put("fallbackStart", t0).put("clockV", 2)).toString())
        }
        put("ph", FloatArray(a.size) { (a[it] * 0.5f + r.nextGaussian() * 0.004).toFloat() }, start + theta - 300_000_000L)
        put("pc-t", FloatArray(b.size) { (b[it] * 0.8f + r.nextGaussian() * 0.004).toFloat() }, start - 300_000_000L + (lateMs * 1e6).toLong())
        return s
    }

    @Test
    fun alignsMicToPhoneBySound() {
        val s = session("p100001", 110.0, true)
        SoundAlign.alignSession(s.id)
        val mf = File(SessionStore.devDir(s.id, "pc-t"), "meta.json")
        val a = JSONObject(mf.readText()).getJSONObject("audio")
        assertEquals(-110.0, a.getJSONObject("fix").getDouble("ms"), 1.5)
        val after = SoundAlign.measure(s, s.devices["pc-t"]!!, s.devices["ph"]!!)
        assertNotNull(after); assertTrue(abs(after.ms) < 1.5, "ضل فرق ${after.ms}")
        val txt = mf.readText(); SoundAlign.alignSession(s.id); assertEquals(txt, mf.readText(), "انضبط مرتين")
        // جلسة ثانية بدون صوت مشترك: ما بيخترع رقم، بياخذ آخر تأخير انقاس
        val n = session("p100002", 110.0, false)
        assertNull(SoundAlign.measure(n, n.devices["pc-t"]!!, n.devices["ph"]!!))
        SoundAlign.alignSession(n.id)
        val fx = JSONObject(File(SessionStore.devDir(n.id, "pc-t"), "meta.json").readText()).getJSONObject("audio").getJSONObject("fix")
        assertEquals(-110.0, fx.getDouble("ms"), 1.5); assertEquals("", fx.getString("ref"))
    }

    /** جوالين: ساعة الثاني انقاست غلط بـ 60 ميلي → بينتحرك كامل، وبعدها الفرق صفر */
    @Test
    fun phonesAreCheckedAgainstEachOther() {
        for ((id, late) in listOf("p100005" to 60.0, "p100006" to 4.0)) {
            val s = session(id, late, true)
            // نفس الجلسة بس المايك جوال ثاني إله ساعة، وتأخير شبكته أعلى (فالأول هو المرجع)
            val b = s.devices.remove("pc-t")!!
            val d = DevInfo("ph2", "جوال 2", "both").also { x -> x.started = true; x.uploaded = true; for (i in 0 until 20) x.samples += DevSample(s.startElapsedNs + i * 2_000_000_000L, 0, 30_000_000) }
            s.devices["ph2"] = d; SessionStore.save(s); assertTrue(b.started)
            SessionStore.devDir(id, "pc-t").copyRecursively(SessionStore.devDir(id, "ph2"), overwrite = true)
            SoundAlign.alignSession(id)
            val n = SessionStore.load(id)!!
            assertEquals(if (late > 12) -60 else 0, n.devices["ph2"]!!.nudgeMs, id)
            assertEquals(0, n.devices["ph"]!!.nudgeMs)
            val left = SoundAlign.measure(n, n.devices["ph2"]!!, n.devices["ph"]!!)!!
            assertTrue(abs(left.ms) < 5, "ضل فرق ${left.ms}")
            assertTrue(SoundAlign.notes[id]!!.single().ok)
            SoundAlign.alignSession(id); assertEquals(n.devices["ph2"]!!.nudgeMs, SessionStore.load(id)!!.devices["ph2"]!!.nudgeMs)
        }
    }

    /** تسجيل قديم (بدون clockV) بدون صوت مشترك: بياخذ تأخير القديم، مش اللي اتعلّمناه من الجديد */
    @Test
    fun oldRecordingsDoNotUseNewLatency() {
        val s = session("p100004", 110.0, false)
        Settings.put("micLat_pc-t", -20)
        val mf = File(SessionStore.devDir(s.id, "pc-t"), "meta.json")
        val o = JSONObject(mf.readText()); o.getJSONObject("audio").remove("clockV"); mf.writeText(o.toString())
        SoundAlign.alignSession(s.id)
        assertEquals(-85.0, JSONObject(mf.readText()).getJSONObject("audio").getJSONObject("fix").getDouble("ms"), 0.1)
    }

    @Test
    fun oldMarksAreConverted() {
        val s = SessionStore.create("p100003"); val d = SessionStore.dir(s.id)
        File(d, "marks.json").writeText("""[{"e":1,"k":"star"},{"e":2,"k":"x"}]""")
        Hub.oldMarks(s.id)
        val a = JSONArray(File(d, "markers.json").readText())
        assertEquals(listOf("star", "oops"), List(2) { a.getJSONObject(it).getString("k") })
    }

    /** على نسخ من جلسات حقيقية (RR_REAL=1 والنسخ بمجلد التجارب) */
    @Test
    fun realCopies() {
        if (System.getenv("RR_REAL") != "1") return
        val real = SessionStore.list().filter { it.id in listOf("p1795670873551", "p1795724189441", "p1795764627571", "p1795755405299") }
        for (s in SessionStore.list().filter { it.id.startsWith("p1795") && it.wallMs in 1_795_600_000_000L..1_795_900_000_000L }) {
            val pc = s.devices.values.firstOrNull { it.id.startsWith("pc-") } ?: continue
            val f = File(SessionStore.devDir(s.id, pc.id), "meta.json")
            if (!f.exists()) continue
            SoundAlign.alignSession(s.id)
            println("REAL ${s.id} " + JSONObject(f.readText()).getJSONObject("audio").optJSONObject("fix"))
        }
        assertEquals(4, real.size)
        for (s in real) {
            val e = SoundAlign.measure(s, s.devices.values.first { it.id.startsWith("pc-") }, s.devices.values.first { !it.id.startsWith("pc-") })
            assertTrue(e != null && abs(e.ms) < 3, "${s.id} ما انضبطت: ${e?.ms}")
        }
    }
}
