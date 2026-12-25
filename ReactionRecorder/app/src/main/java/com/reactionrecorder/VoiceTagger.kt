package com.reactionrecorder

import android.content.Context
import kotlin.math.max

/** مصنّف الأصوات YAMNet على الجوال (اللابتوب إله نسخته) */
class VoiceTagger private constructor(ctx: Context) {
    val clf: com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifier
    init {
        val opts = com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifier.AudioClassifierOptions.builder()
            .setBaseOptions(com.google.mediapipe.tasks.core.BaseOptions.builder().setModelAssetPath("yamnet.tflite").build())
            .setRunningMode(com.google.mediapipe.tasks.audio.core.RunningMode.AUDIO_CLIPS)
            .setMaxResults(10)
            .build()
        clf = com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifier.createFromOptions(ctx, opts)
    }

    /** أعلى نتيجة لكل تصنيف عبر النوافذ */
    fun classify(x: FloatArray): Map<String, Float> {
        val fmt = com.google.mediapipe.tasks.components.containers.AudioData.AudioDataFormat.builder().setNumOfChannels(1).setSampleRate(16000f).build()
        val data = com.google.mediapipe.tasks.components.containers.AudioData.create(fmt, x.size)
        data.load(x)
        val res = clf.classify(data)
        val out = HashMap<String, Float>()
        for (cr in res.classificationResults()) for (cl in cr.classifications()) for (c in cl.categories()) {
            val n = c.categoryName()
            out[n] = max(out[n] ?: 0f, c.score())
        }
        return out
    }

    fun close() { try { clf.close() } catch (_: Throwable) {} }

    companion object {
        /** null = المصنّف مش موجود: بنكمل بطبقة نوع الصوت بس */
        fun openOrNull(ctx: Context): VoiceTagger? = try {
            ctx.assets.open("yamnet.tflite").close()
            VoiceTagger(ctx)
        } catch (_: Throwable) { null }
    }
}
