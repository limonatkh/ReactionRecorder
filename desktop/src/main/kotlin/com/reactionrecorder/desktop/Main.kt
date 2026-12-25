package com.reactionrecorder.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage

internal val Bg = Color(0xFF14161B)
internal val Panel = Color(0xFF1E2128)
internal val Card = Color(0xFF252932)
internal val TextMain = Color(0xFFEDEFF3)
internal val TextDim = Color(0xFF9AA1AE)
internal val Green = Color(0xFF3DDC84)
internal val Red = Color(0xFFFF5252)
internal val Gray = Color(0xFF7A808C)
internal val Accent = Color(0xFFFFC83D)

fun main() {
    Hub.start()
    try { LocalMics.refresh() } catch (t: Throwable) { Hub.log("mics: ${t.message}") }
    application {
        Window(
            onCloseRequest = { Studio.export.value?.ex?.cancel(); Studio.editor.value?.close(); Hub.stop(); exitApplication() },
            title = "ReactionRecorder — غرفة التحكم",
            state = rememberWindowState(width = 1280.dp, height = 820.dp),
            // علامات وقت التسجيل من الكيبورد: F1 = ⭐ لحظة حلوة، F2 = ✖ بدها قص
            onPreviewKeyEvent = { e ->
                if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && Hub.activeSession != null) when (e.key) {
                    androidx.compose.ui.input.key.Key.F1 -> { Hub.mark("star"); true }
                    androidx.compose.ui.input.key.Key.F2 -> { Hub.mark("x"); true }
                    else -> false
                } else if (Studio.open.value != null) Studio.onKey(e) else false
            },
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel)) {
                    App()
                }
            }
        }
    }
}

/** نسخة ثابتة من حالة جهاز للرسم (الواجهة ما بتقرأ كائنات المدير مباشرة) */
data class DevView(
    val id: String, val name: String, val role: String, val connected: Boolean, val recording: Boolean,
    val battery: Int, val freeMb: Long, val quality: Int, val rttMs: Long, val frame: ImageBitmap?, val frameAt: Long,
    val level: Int, val transfer: String, val transferPct: Int,
    val cfgs: org.json.JSONObject?, val caps: org.json.JSONObject?, val muted: Boolean,
    val screenOn: Boolean? = null,
    val ver: Int = 0, val takeSid: String = "", val takePct: Int = -1, val takeMsg: String = "",
    val fpsOut: Double = -1.0, val fpsWant: Int = 30,
)

data class MicView(val key: String, val id: String, val name: String, val on: Boolean, val cam: String, val level: Int, val error: String, val rec: Boolean)

/** حالة ملفات جهاز بآخر جلسة */
data class GotView(val id: String, val name: String, val pc: Boolean, val started: Boolean, val uploaded: Boolean, val connected: Boolean)

data class HubView(
    val running: Boolean, val error: String, val pin: String, val port: Int, val ivMs: Int,
    val ips: List<SatNet.LocalIp>, val qrText: String, val devices: List<DevView>, val now: Long,
    val session: String?, val elapsedMs: Long, val paused: Boolean, val mics: List<MicView>,
    val lastSession: String?, val got: List<GotView>, val bigId: String?,
    val alerts: List<Alert>, val marks: Int, val isCheck: Boolean,
    val plan: People.Plan = People.Plan(emptyList(), emptyList()),
)

fun hubView(): HubView {
    val ips = SatNet.localIps()
    val devs = Hub.links.values.map {
        DevView(it.id, it.name, it.role, it.connected, it.recording, it.battery, it.freeMb, it.quality, it.rttMs, it.frame, it.frameAt, it.level, it.transfer, it.transferPct, it.cfgs, it.caps, it.muted, it.screenOn, it.ver, it.takeSid, it.takePct, it.takeMsg, it.fpsOut, it.fpsWant)
    }.sortedWith(compareBy<DevView>({ !it.connected }, { it.name }))
    val mics = LocalMics.mics.values.map { MicView(it.key, it.id, it.name, it.on, it.cam, it.level, it.error, it.rec != null) }.sortedBy { it.key }
    val last = if (Hub.activeSession == null) Hub.lastSession else null
    val got = last?.let { SessionStore.load(it) }?.devices?.values?.map {
        GotView(it.id, it.name, it.id.startsWith("pc-"), it.started, it.uploaded, Hub.links[it.id]?.connected == true)
    } ?: emptyList()
    return HubView(
        Hub.running, Hub.lastError, Hub.pin, Hub.port, Hub.previewIvMs, ips, Hub.qrText(), devs,
        System.currentTimeMillis() / 1000 * 1000, Hub.activeSession, Hub.elapsedMs() / 1000 * 1000, Hub.isPaused(), mics, last, got, Hub.bigId,
        Alerts.compute(), Hub.marks, (Hub.activeSession ?: last)?.startsWith("c") == true, People.current(),
    )
}

