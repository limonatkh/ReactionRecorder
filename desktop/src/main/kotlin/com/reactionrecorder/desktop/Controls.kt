package com.reactionrecorder.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

/** إعدادات الواجهة بس (مش بتنبعت للجوال) */
object UiPrefs {
    val guides = mutableStateMapOf<String, Boolean>()
    val open = mutableStateMapOf<String, Boolean>()
    /** آخر لمسة فوكس: (x, y, وقت) */
    val tap = mutableStateMapOf<String, Triple<Float, Float, Long>>()
    /** التبويب المفتوح: dev الأجهزة / ppl الأشخاص / mic مايكات الكمبيوتر / ses كل الجلسات */
    val tab = mutableStateOf(System.getenv("RR_TAB") ?: "dev")
    /** لوحة الربط (الباركود) ظاهرة؟ محفوظة */
    val pair = mutableStateOf(Settings.str("showPair") != "false")
    fun showPair(on: Boolean) { pair.value = on; Settings.put("showPair", on.toString()) }
    /** مكان أزرار القفل فوق الدائرة: الكبسة عليها ما لازم تنقل الفوكس */
    val btnRect = mutableMapOf<String, androidx.compose.ui.geometry.Rect>()
}

/** صورة المعاينة: لمسة = فوكس على هالنقطة، وخطوط مساعدة (أثلاث) إذا مفعّلة */
@Composable
fun PreviewImage(l: DevView, f: ImageBitmap) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bw = constraints.maxWidth.toFloat(); val bh = constraints.maxHeight.toFloat()
        val sc = minOf(bw / f.width, bh / f.height)
        val dw = f.width * sc; val dh = f.height * sc
        val ox = (bw - dw) / 2; val oy = (bh - dh) / 2
        Image(
            f, contentDescription = l.name, contentScale = ContentScale.Fit,
            // المفاتيح لازم تشمل المقاس: لما المعاينة تكبر/تصغر الحسبة القديمة كانت تحط الدائرة بعيد عن الماوس
            modifier = Modifier.fillMaxSize().pointerInput(l.id, ox, oy, dw, dh) {
                detectTapGestures { p ->
                    if (UiPrefs.btnRect[l.id]?.contains(p) == true) return@detectTapGestures // الكبسة كانت على زر القفل/الشمس
                    val x = ((p.x - ox) / dw).coerceIn(0f, 1f); val y = ((p.y - oy) / dh).coerceIn(0f, 1f)
                    Hub.sendCfg(l.id, JSONObject().put("afx", x.toDouble()).put("afy", y.toDouble()))
                    UiPrefs.tap[l.id] = Triple(x, y, System.currentTimeMillis())
                }
            },
        )
        Canvas(Modifier.fillMaxSize()) {
            if (UiPrefs.guides[l.id] == true) {
                val c = Color.White.copy(alpha = 0.45f)
                for (i in 1..2) {
                    drawLine(c, Offset(ox + dw * i / 3, oy), Offset(ox + dw * i / 3, oy + dh), 1.5f)
                    drawLine(c, Offset(ox, oy + dh * i / 3), Offset(ox + dw, oy + dh * i / 3), 1.5f)
                }
            }
        }
        // دائرة الفوكس: بتضل ظاهرة 4 ثواني بعد اللمسة، أو طول ما في قفل. فوقها زرين: 🔒 قفل الفوكس، ☀ قفل الإضاءة
        val c = l.cfgs
        val afLocked = c?.optBoolean("afLock") == true
        val aeLocked = c?.optBoolean("aeLock") == true
        val v2 = c?.optInt("v", 1) == 2
        val tp = UiPrefs.tap[l.id]
        val show = tp != null && System.currentTimeMillis() - tp.third < 4000
        if (!(v2 && (show || afLocked || aeLocked))) UiPrefs.btnRect.remove(l.id)
        if (v2 && (show || afLocked || aeLocked)) {
            val x = tp?.first ?: 0.5f; val y = tp?.second ?: 0.5f
            val cx = ox + dw * x; val cy = oy + dh * y
            val d = androidx.compose.ui.platform.LocalDensity.current
            val r = with(d) { 22.dp.toPx() }
            val btn = with(d) { 36.dp.toPx() }
            val gap = with(d) { 8.dp.toPx() }
            // بعد القفل بـ 3 ثواني بدون لمس: الدائرة والأزرار بيصيروا باهتين (أبيض شفاف) عشان ما يغطّوا الصورة.
            // الماوس فوقهم أو كبسة عليهم بترجّعهم.
            val rowHover = remember(l.id) { androidx.compose.foundation.interaction.MutableInteractionSource() }
            val hovering by rowHover.collectIsHoveredAsState()
            if (hovering && tp != null && System.currentTimeMillis() - tp.third > 1000) UiPrefs.tap[l.id] = Triple(x, y, System.currentTimeMillis())
            val faded = (afLocked || aeLocked) && !hovering && System.currentTimeMillis() - (tp?.third ?: 0L) > 3000
            val alpha by androidx.compose.animation.core.animateFloatAsState(if (faded) 0.35f else 1f, androidx.compose.animation.core.tween(400), label = "ringFade")
            val ringCol = if (afLocked && !faded) LockYellow else Color.White
            Canvas(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
                // ظل غامق تحت الدائرة عشان تبين على أي خلفية (فاتحة أو غامقة)
                if (!faded) drawCircle(Color(0x99000000), r, Offset(cx, cy), style = Stroke(with(d) { 5.dp.toPx() }))
                drawCircle(ringCol, r, Offset(cx, cy), style = Stroke(with(d) { 2.5.dp.toPx() }))
                drawCircle(ringCol, with(d) { 2.dp.toPx() }, Offset(cx, cy))
            }
            val top = (cy - r - gap - btn).let { if (it < 0f) cy + r + gap else it } // ما في مكان فوق؟ تحتها
            val wake = { UiPrefs.tap[l.id] = Triple(x, y, System.currentTimeMillis()) }
            // Box بمحاذاة يسار مطلقة: بالعربي TopStart = يمين، وكان يدفع الأزرار لبرّا الصورة
            Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.AbsoluteAlignment.TopLeft) { Row(
                Modifier.absoluteOffset { androidx.compose.ui.unit.IntOffset((cx - btn - gap / 2).toInt(), top.toInt()) }
                    .onGloballyPositioned { UiPrefs.btnRect[l.id] = it.boundsInParent() }
                    .hoverable(rowHover)
                    .graphicsLayer { this.alpha = alpha },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RingBtn(afLocked && !faded, if (afLocked) "الفوكس مقفول هون — اكبس لتفتحه" else "اقفل الفوكس على هالنقطة", { on, col -> drawLock(afLocked, col) }) {
                    if (faded) { wake(); return@RingBtn } // أول كبسة على الباهت بس بترجّعه
                    val o = JSONObject().put("afLock", !afLocked)
                    if (!afLocked) o.put("focusDist", -1.0).put("afx", x.toDouble()).put("afy", y.toDouble()) // القفل بيرجع للفوكس التلقائي ويثبّته هون
                    Hub.sendCfg(l.id, o); wake()
                }
                RingBtn(aeLocked && !faded, if (aeLocked) "الإضاءة مقفولة — اكبس لتفتحها" else "اقفل الإضاءة (السطوع ما يتغيّر)", { on, col -> drawSun(aeLocked, col) }) {
                    if (faded) { wake(); return@RingBtn }
                    Hub.sendCfg(l.id, JSONObject().put("aeLock", !aeLocked)); wake()
                }
            } }
        }
    }
}

