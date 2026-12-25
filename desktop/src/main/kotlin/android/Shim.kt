@file:Suppress("PackageDirectoryMismatch", "unused")

package android.content

import org.json.JSONObject
import java.io.File
import java.io.InputStream

/*
 * أصغر جزء من أندرويد بتحتاجه ملفات المونتاج المشتركة (الجوال هو الأصل): وين الملفات، والإعدادات الصغيرة.
 * هيك اللابتوب بيشغّل نفس كود الجوال بدون نسخة ثانية منه. القائمة ببناء Gradle (sharedPhoneFiles).
 */
open class Context(private val sessionsRoot: File, private val dataDir: File) {
    val filesDir: File get() = dataDir.also { it.mkdirs() }
    val cacheDir: File get() = File(dataDir, "cache").also { it.mkdirs() }
    fun getExternalFilesDir(type: String?): File = if (type == "sessions") sessionsRoot else File(dataDir, type ?: "").also { it.mkdirs() }
    val assets = Assets()
    private val prefs = HashMap<String, SharedPreferences>()
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = synchronized(prefs) { prefs.getOrPut(name) { SharedPreferences(File(filesDir, "$name.json")) } }

    class Assets { fun open(name: String): InputStream = throw java.io.FileNotFoundException(name) }

    companion object { const val MODE_PRIVATE = 0 }
}

class SharedPreferences(private val file: File) {
    private val o: JSONObject = try { if (file.exists()) JSONObject(file.readText(Charsets.UTF_8)) else JSONObject() } catch (_: Throwable) { JSONObject() }

    @Synchronized fun getString(k: String, def: String?): String? = if (o.has(k)) o.optString(k) else def
    @Synchronized fun getBoolean(k: String, def: Boolean) = o.optBoolean(k, def)
    @Synchronized fun getInt(k: String, def: Int) = o.optInt(k, def)
    @Synchronized fun getLong(k: String, def: Long) = o.optLong(k, def)
    @Synchronized fun getFloat(k: String, def: Float) = o.optDouble(k, def.toDouble()).toFloat()
    @Synchronized fun contains(k: String) = o.has(k)
    fun edit() = Editor()

    inner class Editor {
        private val put = LinkedHashMap<String, Any?>()
        fun putString(k: String, v: String?) = apply { put[k] = v }
        fun putBoolean(k: String, v: Boolean) = apply { put[k] = v }
        fun putInt(k: String, v: Int) = apply { put[k] = v }
        fun putLong(k: String, v: Long) = apply { put[k] = v }
        fun putFloat(k: String, v: Float) = apply { put[k] = v.toDouble() }
        fun remove(k: String) = apply { put[k] = null }
        fun apply() { commit() }
        fun commit(): Boolean = synchronized(this@SharedPreferences) {
            for ((k, v) in put) if (v == null) o.remove(k) else o.put(k, v)
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.path + ".tmp"); tmp.writeText(o.toString(), Charsets.UTF_8)
                java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING); true
            } catch (_: Throwable) { false }
        }
    }
}
