package com.reactionrecorder.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** شريط الجلسة: ابدأ للكل / إيقاف مؤقت / إيقاف (ضغطة مطوّلة ثانية) / تقدّم جمع الملفات */
@Composable
fun SessionBar(v: HubView) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).padding(14.dp)) {
        if (v.session == null) {
            val on = v.devices.count { it.connected }
            val pcMics = v.mics.count { it.on }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { Thread { Hub.startSession() }.start() },
                    enabled = on + pcMics > 0,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.Black),
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                ) { Text("ابدأ التسجيل للكل", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(10.dp))
                OutlinedButton(onClick = { Thread { Hub.quickCheck() }.start() }, enabled = on + pcMics > 0) { Text("فحص سريع (5 ثواني)") }
                Spacer(Modifier.width(16.dp))
                Text(
                    if (on + pcMics == 0) "وصّل جوال أو افتح مايك من مايكات الكمبيوتر"
                    else "رح يسجّل: $on جهاز" + if (pcMics > 0) " + $pcMics مايك كمبيوتر" else "",
                    color = TextDim, fontSize = 14.sp,
                )
            }
            // قبل ما تبلّش: مين ناقصه إشي (بتقدر تسجّل عادي)
            for (t in v.plan.warnings.take(3)) Text("⚠ $t", color = Accent, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp).clickable { UiPrefs.tab.value = "ppl" })
            if (v.lastSession != null && v.got.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Collected(v)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(14.dp).clip(CircleShape).background(if (v.paused) Accent else Red))
                Spacer(Modifier.width(8.dp))
                Text(if (v.paused) "موقّف مؤقتًا" else "بيسجّل", color = if (v.paused) Accent else Red, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(14.dp))
                Text(clock(v.elapsedMs), color = TextMain, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                if (v.isCheck) { Spacer(Modifier.width(12.dp)); Text("فحص سريع — بيوقف لحاله بعد 5 ثواني", color = Accent, fontSize = 14.sp) }
                Spacer(Modifier.weight(1f))
                if (!v.isCheck) {
                    OutlinedButton(onClick = { Hub.mark("star") }) { Text("⭐ لحظة حلوة (F1)") }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(onClick = { Hub.mark("x") }) { Text("✖ بدها قص (F2)") }
                    if (v.marks > 0) { Spacer(Modifier.width(6.dp)); Text("${v.marks} علامة", color = TextDim, fontSize = 13.sp) }
                    Spacer(Modifier.width(10.dp))
                }
                if (v.paused) Button(onClick = { Hub.resume() }) { Text("كمّل التسجيل") }
                else OutlinedButton(onClick = { Hub.pause() }) { Text("إيقاف مؤقت") }
                Spacer(Modifier.width(10.dp))
                HoldButton("إيقاف (اضغط مطوّل ثانية)") { Thread { Hub.stopSession() }.start() }
            }
            if (v.paused) Text("الأجهزة بتضل تسجّل، والفترة الموقّفة بتنقص لحالها بالمونتاج (وبتقدر ترجّعها).", color = TextDim, fontSize = 12.sp)
            val off = v.devices.filter { !it.connected }
            if (off.isNotEmpty()) Text("انقطع: ${off.joinToString("، ") { it.name }} — بيضل يسجّل عنده وبيبعت الملفات لما يرجع.", color = Accent, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Collected(v: HubView) {
    val need = v.got.filter { it.started }
    val done = need.count { it.uploaded }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (done == need.size) "✓ وصلت كل ملفات آخر جلسة ($done من ${need.size})" else "جمع ملفات آخر جلسة: وصل $done من ${need.size}",
            color = if (done == need.size) Green else Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.width(12.dp))
        TextButton(onClick = { openFolder(v.lastSession!!) }) { Text("افتح المجلد") }
    }
    // المزامنة: كله مؤكد = سطر واحد؛ وإلا بس اللي بدّه انتباه
    SoundAlign.notes[v.lastSession]?.let { l ->
        if (l.all { it.ok }) Text(if (l.size == 1) l[0].text else "✓ المزامنة مؤكدة بالصوت لكل الأجهزة", color = Green, fontSize = 13.sp)
        else for (n in l.filter { !it.ok }.take(3)) Text(n.text, color = Accent, fontSize = 13.sp)
    }
    // المونتاج: على اللابتوب مباشرة، أو على جوال
    if (!v.isCheck && need.isNotEmpty() && done == need.size) EditHere(v.lastSession!!)
    // المرحلة 5: ابعت الجلسة لجوال يعمل المونتاج (بعد ما توصل كل الملفات، ومش للفحص السريع)
    if (!v.isCheck && need.isNotEmpty() && done == need.size) HandOff(v.lastSession!!, v.devices)
    // كله وصل ومش فحص: السطر الأول بيكفي
    if (v.isCheck || done < need.size) for (g in need) {
        val t = when {
            g.uploaded -> "✓ وصل"
            g.pc -> "…"
            g.connected -> "عم يبعت…"
            else -> "مقطوع — بيبعت لما يرجع"
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${g.name}: $t", color = if (g.uploaded) TextDim else TextMain, fontSize = 13.sp)
            // الفحص السريع: اسمع صوت كل مايك
            if (v.isCheck && g.uploaded) TextButton(onClick = { listen(v.lastSession!!, g.id) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("▶ اسمع", fontSize = 13.sp) }
        }
    }
}

