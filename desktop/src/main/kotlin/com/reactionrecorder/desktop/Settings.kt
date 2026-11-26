package com.reactionrecorder.desktop

import org.json.JSONObject
import java.io.File

/** إعدادات البرنامج: ملف JSON صغير بمجلد المستخدم (مش بالمستودع) */
object Settings {
    val dir: File by lazy {
        System.getProperty("rr.settings")?.let { return@lazy File(it).also { f -> f.mkdirs() } }
        val base = System.getenv("APPDATA")?.let { File(it) } ?: File(System.getProperty("user.home"), ".config")
        File(base, "ReactionRecorderDesktop").also { it.mkdirs() }
    }
    private val file get() = File(dir, "settings.json")

    private val data: JSONObject by lazy {
        try { if (file.exists()) JSONObject(file.readText(Charsets.UTF_8)) else JSONObject() } catch (_: Throwable) { JSONObject() }
    }

    @Synchronized fun str(k: String): String? = if (data.has(k)) data.optString(k) else null
    @Synchronized fun int(k: String, def: Int): Int = data.optInt(k, def)

    @Synchronized fun put(k: String, v: Any) {
        data.put(k, v)
        try {
            val tmp = File(dir, "settings.json.tmp")
            tmp.writeText(data.toString(2), Charsets.UTF_8)
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        } catch (_: Throwable) {}
    }
}
