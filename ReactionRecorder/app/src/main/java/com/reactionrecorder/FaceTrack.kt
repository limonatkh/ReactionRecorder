package com.reactionrecorder

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * مسار الوجه في فيديو كاميرا: مركز الوجه (0..1 من أعلى اليسار) وحجمه، بزمن الملف (ms).
 * يُنعَّم ويُثبَّت (منطقة ميتة) حتى لا يهتز الكادر.
 */
class FaceTrack(val t: DoubleArray, val x: FloatArray, val y: FloatArray, val s: FloatArray) {
    /** نسبة اللقطات اللي فيها أكثر من وجه واضح (كاميرا جايبة شخصين) — -1 = مش معروف */
    var multi = -1f
    /**
     * الناس بالكادر لكل عيّنة (نفس أوقات t)، قنوات G_*: حدود كل الوجوه الواضحة، عددها، الوجه اليسار واليمين، وفتحة الفم لكل واحد.
     * null = تحليل قديم بدونها.
     */
    var g: Array<FloatArray>? = null

    /** قيم الناس بلحظة ms (مستكملة بين العيّنات) أو null */
    fun groupAt(ms: Double): FloatArray? {
        val gg = g ?: return null
        if (t.isEmpty() || gg.isEmpty() || gg[0].size != t.size) return null
        if (ms <= t[0]) return FloatArray(G_N) { gg[it][0] }
        if (ms >= t[t.size - 1]) return FloatArray(G_N) { gg[it][t.size - 1] }
        var lo = 0; var hi = t.size - 1
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (t[m] <= ms) lo = m else hi = m }
        val k = ((ms - t[lo]) / (t[hi] - t[lo])).toFloat().coerceIn(0f, 1f)
        return FloatArray(G_N) { c -> val a = gg[c][lo]; val b = gg[c][hi]; if (c == G_CNT) (if (k < 0.5f) a else b) else a + (b - a) * k }
    }

    /** مين فمه بيتحرك أكثر حوالين ms (اليسار 0 / اليمين 1 / مش واضح -1) — للكاميرا اللي فيها شخصين */
    fun talkerSide(ms: Double, spanMs: Double = 5000.0): Int {
        val gg = g ?: return -1
        var n = 0; var sl = 0.0; var sr = 0.0; var ml = 0.0; var mr = 0.0
        val idx = t.indices.filter { kotlin.math.abs(t[it] - ms) <= spanMs && gg[G_CNT][it] >= 2f && !gg[G_LO][it].isNaN() && !gg[G_RO][it].isNaN() }
        if (idx.size < 3) return -1
        for (i in idx) { ml += gg[G_LO][i]; mr += gg[G_RO][i]; n++ }
        ml /= n; mr /= n
        for (i in idx) { sl += (gg[G_LO][i] - ml).let { it * it }; sr += (gg[G_RO][i] - mr).let { it * it } }
        return when { sl > sr * 1.6 && sl > 1e-5 -> 0; sr > sl * 1.6 && sr > 1e-5 -> 1; else -> -1 }
    }

    fun at(ms: Double): FloatArray? {
        if (t.isEmpty()) return null
        if (ms <= t[0]) return floatArrayOf(x[0], y[0], s[0])
        if (ms >= t[t.size - 1]) return floatArrayOf(x[t.size - 1], y[t.size - 1], s[t.size - 1])
        var lo = 0
        var hi = t.size - 1
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (t[m] <= ms) lo = m else hi = m }
        val k = ((ms - t[lo]) / (t[hi] - t[lo])).toFloat().coerceIn(0f, 1f)
        return floatArrayOf(x[lo] + (x[hi] - x[lo]) * k, y[lo] + (y[hi] - y[lo]) * k, s[lo] + (s[hi] - s[lo]) * k)
    }

    fun toJson(): JSONObject = JSONObject().put("m", multi.toDouble()).also { o -> g?.let { gg -> o.put("g", JSONArray().also { a -> for (ch in gg) a.put(JSONArray(ch.map { v -> if (v.isNaN()) -9.0 else v.toDouble() })) }) } }.put("t", JSONArray(t.toList())).put("x", JSONArray(x.map { it.toDouble() }))
        .put("y", JSONArray(y.map { it.toDouble() })).put("s", JSONArray(s.map { it.toDouble() }))

    companion object {
        fun fromJson(o: JSONObject): FaceTrack {
            val t = o.getJSONArray("t"); val x = o.getJSONArray("x"); val y = o.getJSONArray("y"); val s = o.getJSONArray("s")
            return FaceTrack(DoubleArray(t.length()) { t.getDouble(it) }, FloatArray(x.length()) { x.getDouble(it).toFloat() },
                FloatArray(y.length()) { y.getDouble(it).toFloat() }, FloatArray(s.length()) { s.getDouble(it).toFloat() }).also { tr ->
                tr.multi = o.optDouble("m", -1.0).toFloat()
                o.optJSONArray("g")?.let { a -> if (a.length() == G_N) tr.g = Array(G_N) { c -> val ch = a.getJSONArray(c); FloatArray(ch.length()) { i -> ch.getDouble(i).toFloat().let { v -> if (v < -8f) Float.NaN else v } } } }
            }
        }

        const val G_X0 = 0; const val G_Y0 = 1; const val G_X1 = 2; const val G_Y1 = 3; const val G_CNT = 4
        const val G_LX = 5; const val G_LY = 6; const val G_LS = 7; const val G_RX = 8; const val G_RY = 9; const val G_RS = 10
        const val G_LO = 11; const val G_RO = 12; const val G_N = 13

        /** قنوات الناس: الفراغات بتتعبى من أقرب عيّنة، والحدود بتتنعّم (بدون نطّ) */
        fun buildGroup(raw: List<FloatArray>): Array<FloatArray>? {
            val n = raw.size
            if (n == 0 || raw.none { !it[G_X0].isNaN() }) return null
            val out = Array(G_N) { FloatArray(n) }
            for (c in 0 until G_N) {
                val idx = (0 until n).filter { !raw[it][c].isNaN() }
                for (i in 0 until n) out[c][i] = if (idx.isEmpty()) Float.NaN else if (!raw[i][c].isNaN()) raw[i][c] else if (c == G_LO || c == G_RO) Float.NaN else raw[idx.minByOrNull { kotlin.math.abs(it - i) }!!][c]
                if (c in listOf(G_X0, G_Y0, G_X1, G_Y1, G_LX, G_LY, G_LS, G_RX, G_RY, G_RS) && idx.isNotEmpty()) {
                    val a = out[c]; val k = 0.4f
                    for (i in 1 until n) a[i] = a[i - 1] + (a[i] - a[i - 1]) * k
                    for (i in n - 2 downTo 0) a[i] = a[i + 1] + (a[i] - a[i + 1]) * k
                }
            }
            // العدد: الأكثر حوالين كل عيّنة (عشان وجه بيختفي لحظة ما يغيّر الكادر)
            val cnt = out[G_CNT].copyOf()
            for (i in 0 until n) {
                val w = (maxOf(0, i - 2)..minOf(n - 1, i + 2)).map { raw[it][G_CNT] }.filter { !it.isNaN() }
                out[G_CNT][i] = if (w.isEmpty()) cnt[i] else w.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
            }
            return out
        }

        /** من عيّنات خام (قد تحوي NaN حيث لم يُكتشف وجه) إلى مسار ناعم ثابت */
        fun build(raw: List<FloatArray>, times: List<Double>): FaceTrack? {
            val idx = raw.indices.filter { !raw[it][0].isNaN() }
            if (idx.isEmpty()) return null
            val n = raw.size
            val x = FloatArray(n); val y = FloatArray(n); val s = FloatArray(n)
            // ملء الفراغات بأقرب قيمة معروفة
            var last = idx.first()
            for (i in 0 until n) {
                if (!raw[i][0].isNaN()) last = i
                val src = if (raw[i][0].isNaN()) (idx.minByOrNull { abs(it - i) } ?: last) else i
                x[i] = raw[src][0]; y[i] = raw[src][1]; s[i] = raw[src][2]
            }
            // تنعيم أمامي وخلفي (بلا تأخير)
            fun smooth(a: FloatArray) {
                val k = 0.35f
                for (i in 1 until n) a[i] = a[i - 1] + (a[i] - a[i - 1]) * k
                for (i in n - 2 downTo 0) a[i] = a[i + 1] + (a[i] - a[i + 1]) * k
            }
            smooth(x); smooth(y); smooth(s)
            // منطقة ميتة: لا نتحرك إلا لتغيّر واضح (> 4%)
            fun dead(a: FloatArray) {
                var held = a[0]
                for (i in a.indices) { if (abs(a[i] - held) > 0.04f) held += (a[i] - held) * 0.5f; a[i] = held }
            }
            dead(x); dead(y)
            return FaceTrack(times.toDoubleArray(), x, y, s)
        }
    }
}