/** المونتاج على اللابتوب (وقت التسجيل مقفول: اللابتوب مشغول باستقبال الأجهزة) */
@Composable
private fun EditHere(sid: String) {
    Button(onClick = { Studio.open(sid) }, enabled = Hub.activeSession == null, modifier = Modifier.padding(vertical = 4.dp)) { Text("مونتاج هون على اللابتوب", fontWeight = FontWeight.Bold) }
}

@Composable
private fun HandOff(sid: String, devices: List<DevView>) {
    val phones = devices.filter { it.connected }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("📲 ابعت للجوال للمونتاج:", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        if (phones.isEmpty()) Text("ما في جوال موصول", color = TextDim, fontSize = 13.sp)
        for (d in phones) {
            val mine = d.takeSid == sid
            when {
                d.ver < 3 -> Text("${d.name} (بده تحديث التطبيق)", color = TextDim, fontSize = 13.sp)
                mine && d.takePct in 0..99 -> Text("${d.name}: عم يستلم ${d.takePct}%", color = Accent, fontSize = 13.sp)
                mine && d.takePct == 100 -> Text("✓ ${d.name}: وصلت — افتحها من «مشاريعي» على الجوال", color = Green, fontSize = 13.sp)
                else -> OutlinedButton(onClick = { Hub.log("send pressed: ${d.name} $sid"); Thread { try { Hub.offerTo(d.id, sid) } catch (t: Throwable) { Hub.log("offer crashed: $t") } }.start() }, enabled = !d.recording) { Text(d.name) }
            }
            if (mine && d.takeMsg.isNotEmpty()) Text("(${d.takeMsg})", color = Red, fontSize = 12.sp)
        }
    }
}

private fun listen(sid: String, dev: String) {
    val f = java.io.File(SessionStore.devDir(sid, dev), "audio.wav")
    try { java.awt.Desktop.getDesktop().open(f) } catch (_: Throwable) {}
}

private fun openFolder(sid: String) {
    try { java.awt.Desktop.getDesktop().open(SessionStore.dir(sid)) } catch (_: Throwable) {
        try { Runtime.getRuntime().exec(arrayOf("explorer.exe", SessionStore.dir(sid).absolutePath)) } catch (_: Throwable) {}
    }
}

/** مايكات الكمبيوتر: تشغيل، اسم، مستوى حي، وربط بكمرة */
@Composable
fun MicsPanel(v: HubView) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("مايكات الكمبيوتر", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            Text("${v.mics.count { it.on }} شغّال من ${v.mics.size}", color = TextDim, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { Thread { LocalMics.refresh() }.start() }) { Text("حدّث القائمة", fontSize = 13.sp) }
        }
        if (v.mics.isEmpty()) Text("ما لقيت ولا مايك موصول بالكمبيوتر.", color = TextDim, fontSize = 13.sp)
        for (m in v.mics) MicRow(m, v.plan.slots.firstOrNull { it.useMic == m.id && it.useCam.isNotEmpty() }?.name, v.session != null)
    }
}

@Composable
private fun MicRow(m: MicView, who: String?, recording: Boolean) {
    val mic = LocalMics.mics[m.key] ?: return
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = m.on, onCheckedChange = { c -> Thread { LocalMics.setOn(mic, c) }.start() }, enabled = !recording)
        Spacer(Modifier.width(10.dp))
        var text by remember(m.key) { mutableStateOf(m.name) }
        BasicTextField(
            value = text, onValueChange = { text = it; LocalMics.rename(mic, it) }, singleLine = true,
            textStyle = TextStyle(color = TextMain, fontSize = 14.sp), cursorBrush = SolidColor(Accent),
            modifier = Modifier.width(220.dp).clip(RoundedCornerShape(6.dp)).background(Panel).padding(8.dp),
        )
        Spacer(Modifier.width(10.dp))
        Box(Modifier.width(140.dp)) { if (m.on) LevelBar(m.level) else Text(m.error.ifBlank { "مطفي" }, color = if (m.error.isNotBlank()) Red else TextDim, fontSize = 12.sp) }
        Spacer(Modifier.width(10.dp))
        if (m.on) Text(who?.let { "مايك $it" } ?: "مش مربوط بحدا", color = if (who != null) TextDim else Accent, fontSize = 13.sp)
        if (m.rec) { Spacer(Modifier.width(8.dp)); Text("● بيسجّل", color = Red, fontSize = 12.sp) }
    }
}

/** شريط مستوى الصوت: أخضر، أصفر لما يعلى، أحمر لما يقرب من التشويش */
@Composable
fun LevelBar(level: Int) {
    val f = (level / 32767f).coerceIn(0f, 1f)
    val c = when { f > 0.9f -> Red; f > 0.6f -> Accent; else -> Green }
    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Panel)) {
        Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(c))
    }
}