private val LockYellow = Color(0xFFFFC83D)

/** زر دائري فوق دائرة الفوكس: مفتوح = خلفية سودا وأيقونة بيضا؛ مقفول = خلفية سودا بإطار أصفر وأيقونة صفرا */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun RingBtn(on: Boolean, tip: String, icon: androidx.compose.ui.graphics.drawscope.DrawScope.(Boolean, Color) -> Unit, onClick: () -> Unit) {
    TooltipArea(tooltip = { Surface(color = Color(0xEE222222), shape = RoundedCornerShape(6.dp)) { Text(tip, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(6.dp)) } }) {
        // لما الماوس يمرّ: الزر بيكبر شوي، خلفيته بتفتح، إطاره بيضوي، والماوس بيصير إيد
        val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val hover by src.collectIsHoveredAsState()
        val scale by androidx.compose.animation.core.animateFloatAsState(if (hover) 1.18f else 1f, label = "ringBtn")
        Box(
            Modifier.size(36.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(RoundedCornerShape(18.dp))
                .background(if (hover) Color(0xF0303030) else Color(0xE6000000))
                .border(androidx.compose.foundation.BorderStroke(if (hover) 2.5.dp else 2.dp, if (on) LockYellow else if (hover) Color.White else Color(0x66FFFFFF)), RoundedCornerShape(18.dp))
                .hoverable(src)
                .pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand)
                .pointerInput(on) { detectTapGestures { onClick() } },
        ) { Canvas(Modifier.fillMaxSize().padding(9.dp)) { icon(on, if (on) LockYellow else Color.White) } }
    }
}

