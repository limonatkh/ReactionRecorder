package com.reactionrecorder

import android.content.Context
import org.json.JSONObject
import java.io.File

/* بدائل اللابتوب لأجزاء الجوال اللي معتمدة على أندرويد. الباقي (القواعد، التحليل، المشاريع) ملفات الجوال نفسها. */

/** واجهة اللابتوب عربي بس */
object L { val ar get() = true; val lang get() = "ar" }
fun tx(ar: String, @Suppress("UNUSED_PARAMETER") en: String): String = ar

/** مصنّف الأصوات YAMNet لسا مش باللابتوب: بيشتغل بطبقة نوع الصوت، واللي مش أكيد بيطلع بالمراجعة */
class VoiceTagger private constructor() {
    fun classify(@Suppress("UNUSED_PARAMETER") x: FloatArray): Map<String, Float> = emptyMap()
    fun close() {}
    companion object { fun openOrNull(@Suppress("UNUSED_PARAMETER") ctx: Context): VoiceTagger? = null }
}

/** كشف الوجوه على اللابتوب لسا ما في: الكادر زي ما انصوّر */
object PodFaces {
    fun crowdProbe(@Suppress("UNUSED_PARAMETER") ctx: Context, sid: String, dev: String, rot: Int): Float = -1f
    fun load(@Suppress("UNUSED_PARAMETER") ctx: Context, sid: String, dev: String): FaceTrack? = null
}

/** التفريغ والتحليل الدلالي: بنقرأ اللي عمله الجوال إذا موجود */
object PodAI {
    private fun file(ctx: Context, sid: String, n: String) = File(SessionStore.dir(ctx, sid), n)
    fun loadTranscript(ctx: Context, sid: String): Transcript? = try { file(ctx, sid, "transcript.json").takeIf { it.exists() }?.let { Transcript.fromJson(JSONObject(it.readText())) } } catch (_: Throwable) { null }
    fun saveTranscript(ctx: Context, sid: String, t: Transcript) { try { file(ctx, sid, "transcript.json").writeText(t.toJson().toString()) } catch (_: Throwable) {} }
    fun loadSemantic(ctx: Context, sid: String): Semantic? = try { file(ctx, sid, "semantic.json").takeIf { it.exists() }?.let { Semantic.fromJson(JSONObject(it.readText())) } } catch (_: Throwable) { null }
}
