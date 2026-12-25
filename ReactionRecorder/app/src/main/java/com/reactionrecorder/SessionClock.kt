package com.reactionrecorder

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** حسابات الساعة: من زمن الجلسة لزمن ملف كل جهاز. بلا أندرويد — نفس الملف بيستعمله برنامج اللابتوب. */
object SessionClock {
    /** خط انحدار خطّي لفرق الساعة θ(m) = a + b·(m − mRef) */
    class ClockFit(samples: List<DevSample>) {
        var mRef = 0L
        var a = 0.0
        var b = 0.0
        val ok: Boolean

        init {
            if (samples.isEmpty()) {
                ok = false
            } else {
                val sorted = samples.sortedBy { it.rtt }
                val keep = max(min(3, sorted.size), sorted.size / 2)
                val use = sorted.take(keep)
                mRef = use.minOf { it.m }
                val n = use.size
                var sx = 0.0; var sy = 0.0
                for (u in use) { sx += (u.m - mRef).toDouble(); sy += u.theta.toDouble() }
                val mx = sx / n
                val my = sy / n
                var sxx = 0.0; var sxy = 0.0
                for (u in use) {
                    val dx = (u.m - mRef).toDouble() - mx
                    sxx += dx * dx
                    sxy += dx * (u.theta.toDouble() - my)
                }
                if (n >= 3 && sxx > 1e18) { // أكثر من ~ثانية تباعد زمني
                    b = (sxy / sxx).coerceIn(-1e-3, 1e-3)
                    a = my - b * mx
                } else {
                    b = 0.0
                    a = my
                }
                ok = true
            }
        }

        fun theta(m: Long): Double = a + b * (m - mRef).toDouble()
    }

    /** ربط رقم إطار في ملف WAV للجهاز المساعد بزمن ساعته */
    class AudioMap(o: JSONObject, wavRate: Int) {
        val tsOk = o.optBoolean("tsOk")
        val f0 = o.optLong("f0")
        val t0 = o.optLong("t0")
        val fb = o.optLong("fallbackStart")
        var eff = wavRate.toDouble()

        init {
            val f1 = o.optLong("f1")
            val t1 = o.optLong("t1")
            if (tsOk && f1 - f0 > wavRate * 3L && t1 > t0) {
                val r = (f1 - f0).toDouble() * 1e9 / (t1 - t0).toDouble()
                if (abs(r - wavRate) < wavRate * 0.005) eff = r
            }
        }

        fun nOf(satNs: Double): Double =
            if (tsOk) f0 + (satNs - t0.toDouble()) * eff / 1e9 else (satNs - fb.toDouble()) * eff / 1e9
    }

    class PauseMap(val s: SessionInfo) {
        val ptsAt = LongArray(s.pauses.size)
        val dur = LongArray(s.pauses.size)

        init {
            var c = 0L
            for (i in s.pauses.indices) {
                ptsAt[i] = s.pauses[i][0] - s.startElapsedNs - c
                dur[i] = s.pauses[i][1]
                c += dur[i]
            }
        }

        /** من زمن الفيديو (ns بدون الإيقاف) إلى ساعة elapsed الحقيقية على الجهاز الرئيسي */
        fun toElapsed(ptsNs: Long): Long {
            var add = 0L
            for (i in ptsAt.indices) { if (ptsNs >= ptsAt[i]) add += dur[i] else break }
            return s.startElapsedNs + ptsNs + add
        }
    }

    /** يحوّل زمن الفيديو الرئيسي إلى زمن داخل ملف فيديو الجهاز المساعد (بالميلي ثانية، قد يكون سالبًا) */
    class SatVideoTime(private val s: SessionInfo, private val dev: DevInfo, private val startBoot: Long) {
        private val pm = PauseMap(s)
        private val fit = ClockFit(dev.samples)

        fun fileMs(ptsNs: Long): Double {
            val m = pm.toElapsed(ptsNs)
            val sat = m.toDouble() + fit.theta(m)
            return (sat - startBoot.toDouble()) / 1e6 + dev.videoLatencyMs - dev.nudgeMs
        }
    }
}