/** قفل: جسم مربع + حلقة فوقه (مفتوحة لفوق وعالجنب لما مش مقفول) */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLock(on: Boolean, c: Color) {
    val w = size.width; val h = size.height
    val bodyTop = h * 0.45f
    drawRoundRect(c, Offset(w * 0.12f, bodyTop), androidx.compose.ui.geometry.Size(w * 0.76f, h - bodyTop), androidx.compose.ui.geometry.CornerRadius(w * 0.12f))
    val sw = w * 0.13f
    val left = w * 0.27f; val right = w * 0.73f
    val lift = if (on) 0f else h * 0.12f
    drawArc(c, 180f, 180f, false, Offset(left, h * 0.05f - lift), androidx.compose.ui.geometry.Size(right - left, h * 0.5f), style = Stroke(sw))
    drawLine(c, Offset(right, h * 0.30f - lift), Offset(right, bodyTop), sw) // الطرف اليمين دايمًا نازل
    if (on) drawLine(c, Offset(left, h * 0.30f), Offset(left, bodyTop), sw) // الطرف الشمال بس لما مقفول
}

/** شمس: دائرة + 8 أشعة */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSun(on: Boolean, c: Color) {
    val cx = size.width / 2; val cy = size.height / 2
    val r = size.minDimension * 0.22f
    if (on) drawCircle(c, r, Offset(cx, cy)) else drawCircle(c, r, Offset(cx, cy), style = Stroke(size.minDimension * 0.1f))
    for (i in 0 until 8) {
        val a = Math.toRadians(i * 45.0)
        val r1 = size.minDimension * 0.36f; val r2 = size.minDimension * 0.5f
        drawLine(c, Offset(cx + (r1 * Math.cos(a)).toFloat(), cy + (r1 * Math.sin(a)).toFloat()), Offset(cx + (r2 * Math.cos(a)).toFloat(), cy + (r2 * Math.sin(a)).toFloat()), size.minDimension * 0.09f)
    }
}

