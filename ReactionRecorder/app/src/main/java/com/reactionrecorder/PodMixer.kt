package com.reactionrecorder

import android.content.Context
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * خلط صوت الحلقة: مايكات الأشخاص بتوقيت الجلسة، بمستوى موحّد، واللي مش عم يحكي بيوطى.
 * [segList] = الأجزاء الباقية بعد القص [من، لـ] بثواني الجلسة. مشترك بين الجوال واللابتوب.
 */
class PodMixer(ctx: Context, s: SessionInfo, setup: PodSetup, private val an: PodAnalysis?, private val segList: List<DoubleArray>) {
    val warnings = ArrayList<String>()
    private val duck = setup.duck
    private val segOut = DoubleArray(segList.size).also { a -> var c = 0.0; for (i in segList.indices) { a[i] = c; c += segList[i][1] - segList[i][0] } }
    val outDur: Double = segList.sumOf { it[1] - it[0] }
    val rate = 44100
    private val total = Math.round(outDur * rate)
    private fun segAt(t: Double): Int { var i = segOut.binarySearch(t); if (i < 0) i = -i - 2; return i.coerceIn(0, max(0, segOut.size - 1)) }

    private class Mic(val src: PodAudioSrc, val people: List<Int>, var gain: Float) {
        var env = 1f
        var want = 1f
        // مرشّح تمرير عالٍ 80Hz (يزيل الطنين والهدير المنخفض) — حالته مستمرة بين الكتل
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
    }

    // معاملات مرشّح Butterworth عالي التمرير 80Hz عند 44.1kHz
    private val hb0: Float
    private val hb1: Float
    private val hb2: Float
    private val ha1: Float
    private val ha2: Float

    init {
        val w0 = 2.0 * Math.PI * 80.0 / 44100.0
        val alpha = Math.sin(w0) / (2.0 * 0.7071)
        val cs = Math.cos(w0)
        val a0 = 1.0 + alpha
        hb0 = ((1.0 + cs) / 2.0 / a0).toFloat()
        hb1 = (-(1.0 + cs) / a0).toFloat()
        hb2 = ((1.0 + cs) / 2.0 / a0).toFloat()
        ha1 = (-2.0 * cs / a0).toFloat()
        ha2 = ((1.0 - alpha) / a0).toFloat()
    }

    private val mics = ArrayList<Mic>()

    init {
        val byDev = LinkedHashMap<String, MutableList<Int>>()
        for ((i, p) in setup.people.withIndex()) {
            val m = PodcastAnalyzer.micOf(ctx, s, p)
            if (m.isNotEmpty()) byDev.getOrPut(m) { ArrayList() }.add(i)
            if (m != p.micDev && m.isNotEmpty()) warnings += tx("صوت ${p.name}: استُعمل مايك كاميرته لأن ملف مايكه لم يصل", "${p.name}: used the camera's audio because the mic file did not arrive")
        }
        for ((dev, ppl) in byDev) {
            if (s.devices[dev]?.useAudio == false) { warnings += tx("صوت ${setup.people[ppl[0]].name} مطفي (ما تستعمل صوته)", "${setup.people[ppl[0]].name}'s audio is turned off"); continue }
            val src = PodAudioSrc.open(ctx, s, dev)
            if (src == null) { warnings += tx("مايك ${setup.people[ppl[0]].name} لم يصل — تُرك", "Microphone of ${setup.people[ppl[0]].name} not received — skipped"); continue }
            var g = 1f
            if (setup.level && an != null) {
                val sp = ppl.map { an.speechDb.getOrElse(it) { -30f } }.maxOrNull() ?: -30f
                g = Math.pow(10.0, ((-20f - sp) / 20f).toDouble()).toFloat().coerceIn(0.5f, 8f)
            }
            mics.add(Mic(src, ppl, g))
        }
        if (mics.isEmpty()) warnings += tx("لا يوجد صوت مايكات — سيكون الفيديو صامتًا", "No microphone audio — the video will be silent")
    }

    private val audible = mics.flatMap { it.people }.toSet()
    private val block = 4096
    private val sub = 256
    private val tmpBuf = FloatArray(block + sub * 2 + 64)
    private val bnd = DoubleArray(block / sub + 3)
    private val envAt = FloatArray(block / sub + 2)
    private val attack = 1f - Math.exp(-(sub.toDouble() / rate) / 0.05).toFloat()
    private val release = 1f - Math.exp(-(sub.toDouble() / rate) / 0.30).toFloat()

    // بداية كل جزء على خط الإخراج بالعينات
    private val segOutS = LongArray(segList.size) { Math.round(segOut[it] * rate) }

