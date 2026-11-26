package com.reactionrecorder.desktop

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/*
 * نسخة من SessionStore.kt تبع الجوال، بنفس صيغة session.json بالزبط (عشان المرحلة 5: نبعت الجلسة للجوال يمنتجها).
 * الفرق الوحيد: ساعة المدير هون System.nanoTime() تبع الكمبيوتر، مش elapsedRealtime تبع الجوال.
 * extra.hubClock = "pc" بيقول هيك؛ وقت التسليم للجوال بنحوّل الأوقات لساعته.
 */

/** عيّنة مزامنة: ساعة الجهاز = ساعة المدير + theta عند الزمن m (نانو ثانية) */
class DevSample(val m: Long, val theta: Long, val rtt: Long)

class DevInfo(var id: String, var name: String, var role: String) {
    val samples = ArrayList<DevSample>()
    var started = false
    var uploaded = false
    var stopped = false
    var gain = 1f
    var nudgeMs = 0
    var useAudio = true
    var useVideo = true
    var videoLatencyMs = 80
    var rot = 0
    var pos = -1
    var size = 1f
}

class SessionInfo(var id: String) {
    var wallMs = 0L
    var startElapsedNs = 0L
    var endElapsedNs = 0L
    val pauses = ArrayList<LongArray>()
    var mainUri = ""
    var mainName = ""
    var micGain = 1f
    var srcGain = 0.8f
    var hasWav = false
    var ended = false
    var merged = false
    var mergedUri = ""
    var overlayUri = ""
    var kind = ""
    var extra = ""
    val devices = LinkedHashMap<String, DevInfo>()
}

object SessionStore {
    /** التسجيلات كبيرة: بمجلد المستندات مش بإعدادات البرنامج */
    val root: File by lazy {
        // التجارب بتكتب بمجلد مؤقت، مش بمستندات صاحب الجهاز
        System.getProperty("rr.sessions")?.let { return@lazy File(it).also { f -> f.mkdirs() } }
        val docs = File(System.getProperty("user.home"), "Documents")
        File(if (docs.isDirectory) docs else File(System.getProperty("user.home")), "ReactionRecorder${File.separator}sessions").also { it.mkdirs() }
    }

    fun dir(id: String): File = File(root, safe(id)).also { it.mkdirs() }
    fun devDir(id: String, dev: String): File = File(dir(id), safe(dev)).also { it.mkdirs() }
    fun safe(s: String): String = s.replace(Regex("[^A-Za-z0-9_-]"), "_")

    @Synchronized
    fun create(id: String): SessionInfo {
        val s = SessionInfo(id)
        s.wallMs = System.currentTimeMillis()
        save(s)
        return s
    }

    fun toJson(s: SessionInfo): JSONObject {
        val o = JSONObject()
        o.put("id", s.id).put("wall", s.wallMs).put("start", s.startElapsedNs).put("end", s.endElapsedNs)
        o.put("uri", s.mainUri).put("name", s.mainName).put("micGain", s.micGain.toDouble()).put("srcGain", s.srcGain.toDouble())
        o.put("wav", s.hasWav).put("ended", s.ended).put("merged", s.merged).put("mergedUri", s.mergedUri).put("overlayUri", s.overlayUri).put("kind", s.kind).put("extra", s.extra)
        val p = JSONArray()
        for (x in s.pauses) p.put(JSONArray().put(x[0]).put(x[1]))
        o.put("pauses", p)
        val d = JSONArray()
        for (dv in s.devices.values) {
            val j = JSONObject()
            j.put("id", dv.id).put("name", dv.name).put("role", dv.role)
            j.put("started", dv.started).put("uploaded", dv.uploaded).put("stopped", dv.stopped)
            j.put("gain", dv.gain.toDouble()).put("nudge", dv.nudgeMs).put("useA", dv.useAudio).put("useV", dv.useVideo).put("vlat", dv.videoLatencyMs).put("rot", dv.rot).put("pos", dv.pos).put("size", dv.size.toDouble())
            val sm = JSONArray()
            for (x in dv.samples) sm.put(JSONArray().put(x.m).put(x.theta).put(x.rtt))
            j.put("samples", sm)
            d.put(j)
        }
        o.put("devices", d)
        return o
    }