/** لوحة التحكم الكاملة تحت كل جهاز */
@Composable
fun Controls(l: DevView, always: Boolean = false) {
    val open = always || UiPrefs.open[l.id] == true
    if (!always) TextButton(onClick = { UiPrefs.open[l.id] = !open }, contentPadding = PaddingValues(horizontal = 6.dp)) {
        Text(if (open) "▲ خبّي التحكم" else "▼ تحكم بالكمرة والمايك", fontSize = 13.sp)
    }
    if (!open) return
    val c = l.cfgs ?: JSONObject()
    val k = l.caps ?: JSONObject()
    val v2 = c.optInt("v", 1) >= 2
    val rec = l.recording
    fun send(vararg kv: Pair<String, Any>) { val o = JSONObject(); for ((a, b) in kv) o.put(a, b); Hub.sendCfg(l.id, o) }

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Panel).padding(8.dp)) {
        NameField(l)
        if (!v2) Text("تطبيق الجوال قديم: التحكم الكامل (قفل الفوكس والإضاءة…) بده نسخة 5.9.0 أو أحدث.", color = Accent, fontSize = 12.sp)

        if (l.role == "both") {
            Section("الكمرة")
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallBtn("اقلب الكمرة") { Hub.flip(l.id) }
                if (v2) SmallBtn("أعد تشغيلها") { send("restartCam" to true) }
                Spacer(Modifier.weight(1f))
                Toggle("خطوط", UiPrefs.guides[l.id] == true) { UiPrefs.guides[l.id] = it }
            }
            if (k.optBoolean("flash")) Toggle("الفلاش", c.optBoolean("torch")) { send("torch" to it) }
            c.optString("torchErr").takeIf { it.isNotEmpty() && c.optBoolean("torch") }?.let { Text("⚠ $it", color = Accent, fontSize = 12.sp) }
            val zmin = k.optDouble("zmin", 1.0).toFloat(); val zmax = k.optDouble("zmax", 1.0).toFloat()
            if (zmax > zmin) SliderRow("الزوم", c.optDouble("zoom", 1.0).toFloat(), zmin..zmax, { String.format(java.util.Locale.US, "×%.1f", it) }) { send("zoom" to it.toDouble()) }

            Section("الفوكس")
            Text("اكبس على الصورة لتضبط الفوكس على نقطة.", color = TextDim, fontSize = 12.sp)
            val manual = c.optDouble("focusDist", -1.0) >= 0
            if (v2) Toggle("قفل الفوكس (ما بيتغيّر لو الشخص تحرك)", c.optBoolean("afLock"), enabled = !manual) { send("afLock" to it) }
            if (v2 && k.optBoolean("manualFocus")) {
                val mf = k.optDouble("minFocus", 10.0).toFloat()
                Toggle("فوكس يدوي بالمسافة", manual) { send("focusDist" to if (it) (mf / 4).toDouble() else -1.0) }
                if (manual) SliderRow("المسافة", c.optDouble("focusDist", 0.0).toFloat(), 0f..mf, ::distText) { send("focusDist" to it.toDouble()) }
            }

            Section("الإضاءة والألوان")
            val emin = k.optInt("emin", 0); val emax = k.optInt("emax", 0)
            if (emax > emin) SliderRow("الإضاءة", c.optInt("exp", 0).toFloat(), emin.toFloat()..emax.toFloat(), { (if (it > 0) "+" else "") + it.toInt() }, steps = emax - emin - 1) { send("exp" to it.toInt()) }
            if (v2 && k.optBoolean("aeLockOk", true)) Toggle("قفل الإضاءة", c.optBoolean("aeLock")) { send("aeLock" to it) }
            if (v2) {
                val modes = k.optJSONArray("awbModes")?.let { a -> List(a.length()) { a.optString(it) } } ?: listOf("auto")
                Chips(modes, c.optString("awb", "auto"), ::awbText) { send("awb" to it) }
                if (k.optBoolean("awbLockOk", true)) Toggle("قفل الألوان", c.optBoolean("awbLock")) { send("awbLock" to it) }
            }

            Section(if (rec) "الصورة (بتتغيّر بس قبل التسجيل)" else "الصورة")
            Chips(listOf("480", "720", "1080"), c.optInt("q", 720).toString(), { "${it}p" }, enabled = !rec) { send("q" to it.toInt()) }
            if (v2) {
                val fps = k.optJSONArray("fpsRanges")?.let { a -> List(a.length()) { a.optInt(it).toString() } }?.ifEmpty { null } ?: listOf("30")
                Chips(fps, c.optInt("fps", 30).toString(), { "$it إطار" }, enabled = !rec) { send("fps" to it.toInt()) }
            }
            Chips(listOf("auto", "portrait", "landscape"), c.optString("orient", "auto"), { mapOf("auto" to "اتجاه تلقائي", "portrait" to "طولي", "landscape" to "عرضي")[it]!! }, enabled = !rec) { send("orient" to it) }
            if (v2) Toggle("تثبيت الصورة", c.optBoolean("stab", true), enabled = !rec) { send("stab" to it) }
            if (v2) Lenses(c, k, rec) { send("lens" to it) }
        }

        Section("المايك")
        SliderRow("تكبير الصوت", c.optDouble("gain", 1.0).toFloat(), 0.1f..4f, { String.format(java.util.Locale.US, "×%.1f", it) }) { send("gain" to it.toDouble()) }
        Chips(listOf("0", "1", "2"), c.optInt("aSrc", 0).toString(), { mapOf("0" to "طبيعي", "1" to "المحيط", "2" to "صوته بس")[it]!! }, enabled = !rec) { send("aSrc" to it.toInt()) }
        Toggle("ما تستعمل صوته بالمونتاج", l.muted) { Hub.setMuted(l.id, it) }

        Section("شاشة الجوال")
        if (!v2) Text("بده نسخة 5.9.0 من تطبيق الجوال.", color = TextDim, fontSize = 12.sp)
        else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (l.screenOn == false) SmallBtn("صحّي الشاشة") { send("wakeNow" to true) }
                else SmallBtn("طفّي الشاشة هلأ") { send("lockNow" to true) }
                l.screenOn?.let { Text(if (it) "  الشاشة شغّالة" else "  الشاشة مطفية", color = TextDim, fontSize = 12.sp) }
            }
            Text("بعد ما يبلّش التسجيل:", color = TextDim, fontSize = 12.sp)
            Chips(listOf("off", "now", "10s"), c.optString("screenOff", "off"), { mapOf("off" to "خليها", "now" to "طفّيها فورًا", "10s" to "بعد 10 ثواني")[it]!! }) { send("screenOff" to it) }
            Toggle("وضع التوفير (والشاشة مطفية: معاينة كل 15 ثانية، بدون اهتزاز)", c.optBoolean("saver")) { send("saver" to it) }
            if (c.has("adminOk") && !c.optBoolean("adminOk")) Text("أول مرة: الجوال رح يطلب إذن «مسؤول الجهاز» عشان يقدر يطفّي الشاشة. وافق عليه مرة وحدة.", color = Accent, fontSize = 12.sp)
            Text("الشاشة بتنطفي فعليًا (مش تعتيم). التسجيل بيضل شغّال، والجوال بيهزّ لما يبلّش ويوقف.", color = TextDim, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Lenses(c: JSONObject, k: JSONObject, rec: Boolean, onPick: (String) -> Unit) {
    val arr = k.optJSONArray("lenses") ?: return
    val front = c.optBoolean("front")
    val same = List(arr.length()) { arr.optJSONObject(it) }.filter { it != null && it.optBoolean("front") == front }.sortedBy { it.optDouble("focal") }
    if (same.size < 2) return
    val cur = k.optString("lens")
    val names = same.mapIndexed { i, o -> o.optString("id") to when { i == 0 -> "واسعة"; i == same.size - 1 && same.size > 2 -> "مقرّبة"; else -> "عادية" } + " (${o.optString("id")})" }.toMap()
    Chips(same.map { it.optString("id") }, cur, { names[it] ?: it }, enabled = !rec, onPick = onPick)
}

@Composable
private fun NameField(l: DevView) {
    var t by remember(l.id) { mutableStateOf(l.name) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("الاسم", color = TextDim, fontSize = 13.sp, modifier = Modifier.width(60.dp))
        BasicTextField(
            t, { t = it.take(40) }, singleLine = true, textStyle = TextStyle(color = TextMain, fontSize = 14.sp), cursorBrush = SolidColor(Accent),
            modifier = Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).background(Card).padding(6.dp),
        )
        if (t.trim() != l.name && t.isNotBlank()) SmallBtn("احفظ") { Hub.sendCfg(l.id, JSONObject().put("name", t.trim())) }
    }
}

