package com.reactionrecorder.desktop

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/*
 * توقيت مايكات الكمبيوتر.
 * ويندوز بيسلّم الصوت دفعات ومتأخر، فوقت وصول الدفعة مش وقت الحكي. الحل على مرحلتين:
 *  1) MicClock وقت التسجيل: التأخير ما بينقص عن حد معيّن، فأسرع دفعة بكل فترة هي الأقرب للحقيقة (بيشيل التذبذب والانجراف).
 *  2) SoundAlign بعد ما توصل الملفات: التأخير الثابت الباقي بنقيسه بمقارنة الصوت مع جوال كان سامع نفس الحكي.
 */
class MicClock(private val rate: Int) {
    private val bucket = rate * 5L
    /** لكل 5 ثواني: [رقم الإطار، أقل (وقت الوصول − الإطار/المعدّل) بالنانو] */
    private val mins = ArrayList<LongArray>()

    fun add(frames: Long, nowNs: Long) {
        val o = nowNs - frames * 1_000_000_000L / rate
        val k = (frames / bucket).toInt()
        val last = mins.lastOrNull()
        if (last == null || (last[0] / bucket).toInt() != k) mins.add(longArrayOf(frames, o))
        else if (o < last[1]) { last[0] = frames; last[1] = o }
    }

    val ok get() = mins.isNotEmpty()

    /** وقت الإطار n على ساعة الكمبيوتر. الميل بينحسب بس لما التسجيل أطول من دقيقة (كريستال المايك: أجزاء من المليون) */
    fun timeOf(n: Long): Long {
        val base = mins[0][1]
        // آخر فترة ممكن تكون دفعة وحدة بس (مش موثوقة)
        val use = if (mins.size > 2) mins.dropLast(1) else mins
        val nominal = n * 1_000_000_000L / rate
        if (use.size < 12) return use.minOf { it[1] } + nominal
        val xs = use.map { it[0].toDouble() / rate }; val ys = use.map { (it[1] - base).toDouble() }
        val mx = xs.average()
        // وسيط الميول بين نقاط بعيدة (ما بيتأثر بفترة تأخّر فيها الكمبيوتر)
        val h = use.size / 2
        val sl = (0 until use.size - h).map { (ys[it + h] - ys[it]) / (xs[it + h] - xs[it]) }.sorted()
        val b = sl[sl.size / 2].coerceIn(-200_000.0, 200_000.0) // ±200 جزء بالمليون
        val a = use.indices.map { ys[it] - b * (xs[it] - mx) }.sorted().let { it[it.size / 2] }
        return base + (a + b * (n.toDouble() / rate - mx)).toLong() + nominal
    }
}

object SoundAlign {
    /** دقة الغلاف: 2000 قيمة بالثانية (نص ميلي ثانية) */
    const val E = 2000
    private const val MAX_LAG = E / 2 // ±نص ثانية

    /** second = أعلى تشابه بعيد عن القمة: قمة وحدة واضحة = نتيجة حقيقية، قمم متقاربة = صدفة */
    class Lag(val lag: Int, val r: Double, val second: Double = 0.0)
    class Fix(val ms: Double, val r: Double, val windows: Int)

    /** أفضل L بحيث x[i+L] ≈ ref[i]، ومعامل الارتباط عنده */
    fun best(ref: FloatArray, x: FloatArray): Lag {
        val n = min(ref.size, x.size)
        var bl = 0; var br = -1.0
        if (n < MAX_LAG * 3) return Lag(0, 0.0)
        val ma = ref.average(); val mb = x.average()
        val a = FloatArray(n) { (ref[it] - ma).toFloat() }; val b = FloatArray(n) { (x[it] - mb).toFloat() }
        fun at(l: Int, step: Int): Double {
            var c = 0.0; var p = 0.0; var q = 0.0
            var i = MAX_LAG
            while (i < n - MAX_LAG) { val u = a[i]; val v = b[i + l]; c += u * v; p += u * u; q += v * v; i += step }
            return c / sqrt(p * q + 1e-9)
        }
        val all = DoubleArray(MAX_LAG + 1) { at((it * 2) - MAX_LAG, 4) }
        for (i in all.indices) if (all[i] > br) { br = all[i]; bl = i * 2 - MAX_LAG }
        var sec = -1.0
        for (i in all.indices) if (abs(i * 2 - MAX_LAG - bl) > E / 20) sec = max(sec, all[i])
        for (l in bl - 1..bl + 1) if (abs(l) <= MAX_LAG) { val r = at(l, 1); if (l == bl - 1 || r > br) { br = r; bl = l } }
        return Lag(bl, br, sec)
    }

