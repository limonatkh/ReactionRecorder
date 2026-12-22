package com.reactionrecorder.desktop

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Mixer
import javax.sound.sampled.TargetDataLine

/**
 * مايكات الكمبيوتر: كل مدخل صوت بويندوز = مايك لحاله، بدون حد للعدد.
 * التسجيل WAV مونو 16 بت (44100 إذا متاح، زي الجوال) مع أوقات على ساعة الكمبيوتر (نفس ساعة المدير، فما بدها مزامنة).
 */
object LocalMics {
    class Mic(val key: String, val mixerInfo: Mixer.Info) {
        /** معرّف ثابت للجلسة (حروف وأرقام بس) */
        val id: String = "pc-" + Integer.toHexString(key.hashCode())
        @Volatile var name: String = key
        @Volatile var on = false
        /** مربوط بأي كمرة (معرّف جهاز) — "" = لا شي */
        @Volatile var cam = ""
        @Volatile var level = 0
        @Volatile var loudAt = System.currentTimeMillis()
        @Volatile var clipAt = 0L
        @Volatile var error = ""
        @Volatile var rate = 44100
        @Volatile var channels = 1
        @Volatile var line: TargetDataLine? = null
        @Volatile var thread: Thread? = null
        // التسجيل
        @Volatile var rec: WavOut? = null
    }