@Composable
private fun Section(t: String) {
    Spacer(Modifier.height(6.dp))
    Text(t, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun SmallBtn(t: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.padding(end = 6.dp).height(32.dp)) { Text(t, fontSize = 12.sp) }
}

@Composable
private fun Toggle(t: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(34.dp)) {
        Switch(on, onChange, enabled = enabled, modifier = Modifier.padding(end = 6.dp))
        Text(t, color = if (enabled) TextMain else TextDim, fontSize = 13.sp)
    }
}

/** شريط قيمة: بيتحرك محليًا وبيبعت لما تفلته (مش مع كل حركة) */
@Composable
private fun SliderRow(t: String, value: Float, range: ClosedFloatingPointRange<Float>, label: (Float) -> String, steps: Int = 0, onDone: (Float) -> Unit) {
    var v by remember(t) { mutableStateOf(value) }
    var dragging by remember { mutableStateOf(false) }
    if (!dragging && v != value) v = value
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(t, color = TextDim, fontSize = 13.sp, modifier = Modifier.width(70.dp))
        Slider(
            value = v.coerceIn(range), onValueChange = { dragging = true; v = it }, valueRange = range, steps = steps.coerceAtLeast(0),
            onValueChangeFinished = { dragging = false; onDone(v) }, modifier = Modifier.weight(1f),
        )
        Text(label(v), color = TextMain, fontSize = 13.sp, modifier = Modifier.width(56.dp))
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun Chips(values: List<String>, cur: String, label: (String) -> String, enabled: Boolean = true, onPick: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        for (x in values) {
            FilterChip(
                selected = x == cur, onClick = { if (x != cur) onPick(x) }, enabled = enabled,
                label = { Text(label(x), fontSize = 12.sp) }, modifier = Modifier.padding(end = 4.dp),
            )
        }
    }
}