/** زر لازم ينضغط ثانية كاملة (زي الإيقاف النهائي بالجوال) */
@Composable
fun HoldButton(label: String, holdMs: Long = 1000, onDone: () -> Unit) {
    var p by remember { mutableStateOf(0f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier.clip(RoundedCornerShape(20.dp)).background(Red.copy(alpha = 0.25f))
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    val job = scope.launch {
                        val t0 = System.currentTimeMillis()
                        while (true) {
                            p = ((System.currentTimeMillis() - t0).toFloat() / holdMs).coerceAtMost(1f)
                            if (p >= 1f) { onDone(); break }
                            delay(16)
                        }
                    }
                    waitForUpOrCancellation()
                    job.cancel(); p = 0f
                }
            },
    ) {
        Box(Modifier.matchParentSize()) { Box(Modifier.fillMaxHeight().fillMaxWidth(p).background(Red)) }
        Text(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
    }
}

fun clock(ms: Long): String {
    val s = ms / 1000
    return String.format(java.util.Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
}

fun fileLabel(f: String) = when (f) {
    "video.mp4" -> "الفيديو"
    "audio.wav" -> "الصوت"
    "meta.json" -> "معلومات التسجيل"
    else -> f
}

// ───────── كل الجلسات: تصفّح الجلسات القديمة وابعث أي وحدة للجوال للمونتاج ─────────

private data class SessRow(
    val id: String, val wall: Long, val check: Boolean, val durMs: Long, val ended: Boolean,
    val people: Int, val devs: Int, val inCount: Int, val sizeMb: Long,
)

private fun loadRows(): List<SessRow> = SessionStore.list().map { s ->
    val need = s.devices.values.filter { it.started }
    val paused = s.pauses.sumOf { (it[1] - it[0]).coerceAtLeast(0L) }
    val dur = if (s.endElapsedNs > s.startElapsedNs) (s.endElapsedNs - s.startElapsedNs - paused) / 1_000_000 else 0L
    val people = try { org.json.JSONObject(s.extra).optJSONArray("people")?.length() ?: 0 } catch (_: Throwable) { 0 }
    val size = try { SessionStore.dir(s.id).walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1048576 } catch (_: Throwable) { 0L }
    SessRow(s.id, s.wallMs, s.id.startsWith("c"), dur, s.ended, people, need.size, need.count { it.uploaded }, size)
}

@Composable
fun SessionsPanel(devices: List<DevView>) {
    var rows by remember { mutableStateOf<List<SessRow>?>(null) }
    var showChecks by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            rows = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { try { loadRows() } catch (_: Throwable) { emptyList() } }
            delay(3000)
        }
    }
    val list = rows
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("كل الجلسات", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            if (list != null) Text("${list.count { !it.check }} جلسة", color = TextDim, fontSize = 14.sp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { showChecks = !showChecks }) { Text(if (showChecks) "خبّي الفحوصات السريعة" else "ورجيني الفحوصات السريعة", fontSize = 13.sp) }
        }
        Spacer(Modifier.height(8.dp))
        Studio.export.value?.let { x -> if (!x.done.value) { ExportProgress(x); Spacer(Modifier.height(8.dp)) } }
        when {
            list == null -> Text("عم نقرأ الجلسات…", color = TextDim)
            list.none { showChecks || !it.check } -> Text("لسا ما في جلسات. ابدأ تسجيل من فوق.", color = TextDim, fontSize = 15.sp)
            else -> androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(list.filter { showChecks || !it.check }.size) { i ->
                    val r = list.filter { showChecks || !it.check }[i]
                    SessionRowCard(r, devices)
                }
            }
        }
    }
}

@Composable
private fun SessionRowCard(r: SessRow, devices: List<DevView>) {
    val fmt = remember { java.text.SimpleDateFormat("dd-MM  HH:mm", java.util.Locale.US) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((if (r.check) "فحص سريع · " else "بودكاست · ") + fmt.format(java.util.Date(r.wall)), color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            Text(clock(r.durMs) + "  ·  " + (if (r.people > 0) count(r.people, "شخص واحد", "شخصين", "أشخاص") + "  ·  " else "") + count(r.devs, "جهاز واحد", "جهازين", "أجهزة") + "  ·  ${r.sizeMb} ميغا", color = TextDim, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { openFolder(r.id) }) { Text("افتح المجلد", fontSize = 13.sp) }
        }
        when {
            !r.ended -> Text("الجلسة ما انقفلت صح (يمكن البرنامج تسكّر وقت التسجيل)", color = Accent, fontSize = 13.sp)
            r.inCount < r.devs -> Text("وصل ${r.inCount} من ${r.devs} — الباقي بيبعتوا لما يرجعوا يتصلوا", color = Accent, fontSize = 13.sp)
            !r.check -> { EditHere(r.id); HandOff(r.id, devices) }
        }
    }
}

/** العدد بالعربي: 1 = «جهاز واحد»، 2 = «جهازين»، 3–10 = «3 أجهزة»، أكثر = «11 جهاز» */
fun count(n: Int, one: String, two: String, many: String): String = when (n) {
    1 -> one
    2 -> two
    in 3..10 -> "$n $many"
    else -> "$n " + one.substringBefore(' ')
}