    /** يخلط cnt عيّنة تبدأ في المصفوفة عند off، وأول عيّنة تقابل اللحظة t0 من الجلسة */
    private fun mixPiece(off: Int, cnt: Int, t0: Double, L: FloatArray, R: FloatArray) {
        val nb = (cnt + sub - 1) / sub
        for (mic in mics) {
            // غلاف التخفيض: 1 إذا صاحب المايك يتكلم أو لا أحد يتكلم، وإلا قيمة التخفيض
            for (j in 0..nb) {
                val tSec = t0 + min(j * sub, cnt).toDouble() / rate
                var target = mic.want
                if (an != null && duck < 0.999f) {
                    val f = (tSec / an.frameSec).toInt()
                    if (f in 0 until an.frames) {
                        // بننظر 100ms لقدام: المايك بينفتح قبل أول حرف
                        val f2 = min(f + 2, an.frames - 1)
                        target = PodcastAnalyzer.micLevel(mic.people, audible, { p -> an.active.getOrNull(p)?.let { it[f] || it[f2] } == true }, duck, mic.want)
                        mic.want = target
                    }
                }
                if (j > 0) mic.env += (target - mic.env) * (if (target > mic.env) attack else release)
                envAt[j] = mic.env
                bnd[j] = mic.src.nAt(tSec)
            }
            var lo = Double.MAX_VALUE
            var hi = -Double.MAX_VALUE
            for (j in 0..nb) { lo = min(lo, bnd[j]); hi = max(hi, bnd[j]) }
            if (hi < -2.0 || lo > mic.src.rd.frames + 2.0) continue
            val start = floor(lo).toLong() - 1L
            val c2 = (ceil(hi).toLong() + 3L - start).toInt()
            if (c2 <= 0 || c2 > tmpBuf.size) continue
            mic.src.rd.readChannel(start, c2, 0, tmpBuf)
            for (i in 0 until cnt) {
                val seg = i / sub
                val fr = (i - seg * sub).toDouble() / sub
                val np = bnd[seg] + (bnd[seg + 1] - bnd[seg]) * fr
                val fl = floor(np)
                val w = (np - fl).toFloat()
                val ix = (fl.toLong() - start).toInt()
                if (ix < 0 || ix + 1 >= c2) continue
                val g = mic.gain * (envAt[seg] + (envAt[seg + 1] - envAt[seg]) * fr.toFloat())
                val raw = tmpBuf[ix] * (1f - w) + tmpBuf[ix + 1] * w
                val hp = hb0 * raw + hb1 * mic.x1 + hb2 * mic.x2 - ha1 * mic.y1 - ha2 * mic.y2
                mic.x2 = mic.x1; mic.x1 = raw; mic.y2 = mic.y1; mic.y1 = hp
                val v = hp * g
                L[off + i] += v; R[off + i] += v
            }
        }
    }

    /** صوت الحلقة: cnt عيّنة من km0 (على خط الحلقة بدون الإنترو)، بالمصفوفة من base */
    fun mix(km0: Long, cnt: Int, base: Int, L: FloatArray, R: FloatArray) {
        val k0 = km0; val n = cnt
        var k = k0
        while (k < k0 + n) {
            val j = segAt(k.toDouble() / rate).let { if (it + 1 < segOutS.size && k >= segOutS[it + 1]) it + 1 else it }
            val segEndS = if (j + 1 < segOutS.size) segOutS[j + 1] else total
            val cnt = min(k0 + n, max(segEndS, k + 1)) - k
            val t0 = segList[j][0] + (k - segOutS[j]).toDouble() / rate
            mixPiece(base + (k - k0).toInt(), cnt.toInt(), t0, L, R)
            // تلاشٍ قصير (6ms) عند حدود الأجزاء كي لا تُسمع طقطقة عند قص السكتات
            if (segList.size > 1) {
                val ramp = 256L
                for (q in 0 until cnt.toInt()) {
                    val pos = k + q
                    val fromStart = pos - segOutS[j]
                    val toEnd = segEndS - 1 - pos
                    val g = (min(fromStart, toEnd).toFloat() / ramp).coerceIn(0f, 1f)
                    if (g < 1f) { val idx = base + (pos - k0).toInt(); L[idx] *= g; R[idx] *= g }
                }
            }
            k += cnt
        }
    }

    /** قفزة بالمعاينة: المستويات بتبلش من جديد */
    fun reset() { for (m in mics) { m.env = 1f; m.want = 1f; m.x1 = 0f; m.x2 = 0f; m.y1 = 0f; m.y2 = 0f } }

    fun close() { for (m in mics) m.src.close() }

    companion object {
        /** لعيّنة ١٦ بت مع كبح ناعم للقمم */
        fun s16(x: Float): Short {
            var v = x
            val a = kotlin.math.abs(v)
            if (a > 0.9f) {
                val e = 0.9f + 0.1f * kotlin.math.tanh((a - 0.9f) / 0.1f)
                v = if (v < 0f) -e else e
            }
            return (v * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
