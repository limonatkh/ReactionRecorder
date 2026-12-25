package com.reactionrecorder

import java.io.File

/** كل قرارات التصدير (هي نفسها للمعاينة والتصدير النهائي؛ المعاينة فقط بدقة أخف) */
class RenderJob(
    val shots: List<PodShot>,
    /** الأجزاء المطلوبة من الجلسة [بداية، نهاية] بعد قص الصمت/الجمل */
    val segs: List<DoubleArray>,
    val vertical: Boolean,
    val label: String,
    val zooms: List<PZoom> = emptyList(),
    val captions: List<PodEngine.CapChunk> = emptyList(),
    val title: String = "",
    val titleSecs: Double = 3.0,
    val fade: Boolean = false,
    val height: Int = 720,
    val capSize: Float = 1f,
    val faces: Map<String, FaceTrack> = emptyMap(),
    /** معاينة: دقة 360، أدلة المناطق الآمنة، والناتج ملف مؤقت بدل المعرض */
    val preview: Boolean = false,
    val outFile: File? = null,
    /** بداية المعاينة على خط النسخة المعدّلة (لإظهار العنوان الافتتاحي فقط في بدايتها الحقيقية) */
    val outOffset: Double = 0.0,
    /** أرقام اللقطات اللي بيطلع فيها الاسم بالفيديو الكامل (عشان المعاينة تطابقه) — null = احسبها وقت الرسم */
    val nameShots: Set<Int>? = null,
    /** خطوط المناطق الآمنة (الحمرا) بالمعاينة — من «المزيد»، مطفية افتراضيًا */
    val guides: Boolean = false,
    /** تأطير الكاميرات: smart = كامل الصورة مع خلفية مموّهة إذا اختلف الاتجاه كثيرًا، وإلا ملء؛ fill = ملء مع قص؛ fit = الصورة كاملة دائمًا */
    val frame: String = "smart",
    /** عندما لا يوجد فيديو لشخص في لحظة ما: other = كاميرا أخرى متاحة، freeze = آخر صورة، card = بطاقة باسمه */
    val fill: String = "other",
    /** أشخاص يظهرون طول الوقت (مربعات صغيرة) */
    val pinned: List<Int> = emptyList(),
    /** إطار مضيء حول مربع من يتكلم */
    val glow: Boolean = false,
    /** لحظة قلب الكاميرا: freeze / other / blur */
    val flipFill: String = "freeze",
    /** قالب الشكل: المربع العائم، المقسوم، الأسماء، الثابتين، الكتابة */
    val tpl: PodTemplate = PodTemplate(),
    /** الوجوه للمربع العائم (القص على الوجه، أو إبعاده عن وجه اللي بيحكي) */
    val pipFaces: Map<String, FaceTrack> = emptyMap(),
    /** كاميرات جايبة أكثر من شخص (p0…): بالشاشة المقسومة بتطلع كاملة بدل القص على وجه واحد */
    val crowd: Set<String> = emptySet(),
    /** كم شخص بكل كاميرا حسب اختيارك (p0 → 1/2/3؛ ما في = تلقائي) */
    val count: Map<String, Int> = emptyMap(),
    /** فيديو قبل الحلقة وبعدها (بصوته) */
    val intro: File? = null,
    val outro: File? = null,
    /** فيديو بين الإنترو والحلقة (لوجو…) */
    val mid: File? = null,
    /** تدوير/قلب/قص كل مقطع */
    val introFx: ClipFx = ClipFx(),
    val midFx: ClipFx = ClipFx(),
    val outroFx: ClipFx = ClipFx(),
    /** الانتقال بين الإنترو والحلقة، وبين الحلقة والأوترو: black (تلاشي لأسود) / white (تلاشي لأبيض) / cut (قطع) / flash (ومضة) */
    val introTrans: String = "black",
    val introTransSec: Double = 0.3,
    val outroTrans: String = "black",
    val outroTransSec: Double = 0.3,
    /** لحظات التقريب السريع (بزمن الجلسة) */
    val punches: List<Double> = emptyList(),
    /** نصوصك الثابتة ({link}…) للعناصر الثابتة */
    val brand: Map<String, String> = emptyMap(),
    /** ما يصير بالمعرض لحد ما توافق (بعد ما تشوفه) */
    val hold: Boolean = false,
    /** طول الفيديو الناتج كامل (للمعاينة: عشان العناصر والشريط يحسبوا صح) */
    val totalOut: Double = 0.0,
)