    /** نتيجة موثوقة من عدة مقاطع، أو null (صوت مش واضح، أو المقاطع مش متفقة) */
    fun decide(l: List<Lag>, total: Int): Fix? {
        // الحدود انقاست على 5 جلسات حقيقية: كلها انلقطت، ومن 370 مقطع مخلوط (صوت جلسة مع جلسة ثانية) ولا واحد عدّى
        val good = l.filter { it.r >= 0.4 && it.r - it.second >= 0.08 && abs(it.lag) < MAX_LAG - 20 }
        if (good.size < (if (total < 6) 1 else 3) || (good.size == 1 && good[0].r < 0.6)) return null
        val s = good.map { it.lag }.sorted(); val med = s[s.size / 2]
        val near = good.filter { abs(it.lag - med) <= E * 15 / 1000 }
        if (near.size < max(1, Math.ceil(good.size * 0.7).toInt())) return null
        return Fix(near.map { it.lag }.average() * 1000 / E, near.map { it.r }.average(), near.size)
    }

    /** ملف صوت جهاز مربوط بساعة المدير */
    private class Src(dir: File, dv: DevInfo) : AutoCloseable {
        val meta: JSONObject = JSONObject(File(dir, "meta.json").readText(Charsets.UTF_8))
        private val raf = RandomAccessFile(File(dir, "audio.wav"), "r")
        val rate: Int; val frames: Long
        private val f0: Long; private val t0: Long; private val eff: Double
        private val th: Double; private val slope: Double; private val mr: Long

        init {
            val a = meta.getJSONObject("audio")
            rate = a.getInt("rate"); frames = (raf.length() - 44) / 2
            f0 = if (a.optBoolean("tsOk")) a.getLong("f0") else 0L
            t0 = if (a.optBoolean("tsOk")) a.getLong("t0") else a.getLong("fallbackStart")
            val f1 = a.optLong("f1"); val t1 = a.optLong("t1")
            var e = rate.toDouble()
            if (a.optBoolean("tsOk") && f1 - f0 > rate * 3L && t1 > t0) { val r = (f1 - f0) * 1e9 / (t1 - t0); if (abs(r - rate) < rate * 0.005) e = r }
            eff = e
            // نفس Finalizer.ClockFit تبع الجوال: أحسن نص من العيّنات + ميل
            val u = dv.samples.sortedBy { it.rtt }.let { it.take(max(min(3, it.size), it.size / 2)) }
            mr = u.minOf { it.m }
            val mx = u.map { (it.m - mr).toDouble() }.average(); val my = u.map { it.theta.toDouble() }.average()
            val xx = u.sumOf { val d = (it.m - mr) - mx; d * d }
            val b = if (u.size >= 3 && xx > 1e18) (u.sumOf { ((it.m - mr) - mx) * (it.theta - my) } / xx).coerceIn(-1e-3, 1e-3) else 0.0
            slope = b; th = my - b * mx - dv.nudgeMs * 1e6 // nudge موجب = الجهاز بيتأخر (نفس الجوال)
        }

        fun nAt(ns: Long): Double = f0 + (ns + th + slope * (ns - mr) - t0) * eff / 1e9

        /** غلاف طاقة الترددات العالية (لوغاريتم) من ns لمدة secs — بدايات الكلام فيه حادة */
        fun env(ns: Long, secs: Int): FloatArray? {
            val a = nAt(ns); val b = nAt(ns + secs * 1_000_000_000L)
            val st = a.toLong(); val cnt = (b.toLong() - st + 2).toInt()
            if (st < 1 || st + cnt >= frames) return null
            val raw = ByteArray((cnt + 1) * 2)
            raf.seek(44 + (st - 1) * 2); raf.readFully(raw)
            fun s(i: Int) = ((raw[i * 2].toInt() and 0xFF) or (raw[i * 2 + 1].toInt() shl 8)) / 32768.0
            val n = secs * E; val k = (b - a) / n; val off = a - st
            return FloatArray(n) { i ->
                val x0 = (off + i * k).toInt(); val x1 = max(x0 + 1, (off + (i + 1) * k).toInt())
                var e = 0.0
                for (j in x0 until min(x1, cnt)) { val d = s(j + 1) - s(j); e += d * d }
                ln(e / (x1 - x0) + 1e-9).toFloat()
            }
        }