    @Synchronized
    fun save(s: SessionInfo) {
        try {
            val f = File(dir(s.id), "session.json")
            val tmp = File(f.parentFile, "session.json.tmp")
            tmp.writeText(toJson(s).toString(), Charsets.UTF_8)
            if (f.exists()) f.delete()
            tmp.renameTo(f)
        } catch (_: Throwable) {}
    }

    fun fromJson(o: JSONObject): SessionInfo {
        val s = SessionInfo(o.getString("id"))
        s.wallMs = o.optLong("wall")
        s.startElapsedNs = o.optLong("start")
        s.endElapsedNs = o.optLong("end")
        s.mainUri = o.optString("uri")
        s.mainName = o.optString("name")
        s.micGain = o.optDouble("micGain", 1.0).toFloat()
        s.srcGain = o.optDouble("srcGain", 0.8).toFloat()
        s.hasWav = o.optBoolean("wav")
        s.ended = o.optBoolean("ended")
        s.merged = o.optBoolean("merged")
        s.mergedUri = o.optString("mergedUri")
        s.overlayUri = o.optString("overlayUri")
        s.kind = o.optString("kind")
        s.extra = o.optString("extra")
        o.optJSONArray("pauses")?.let { p -> for (i in 0 until p.length()) { val a = p.getJSONArray(i); s.pauses.add(longArrayOf(a.getLong(0), a.getLong(1))) } }
        o.optJSONArray("devices")?.let { d ->
            for (i in 0 until d.length()) {
                val j = d.getJSONObject(i)
                val dv = DevInfo(j.getString("id"), j.optString("name", "device"), j.optString("role", "mic"))
                dv.started = j.optBoolean("started"); dv.uploaded = j.optBoolean("uploaded"); dv.stopped = j.optBoolean("stopped")
                dv.gain = j.optDouble("gain", 1.0).toFloat(); dv.nudgeMs = j.optInt("nudge")
                dv.useAudio = j.optBoolean("useA", true); dv.useVideo = j.optBoolean("useV", true)
                dv.videoLatencyMs = j.optInt("vlat", 80); dv.rot = j.optInt("rot", 0); dv.pos = j.optInt("pos", -1); dv.size = j.optDouble("size", 1.0).toFloat()
                j.optJSONArray("samples")?.let { sm -> for (k in 0 until sm.length()) { val a = sm.getJSONArray(k); dv.samples.add(DevSample(a.getLong(0), a.getLong(1), a.getLong(2))) } }
                s.devices[dv.id] = dv
            }
        }
        return s
    }

    @Synchronized
    fun load(id: String): SessionInfo? = try {
        val f = File(File(root, safe(id)), "session.json")
        if (!f.exists()) null else fromJson(JSONObject(f.readText(Charsets.UTF_8)))
    } catch (_: Throwable) { null }

    @Synchronized
    fun list(): List<SessionInfo> =
        (root.listFiles()?.filter { it.isDirectory } ?: emptyList()).mapNotNull { load(it.name) }.sortedByDescending { it.wallMs }

    @Synchronized
    fun update(id: String, block: (SessionInfo) -> Unit) {
        val s = load(id) ?: return
        block(s)
        save(s)
    }

    @Synchronized
    fun addSamples(id: String, devId: String, smp: List<DevSample>) {
        if (smp.isEmpty()) return
        val s = load(id) ?: return
        val dv = s.devices[devId] ?: return
        dv.samples.addAll(smp)
        while (dv.samples.size > 300) dv.samples.removeAt(1) // نحتفظ بأول عيّنة (زي الجوال)
        save(s)
    }

    /** جلسات فيها هالجهاز وملفاته لسا ما وصلت */
    @Synchronized
    fun pendingFor(devId: String): List<SessionInfo> = list().filter { s -> s.devices[devId]?.let { it.started && !it.uploaded } == true }
}