@Composable
fun App() {
    // كل نص ثانية بناخذ نسخة جديدة من حالة المدير؛ Compose بيعيد الرسم لما النسخة تتغيّر
    var view by remember { mutableStateOf(hubView()) }
    LaunchedEffect(Unit) {
        while (true) {
            // مستوى المايكات بدّه تحديث أسرع شوي
            delay(250)
            view = withContext(Dispatchers.IO) { hubView() }
        }
    }
    val sid = Studio.open.value
    if (sid != null) EditorScreen(sid) else MainScreen(view)
}

/** الشاشة كلها من نسخة حالة وحدة (بترسم كمان بالاختبارات) */
@Composable
internal fun MainScreen(v: HubView) {
    Row(Modifier.fillMaxSize().background(Bg)) {
        // لوحة الربط بتنخبى عشان المعاينات تاخذ مساحة؛ إذا ولا جهاز موصول بتبين دايمًا
        if (UiPrefs.pair.value || v.devices.none { it.connected }) PairPanel(v)
        DeviceGrid(v, Modifier.weight(1f))
    }
}

@Composable
private fun PairPanel(v: HubView) {
    val qrText = v.qrText
    val qr = remember(qrText) { qrImage(qrText, 520) }
    Column(
        Modifier.width(330.dp).fillMaxHeight().background(Panel).verticalScroll(rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("غرفة التحكم", color = TextMain, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        if (v.running) {
            Text("الكمبيوتر هو المدير — شغّال", color = Green, fontSize = 14.sp)
        } else {
            Text(v.error.ifBlank { "مش شغّال" }, color = Red, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(18.dp))
        Text("اربط جوال", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Box(Modifier.size(260.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(10.dp)) {
            Image(qr, contentDescription = "باركود الربط", modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(14.dp))
        Text("الرمز", color = TextDim, fontSize = 14.sp)
        Text(v.pin, color = Accent, fontSize = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = 8.sp)
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { Hub.newPin() }) { Text("رمز جديد") }
        Text(
            "الجوالات الموصولة هلأ بتضل موصولة. الجديدة بدها الرمز الجديد.",
            color = TextDim, fontSize = 12.sp, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "على الجوال: افتح التطبيق ← انضمام لتسجيل ← امسح الباركود. لازم الجوال والكمبيوتر على نفس الشبكة (نفس الواي فاي، أو الجوال موصول على هوتسبوت الكمبيوتر).",
            color = TextMain, fontSize = 14.sp, textAlign = TextAlign.Center, lineHeight = 20.sp,
        )
        Spacer(Modifier.height(14.dp))
        Text("عنوان الكمبيوتر", color = TextDim, fontSize = 13.sp)
        val ips = v.ips
        if (ips.isEmpty()) Text("ما في شبكة! وصّل الكمبيوتر على الواي فاي", color = Red, fontSize = 14.sp, textAlign = TextAlign.Center)
        for (ip in ips.take(5)) {
            Text(
                "${ip.ip}:${v.port}" + when {
                    ip.virtual -> "  (افتراضي)"
                    ip.label == "هوتسبوت الكمبيوتر" -> "  (هوتسبوت)"
                    else -> ""
                },
                color = if (ip.virtual) TextDim else TextMain, fontSize = 15.sp,
            )
        }
        Spacer(Modifier.height(20.dp))
        Text("صورة المعاينة كل", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in 2..5) {
                val on = v.ivMs == s * 1000
                if (on) Button(onClick = {}, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("$s ث") }
                else OutlinedButton(onClick = { Hub.setPreviewInterval(s * 1000) }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("$s ث") }
            }
        }
        Text("مش بث مباشر — صورة صغيرة بس، عشان ما تتأثر جودة التسجيل.", color = TextDim, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun DeviceGrid(v: HubView, modifier: Modifier) {
    val all = v.devices
    val on = all.count { it.connected }
    val cams = all.count { it.connected && it.role == "both" }
    val pcMics = v.mics.count { it.on }
    val mics = on + pcMics // كل جهاز موصول فيه مايك + مايكات الكمبيوتر المفتوحة
    Column(modifier.fillMaxHeight().padding(horizontal = 16.dp, vertical = 12.dp)) {
        SessionBar(v)
        if (v.alerts.isNotEmpty()) { Spacer(Modifier.height(8.dp)); AlertsBar(v.alerts) }
        Spacer(Modifier.height(8.dp))
        // تبويب واحد بالمرة، وكل واحد بياخذ كل المساحة اللي تحت
        val tab = UiPrefs.tab.value
        val warn = v.plan.warnings.size
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tab("الأجهزة ($on)", tab == "dev") { UiPrefs.tab.value = "dev" }
            Tab("الأشخاص" + if (warn > 0) " ⚠ $warn" else "", tab == "ppl", warn > 0) { UiPrefs.tab.value = "ppl" }
            Tab("مايكات الكمبيوتر ($pcMics)", tab == "mic") { UiPrefs.tab.value = "mic" }
            Tab("كل الجلسات", tab == "ses") { UiPrefs.tab.value = "ses" }
            Spacer(Modifier.weight(1f))
            Text("كمرات: $cams   مايكات: $mics", color = TextDim, fontSize = 13.sp)
            if (on > 0) TextButton(onClick = { UiPrefs.showPair(!UiPrefs.pair.value) }) { Text(if (UiPrefs.pair.value) "خبّي الباركود" else "اربط جوال", fontSize = 13.sp) }
        }
        if (on > 10) {
            Text(
                "في ${on} أجهزة موصولة. هوتسبوت الجوال بيتحمّل حوالي 10 بس — استعمل راوتر لو صار في تقطيع.",
                color = Accent, fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        val big = v.bigId?.let { id -> all.firstOrNull { it.id == id } }
        if (tab == "ses") {
            SessionsPanel(v.devices)
        } else if (tab == "ppl") {
            PeoplePanel(v.plan, v)
        } else if (tab == "mic") {
            MicsPanel(v)
        } else if (big != null) {
            // المكبّر بياخذ مكان الشبكة كلها (مش مربع فوق مربع)
            BigView(big, v.now)
        } else if (all.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("لسا ما في ولا جهاز. امسح الباركود من الجوال.", color = TextDim, fontSize = 18.sp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(280.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(all, key = { it.id }) { DeviceCard(it, v.now, v.ivMs) }
            }
        }
    }
}

@Composable
private fun Tab(text: String, on: Boolean, warn: Boolean = false, click: () -> Unit) {
    TextButton(
        onClick = click, shape = RoundedCornerShape(8.dp), modifier = Modifier.padding(end = 4.dp).height(36.dp), contentPadding = PaddingValues(horizontal = 12.dp),
        colors = ButtonDefaults.textButtonColors(containerColor = if (on) Card else Color.Transparent, contentColor = if (warn) Accent else if (on) TextMain else TextDim),
    ) { Text(text, fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal) }
}

@Composable
private fun DeviceCard(l: DevView, now: Long, ivMs: Int) {

    Column(Modifier.clip(RoundedCornerShape(12.dp)).background(Card).padding(10.dp)) {
        // المعاينة: بتملى الخانة كاملة (بدون أي مربع جوا مربع)
        Box(
            Modifier.fillMaxWidth().height(if (l.role == "both") 200.dp else 56.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            val f = l.frame
            when {
                !l.connected -> Text("مقطوع", color = Gray, fontSize = 16.sp)
                l.role != "both" -> Text("مايك بس — ما في صورة", color = TextDim, fontSize = 15.sp)
                f == null -> Text("عم نستنى أول صورة…", color = TextDim, fontSize = 15.sp)
                else -> PreviewImage(l, f)
            }
        }
        if (l.connected && l.role == "both") {
            TextButton(onClick = { Hub.setBig(l.id) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("⛶ كبّر المعاينة (شبه مباشر)", fontSize = 13.sp) }
        }
        if (l.connected && l.role == "both" && l.frame != null) {
            val age = (now - l.frameAt) / 1000
            val late = now - l.frameAt > ivMs * 3
            Text(
                if (age <= 0) "آخر صورة: هلأ" else "آخر صورة: قبل $age ث",
                color = if (late) Accent else TextDim, fontSize = 12.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (c, t) = when {
                !l.connected -> Gray to "مقطوع"
                l.recording -> Red to "بيسجّل"
                else -> Green to "جاهز"
            }
            Box(Modifier.size(12.dp).clip(CircleShape).background(c))
            Spacer(Modifier.width(6.dp))
            Text(t, color = c, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            Text(l.name, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("الدور: " + roleText(l.role), color = TextMain, fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (l.connected && !l.recording) {
                val target = if (l.role == "both") "mic" else "both"
                TextButton(onClick = { Hub.setRole(l.id, target) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(if (target == "both") "خليه كمرة ومايك" else "خليه مايك بس", fontSize = 13.sp)
                }
            }
        }
        if (l.transfer.isNotEmpty()) {
            Text("عم يبعت ${fileLabel(l.transfer)}: ${l.transferPct}%", color = Accent, fontSize = 13.sp)
            LinearProgressIndicator(progress = { (l.transferPct.coerceIn(0, 100)) / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp))
        }
        if (l.recording) LevelBar(l.level)
        Info("البطارية", if (l.battery >= 0) "${l.battery}%" else "—", if (l.battery in 0..15) Red else TextMain)
        Info("المساحة", storageText(l), if (l.freeMb in 0..2000) Accent else TextMain)
        if (l.connected) Info("الشبكة", netText(l.rttMs), TextMain)
        // وقت التسجيل: كم صورة بالثانية عم تنكتب فعلًا (أقل من المطلوب = عم يضيّع)
        if (l.recording && l.fpsOut >= 0) Info("الصور", "${l.fpsOut.toInt()} من ${l.fpsWant} بالثانية", if (l.fpsOut < l.fpsWant * 0.75) Accent else TextMain)
        if (!l.connected) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { Hub.forget(l.id) }) { Text("شيله من القائمة", fontSize = 13.sp) }
            }
        }
        if (l.connected) Controls(l)
    }
}

@Composable
internal fun Info(k: String, v: String, c: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(k, color = TextDim, fontSize = 13.sp, modifier = Modifier.width(80.dp))
        Text(v, color = c, fontSize = 14.sp)
    }
}

private fun roleText(r: String) = if (r == "both") "كمرة ومايك" else "مايك لاسلكي"

/** المساحة بالجيجا وكم ساعة تسجيل بتكفي (حسب جودة الجوال: نفس أرقام تطبيق الجوال) */
fun storageText(l: DevView): String {
    if (l.freeMb < 0) return "—"
    val audioMbH = 44100.0 * 2 * 3600 / 1_048_576 // WAV مونو 16 بت
    val videoBr = when (l.quality) { 480 -> 2_500_000; 1080 -> 12_000_000; else -> 5_000_000 }
    val mbH = audioMbH + if (l.role == "both") videoBr / 8.0 * 3600 / 1_048_576 else 0.0
    val hours = l.freeMb / mbH
    val gb = l.freeMb / 1024.0
    val h = when {
        hours >= 10 -> "${hours.toInt()} ساعة"
        hours >= 1 -> String.format(java.util.Locale.US, "%.1f ساعة", hours)
        else -> "${(hours * 60).toInt()} دقيقة"
    }
    return String.format(java.util.Locale.US, "%.1f جيجا (بتكفي ≈ %s)", gb, h)
}

private fun netText(rtt: Long) = when {
    rtt < 0 -> "عم نقيس…"
    rtt < 60 -> "ممتازة"
    rtt < 200 -> "منيحة"
    else -> "ضعيفة ($rtt ms)"
}

fun qrImage(text: String, size: Int): ImageBitmap {
    val hints = mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 1, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val img = BufferedImage(m.width, m.height, BufferedImage.TYPE_INT_RGB)
    for (y in 0 until m.height) for (x in 0 until m.width) img.setRGB(x, y, if (m.get(x, y)) 0x000000 else 0xFFFFFF)
    return img.toComposeImageBitmap()
}