        override fun close() = raf.close()
    }

    /** يقارن مايك الكمبيوتر مع جهاز ثاني بنفس الجلسة: كم ميلي ثانية لازم نحرّك المايك (سالب = كان متأخر) */
    fun measure(s: SessionInfo, mic: DevInfo, ref: DevInfo): Fix? = try {
        Src(SessionStore.devDir(s.id, mic.id), mic).use { a -> Src(SessionStore.devDir(s.id, ref.id), ref).use { b ->
            val dur = (s.endElapsedNs - s.startElapsedNs) / 1_000_000_000L
            // مقاطع 7 ثواني كل ثانيتين؛ بالجلسة الطويلة 60 مقطع موزعين على كل الوقت (مجموعات من 3)
            val w = min(7, max(4, (dur - 2).toInt()))
            val n = max(1, ((dur - 1 - w) / 2).toInt() + 1)
            val at0 = if (n <= 60) (0 until n).map { it * 2.0 } else (0 until 20).flatMap { g -> val b = g * (n - 3) / 19; listOf(b * 2.0, b * 2.0 + 2, b * 2.0 + 4) }
            val res = ArrayList<Lag>(); var tried = 0
            for (p in at0) {
                val at = s.startElapsedNs + ((0.5 + p) * 1e9).toLong()
                val x = a.env(at, w) ?: continue; val y = b.env(at, w) ?: continue
                tried++; res += best(x, y)
            }
            decide(res, tried)
        } }
    } catch (t: Throwable) { Hub.log("align ${mic.name}/${ref.name}: $t"); null }

    /** تسجيلات قبل هالتصليح (بدون clockV): البداية كانت متأخرة والمعدّل طالع غلط. قصيرة → بنعتمد المعدّل الاسمي من النهاية */
    fun repairOld(audio: JSONObject): Boolean {
        if (audio.optInt("clockV") >= 2 || !audio.optBoolean("tsOk")) return false
        val span = (audio.getLong("f1") - audio.getLong("f0")) * 1_000_000_000L / audio.getInt("rate")
        if (span <= 0 || span > 600_000_000_000L) return false
        audio.put("t0raw", audio.getLong("t0")).put("t0", audio.getLong("t1") - span)
        return true
    }

    /** نتيجة فحص المزامنة لجهاز: ok = مؤكد بالصوت */
    data class Note(val ok: Boolean, val text: String)
    /** للعرض بغرفة التحكم: نتيجة كل جلسة انفحصت من لما البرنامج فتح */
    val notes = java.util.concurrent.ConcurrentHashMap<String, List<Note>>()

    /** أقل فرق بين جوالين بنصلّحه: أقل من هيك دقة القياس وبُعد الناس عن المايكات (كل متر = 3 ميلي) */
    private const val PHONE_MIN = 12.0

    /**
     * الجوالات مع بعض: ساعاتهم انقاست بالشبكة، وهون بنتأكد بالصوت. المرجع = أحسن ساعة (أقل تأخير شبكة).
     * اللي طلع فرقه واضح بينتحرك كامل (صوت وصورة) بـ nudgeMs. النتيجة بـ sync.json (مرة وحدة لكل جلسة).
     */
    private fun alignPhones(sid: String, phones: List<DevInfo>): List<Note> {
        val f = File(SessionStore.dir(sid), "sync.json")
        if (phones.size < 2 || f.exists()) return emptyList()
        val ref = phones.minByOrNull { p -> p.samples.map { it.rtt }.sorted().let { it[it.size / 2] } } ?: return emptyList()
        val out = JSONObject().put("ref", ref.id); val notes = ArrayList<Note>()
        for (p in phones) if (p !== ref) {
            val m = measure(SessionStore.load(sid) ?: return notes, p, ref)
            if (m == null) { notes += Note(false, "⚠ ${p.name} و${ref.name}: ما سمعوا نفس الحكي، فالمزامنة حسب الساعة بس"); continue }
            val move = if (abs(m.ms) >= PHONE_MIN && p.nudgeMs == 0) Math.round(m.ms).toInt() else 0
            if (move != 0) SessionStore.update(sid) { s -> s.devices[p.id]?.nudgeMs = move }
            out.put(p.id, JSONObject().put("ms", m.ms).put("r", m.r).put("n", m.windows).put("moved", move))
            notes += Note(true, "✓ ${p.name} مع ${ref.name}: " + if (move != 0) "كان في فرق ${abs(move)} ميلي وانضبط" else "مضبوطين (فرق ${abs(Math.round(m.ms))} ميلي)")
            Hub.log("sync ${p.name}/${ref.name}: ${m.ms}ms r=${m.r} moved=$move")
        }
        write(f, out)
        return notes
    }