    class WavOut(val file: File, val rate: Int) {
        private val raf = RandomAccessFile(file, "rw").also { it.setLength(0); it.write(ByteArray(44)) }
        @Volatile var frames = 0L; private set
        private val clock = MicClock(rate)
        val f0 get() = 0L
        val f1 get() = frames
        val t0 get() = clock.timeOf(0L)
        val t1 get() = clock.timeOf(frames)
        val ok get() = clock.ok
        @Synchronized fun write(b: ByteArray, n: Int, nowNs: Long) {
            raf.write(b, 0, n)
            frames += n / 2
            clock.add(frames, nowNs)
        }
        @Synchronized fun close() {
            val dataLen = frames * 2
            raf.seek(0)
            raf.write(header(dataLen, rate))
            raf.close()
        }
        private fun header(dataLen: Long, rate: Int): ByteArray {
            val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()); b.putInt((36 + dataLen).toInt()); b.put("WAVE".toByteArray())
            b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1); b.putInt(rate); b.putInt(rate * 2); b.putShort(2); b.putShort(16)
            b.put("data".toByteArray()); b.putInt(dataLen.toInt())
            return b.array()
        }
    }

    val mics = ConcurrentHashMap<String, Mic>()

    /** يقرأ مداخل الصوت من ويندوز (بيضل يحفظ الأسماء والربط بالإعدادات) */
    @Synchronized
    fun refresh() {
        val saved = try { Settings.str("mics")?.let { JSONObject(it) } } catch (_: Throwable) { null } ?: JSONObject()
        val seen = HashSet<String>()
        for (info in AudioSystem.getMixerInfo()) {
            val mixer = try { AudioSystem.getMixer(info) } catch (_: Throwable) { continue }
            val hasTarget = mixer.targetLineInfo.any { it is DataLine.Info && TargetDataLine::class.java.isAssignableFrom(it.lineClass) }
            if (!hasTarget) continue
            // «Primary Sound Capture Driver» نسخة من المايك الافتراضي: بنخبيها عشان ما يتكرر
            if (info.name.contains("Primary Sound Capture", true)) continue
            val key = info.name
            seen += key
            val m = mics.getOrPut(key) { Mic(key, info) }
            saved.optJSONObject(key)?.let { j ->
                m.name = j.optString("name", key).ifBlank { key }
                m.cam = j.optString("cam", "")
                if (j.optBoolean("on", false) && !m.on) setOn(m, true, persist = false)
            }
        }
        for (k in mics.keys.toList()) if (k !in seen) { mics[k]?.let { setOn(it, false, persist = false) }; mics.remove(k) }
    }

    private fun persist() {
        val o = JSONObject()
        for (m in mics.values) o.put(m.key, JSONObject().put("name", m.name).put("on", m.on).put("cam", m.cam))
        Settings.put("mics", o.toString())
    }

    fun rename(m: Mic, name: String) { m.name = name.take(40); persist() }
    fun link(m: Mic, cam: String) { m.cam = cam; persist() }

    /** يفتح المايك (للمستوى الحي) أو يسكّره */
    @Synchronized
    fun setOn(m: Mic, on: Boolean, persist: Boolean = true) {
        if (on && m.line == null) {
            m.error = ""
            var line: TargetDataLine? = null
            // بعض المايكات بويندوز بتقبل ستيريو بس: بنسجّل ستيريو وبنخلطه مونو
            loop@ for (ch in intArrayOf(1, 2)) for (rate in intArrayOf(44100, 48000)) {
                try {
                    val fmt = AudioFormat(rate.toFloat(), 16, ch, true, false)
                    val l = AudioSystem.getMixer(m.mixerInfo).getLine(DataLine.Info(TargetDataLine::class.java, fmt)) as TargetDataLine
                    l.open(fmt, rate / 5 * 2 * ch) // بفر 200ms
                    line = l; m.rate = rate; m.channels = ch; break@loop
                } catch (t: Throwable) { m.error = t.message ?: t.javaClass.simpleName }
            }
            if (line == null) { m.on = false; if (persist) persist(); return }
            m.error = ""
            m.line = line
            m.on = true
            line.start()
            val th = Thread({ readLoop(m, line) }, "mic-${m.id}").also { it.isDaemon = true }
            m.thread = th
            th.start()
        } else if (!on) {
            m.on = false
            stopRec(m)
            try { m.line?.stop(); m.line?.close() } catch (_: Throwable) {}
            m.line = null; m.level = 0
        }
        if (persist) persist()
    }

    private fun readLoop(m: Mic, line: TargetDataLine) {
        val ch = m.channels
        val raw = ByteArray(m.rate / 50 * 2 * ch) // 20ms
        val buf = ByteArray(m.rate / 50 * 2)
        var peak = 0; var n0 = 0
        while (m.line === line) {
            val nr = try { line.read(raw, 0, raw.size) } catch (_: Throwable) { -1 }
            if (nr <= 0) { if (m.line === line) { m.error = "المايك وقف"; m.level = 0 }; break }
            val now = System.nanoTime()
            // ستيريو ← مونو (متوسط القناتين)
            val n = if (ch == 1) { System.arraycopy(raw, 0, buf, 0, nr); nr } else {
                var o = 0; var k = 0
                while (k + 3 < nr) {
                    val l = (raw[k].toInt() and 0xFF) or (raw[k + 1].toInt() shl 8)
                    val r = (raw[k + 2].toInt() and 0xFF) or (raw[k + 3].toInt() shl 8)
                    val s = (l + r) / 2
                    buf[o] = (s and 0xFF).toByte(); buf[o + 1] = (s shr 8).toByte()
                    o += 2; k += 4
                }
                o
            }
            try { m.rec?.write(buf, n, now) } catch (t: Throwable) { m.error = "ما قدرت أكتب الملف: ${t.message}" }
            var i = 0
            while (i + 1 < n) {
                val s = (buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)
                val a = if (s < 0) -s else s
                if (a > peak) peak = a
                i += 2
            }
            n0 += n
            if (n0 >= m.rate / 10 * 2) { // كل 100ms
                m.level = peak.coerceAtMost(32767); peak = 0; n0 = 0
                val t = System.currentTimeMillis()
                if (m.level > Hub.SILENT_LEVEL) m.loudAt = t
                if (m.level >= Hub.CLIP_LEVEL) m.clipAt = t
            }
        }
    }

    fun active(): List<Mic> = mics.values.filter { it.on && it.line != null }

    /** يبدأ التسجيل بملف الجلسة */
    fun startRec(m: Mic, sessionId: String) {
        val dir = SessionStore.devDir(sessionId, m.id)
        m.rec = WavOut(File(dir, "audio.wav"), m.rate)
        m.loudAt = System.currentTimeMillis(); m.clipAt = 0
    }

    /** يوقف ويكتب meta.json (نفس صيغة الجوال) — بيرجع true إذا في صوت انسجل */
    fun stopRec(m: Mic, sessionId: String? = null): Boolean {
        val r = m.rec ?: return false
        m.rec = null
        try { r.close() } catch (_: Throwable) {}
        if (sessionId == null || !r.ok) return r.frames > 0
        val o = JSONObject().put("v", 1).put("session", sessionId).put("dev", m.id).put("role", "mic").put("name", m.name)
            .put("audio", JSONObject().put("file", "audio.wav").put("rate", r.rate).put("frames", r.frames)
                .put("f0", r.f0).put("t0", r.t0).put("f1", r.f1).put("t1", r.t1).put("tsOk", true).put("fallbackStart", r.t0).put("clockV", 2))
            .put("clock", "pc")
        try { File(SessionStore.devDir(sessionId, m.id), "meta.json").writeText(o.toString(), Charsets.UTF_8) } catch (_: Throwable) {}
        return r.frames > 0
    }
}