private fun awbText(m: String) = when (m) {
    "daylight" -> "شمس"; "cloudy" -> "غيم"; "indoor" -> "داخلي"; "fluorescent" -> "نيون"; else -> "تلقائي"
}

/** ديوبتر ← مسافة مفهومة */
private fun distText(d: Float): String = when {
    d < 0.05f -> "بعيد"
    else -> { val m = 1f / d; if (m >= 1f) String.format(java.util.Locale.US, "%.1f م", m) else "${(m * 100).toInt()} سم" }
}

/** المعاينة المكبّرة: بتاخذ مكان الشبكة كلها، والتحكم جنبها. شبه مباشر (كل 150ms) بس لهالجهاز */
@Composable
fun BigView(l: DevView, now: Long) {
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { Hub.setBig(null) }) { Text("رجوع لكل الأجهزة") }
                Spacer(Modifier.width(12.dp))
                Text(l.name, color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                val age = if (l.frame != null) now - l.frameAt else -1
                Text(
                    when { !l.connected -> "مقطوع"; l.recording -> "بيسجّل — المعاينة أبطأ شوي عشان ما تأثر عالتسجيل"; else -> "شبه مباشر" },
                    color = if (l.recording) Red else TextDim, fontSize = 13.sp,
                )
                if (age > 3000) { Spacer(Modifier.width(8.dp)); Text("الصورة متأخرة ${age / 1000} ث", color = Accent, fontSize = 13.sp) }
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
                val f = l.frame
                if (f == null) Text("عم نستنى الصورة…", color = TextDim, fontSize = 16.sp) else PreviewImage(l, f)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.width(380.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
            Text("اكبس على الصورة لتضبط الفوكس على هالنقطة.", color = TextDim, fontSize = 13.sp)
            Controls(l, always = true)
        }
    }
}