    private fun shift(audio: JSONObject, ns: Long) {
        for (k in listOf("t0", "t1", "fallbackStart")) audio.put(k, audio.getLong(k) + ns)
    }

    /**
     * يضبط كل مايكات الكمبيوتر بجلسة وصلت ملفاتها (مرة وحدة لكل مايك). الصوت نفسه ما بيتغيّر، بس meta.json.
     * إذا ما في صوت مشترك واضح: بنستعمل آخر تأخير انقاس لنفس المايك.
     */
    @Synchronized
    fun alignSession(sid: String) {
        val s = SessionStore.load(sid) ?: return
        if (!s.ended) return
        // بنستنى كل الجوالات: المرجع لازم يكون ثابت قبل ما نضبط عليه
        if (s.devices.values.any { !it.id.startsWith("pc-") && it.started && !it.uploaded }) return
        fun phonesOf(x: SessionInfo) = x.devices.values.filter { !it.id.startsWith("pc-") && it.uploaded && it.samples.isNotEmpty() && File(SessionStore.devDir(sid, it.id), "audio.wav").exists() }
        val res = ArrayList(try { alignPhones(sid, phonesOf(s)) } catch (t: Throwable) { Hub.log("sync $sid: $t"); emptyList() })
        val phones = phonesOf(SessionStore.load(sid) ?: s) // بعد التحريك
        for (m in s.devices.values.filter { it.id.startsWith("pc-") && it.started }) {
            val mf = File(SessionStore.devDir(sid, m.id), "meta.json")
            try {
                val o = JSONObject(mf.readText(Charsets.UTF_8)); val a = o.getJSONObject("audio")
                if (a.has("fix")) continue
                // التسجيل القديم والجديد تأخيرهم مختلف: كل واحد بيتعلّم لحاله (القديم انقاس على 5 جلسات: 78–96)
                if (repairOld(a)) { a.put("clockV", 2); write(mf, o) }
                val old = a.has("t0raw")
                val key = (if (old) "micLatOld_" else "micLat_") + m.id
                val f = phones.mapNotNull { p -> measure(s, m, p)?.let { p to it } }.maxByOrNull { it.second.r }
                if (f != null) {
                    shift(a, (f.second.ms * 1e6).toLong())
                    a.put("fix", JSONObject().put("ms", f.second.ms).put("r", f.second.r).put("n", f.second.windows).put("ref", f.first.id))
                    Settings.put(key, f.second.ms.toInt())
                    res += Note(true, "✓ ${m.name} انضبط على صوت ${f.first.name}")
                    Hub.log("align ${m.name}: ${"%.1f".format(java.util.Locale.US, f.second.ms)}ms by sound with ${f.first.name} (r=${"%.2f".format(java.util.Locale.US, f.second.r)})")
                } else {
                    val ms = Settings.int(key, if (old) -85 else -45)
                    res += Note(false, "⚠ ${m.name}: صوته واطي أو ما سمع نفس الحكي، فالمزامنة تقديرية. قرّبه أو علّي صوته بويندوز.")
                    shift(a, ms * 1_000_000L)
                    a.put("fix", JSONObject().put("ms", ms).put("r", 0).put("ref", ""))
                    Hub.log("align ${m.name}: no clear shared sound, used last known ${ms}ms")
                }
                write(mf, o)
            } catch (t: Throwable) { Hub.log("align ${m.name}: $t") }
        }
        if (res.isNotEmpty()) notes[sid] = res
    }

    private fun write(f: File, o: JSONObject) {
        val tmp = File(f.path + ".tmp"); tmp.writeText(o.toString(), Charsets.UTF_8)
        java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
}
