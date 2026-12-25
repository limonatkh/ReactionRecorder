package com.reactionrecorder.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reactionrecorder.PCut
import com.reactionrecorder.PodReview
import com.reactionrecorder.PodShot
import com.reactionrecorder.PodStudio
import com.reactionrecorder.studio.Editor
import com.reactionrecorder.studio.Exporter
import com.reactionrecorder.studio.FPS
import com.reactionrecorder.studio.Frame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** المونتاج على اللابتوب: أي جلسة مفتوحة، والتصدير الشغّال (بيكمّل حتى لو طلعت من الشاشة) */
object Studio {
    val ctx by lazy { android.content.Context(SessionStore.root, File(Settings.dir, "studio")) }
    val open = mutableStateOf<String?>(null)
    val editor = mutableStateOf<Editor?>(null)
    val loading = mutableStateOf(0f)
    val error = mutableStateOf("")
    val export = mutableStateOf<Export?>(null)
    /** المدى المحدد من التسجيل (ثواني) */
    val sel = mutableStateOf<Pair<Double, Double>?>(null)
    /** التعديلات بالترتيب وبخيط لحالها: الواجهة ما بتستنى */
    private val bg = Executors.newSingleThreadExecutor { Thread(it, "studio").apply { isDaemon = true } }

    class Export(val ex: Exporter, val file: File, val t0: Long) { val done = mutableStateOf(false); val error = mutableStateOf("") }

    fun run(f: (Editor) -> Unit) { val e = editor.value ?: return; bg.execute { try { f(e) } catch (t: Throwable) { Hub.log("studio: $t") } } }

    fun open(sid: String) {
        if (open.value != null) return
        open.value = sid; error.value = ""; loading.value = 0f; sel.value = null
        bg.execute {
            try {
                // نفس تجهيز الإرسال للجوال: العلامات القديمة، ومايكات الكمبيوتر على وقت الجوالات
                Hub.oldMarks(sid); SoundAlign.alignSession(sid)
                val e = Editor(ctx, sid)
                val r = e.load({ loading.value = it }, { open.value != sid })
                if (open.value != sid) { e.close(); return@execute }
                if (r != null) { e.close(); error.value = r } else { editor.value = e; Exporter.encoder() }
            } catch (t: Throwable) { Hub.log("studio open $sid: $t"); error.value = "ما قدرت أفتح الجلسة" }
        }
    }

    fun close() { val e = editor.value; editor.value = null; open.value = null; if (e != null) bg.execute { e.close() } }

    fun export(e: Editor, h: Int, dir: File) {
        if (export.value?.let { !it.done.value } == true) return
        e.player.stop()
        val wall = SessionStore.load(e.sid)?.wallMs ?: 0L
        bg.execute {
            val f = Editor.exportFile(dir, e.sid, wall, e.p.st.orient == "v", h)
            val x = Export(e.exporter(h, f), f, System.currentTimeMillis()); export.value = x
            Thread({ val r = x.ex.run(); x.error.value = r ?: ""; if (r == "") export.value = null; x.done.value = true; Hub.log("export ${f.name}: ${r ?: "ok"} ${(System.currentTimeMillis() - x.t0) / 1000}s slow=${x.ex.slow}") }, "export").apply { isDaemon = true }.start()
        }
    }

    /** اختصارات الكيبورد بشاشة المونتاج */
    fun onKey(k: KeyEvent): Boolean {
        val e = editor.value ?: return false
        if (k.type != KeyEventType.KeyDown) return k.key == Key.Spacebar
        when {
            k.key == Key.Spacebar -> toggle(e)
            k.key == Key.DirectionRight -> step(e, if (k.isCtrlPressed) 1.0 / FPS else 2.0)
            k.key == Key.DirectionLeft -> step(e, if (k.isCtrlPressed) -1.0 / FPS else -2.0)
            k.key == Key.Delete -> sel.value?.let { (a, b) -> run { it.cut(a, b) } }
            k.key == Key.Escape -> sel.value = null
            k.isCtrlPressed && k.key == Key.Z -> run { it.undo() }
            k.isCtrlPressed && k.key == Key.Y -> run { it.redo() }
            else -> return false
        }
        return true
    }

    fun toggle(e: Editor) = run { if (e.player.playing) e.player.stop() else e.player.play() }
    fun step(e: Editor, d: Double) = run { e.player.seek(e.player.pos + d) }
}

private val people = listOf(Color(0xFF4C8DFF), Color(0xFFFF8A4C), Color(0xFF3DBE8B), Color(0xFFC77DFF), Color(0xFFE5C04B), Color(0xFFFF6F91), Color(0xFF4CC9F0), Color(0xFFA3B18A))
private fun colorOf(i: Int) = people[((i % people.size) + people.size) % people.size]
internal fun mmss(t: Double): String { val s = max(0.0, t).toLong(); return if (s >= 3600) String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60) }
private fun secs(d: Double) = max(1, Math.round(d).toInt()).let { count(it, "ثانية وحدة", "ثانيتين", "ثواني").let { s -> if (it > 10) "$it ثانية" else s } }

@Composable
fun EditorScreen(sid: String) {
    val e = Studio.editor.value
    Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 14.dp, vertical = 10.dp)) {
        if (e == null) {
            Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = { Studio.close() }) { Text("← رجوع") } }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (Studio.error.value.isNotEmpty()) Text(Studio.error.value, color = Red, fontSize = 18.sp)
                    else {
                        Text("عم نجهّز المونتاج: بنسمع التسجيل وبنقرر مين يظهر…", color = TextMain, fontSize = 18.sp)
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(progress = { Studio.loading.value.coerceIn(0f, 1f) }, modifier = Modifier.width(360.dp))
                    }
                }
            }
            return@Column
        }
        // الواجهة بتتحدّث مع كل إطار وقت التشغيل
        var frame by remember(e) { mutableStateOf<ImageBitmap?>(null) }
        var pos by remember(e) { mutableStateOf(0.0) }
        var playing by remember(e) { mutableStateOf(false) }
        var rev by remember(e) { mutableStateOf(-1) }
        LaunchedEffect(e) {
            var last: Frame? = null; var lastN = -1L
            while (true) {
                withFrameNanos { }
                val f = e.player.frame
                if (f != null && (f !== last || f.n != lastN)) { last = f; lastN = f.n; frame = bitmap(f) }
                pos = e.player.pos; playing = e.player.playing; rev = e.rev
                if (!playing) delay(40)
            }
        }
        EditorBody(e, frame, pos, playing, rev)
    }
}

private fun bitmap(f: Frame): ImageBitmap {
    val b = org.jetbrains.skia.Bitmap()
    b.allocPixels(org.jetbrains.skia.ImageInfo(f.w, f.h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE))
    b.installPixels(f.px); b.setImmutable()
    return b.asComposeImageBitmap()
}

@Composable
internal fun ColumnScope.EditorBody(e: Editor, frame: ImageBitmap?, pos: Double, playing: Boolean, rev: Int) {
    var exporting by remember { mutableStateOf(false) }
    val tl = remember(e, rev) { e.tl }
    val t = tl.map.toSession(min(pos, max(0.0, tl.dur - 1.0 / FPS)))
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { Studio.close() }) { Text("← رجوع", fontSize = 15.sp) }
        Text("مونتاج الحلقة", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(12.dp))
        Text("${mmss(tl.dur)} بعد القص · التسجيل ${mmss(e.d.duration)}", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        val undo = remember(rev) { e.canUndo }; val redo = remember(rev) { e.canRedo }
        OutlinedButton(onClick = { Studio.run { it.undo() } }, enabled = undo) { Text("تراجع") }
        Spacer(Modifier.width(6.dp))
        OutlinedButton(onClick = { Studio.run { it.redo() } }, enabled = redo) { Text("إعادة") }
        Spacer(Modifier.width(10.dp))
        Button(onClick = { exporting = !exporting }, colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.Black)) { Text(if (exporting) "رجوع للمونتاج" else "صدّر الفيديو", fontWeight = FontWeight.Bold) }
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.weight(1f).fillMaxWidth()) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.Black).clickable { Studio.toggle(e) }, contentAlignment = Alignment.Center) {
                if (frame == null) Text("عم نجيب الصورة…", color = TextDim)
                else Canvas(Modifier.fillMaxSize()) {
                    val k = min(size.width / frame.width, size.height / frame.height); val w = frame.width * k; val h = frame.height * k
                    drawImage(frame, dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()), dstSize = IntSize(w.toInt(), h.toInt()))
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { Studio.toggle(e) }, modifier = Modifier.width(110.dp)) { Text(if (playing) "وقّف" else "شغّل", fontWeight = FontWeight.Bold) }
                OutlinedButton(onClick = { Studio.step(e, -5.0) }) { Text("5 ثواني لورا", fontSize = 13.sp) }
                OutlinedButton(onClick = { Studio.step(e, 5.0) }) { Text("5 ثواني لقدام", fontSize = 13.sp) }
                Spacer(Modifier.width(8.dp))
                Text("${mmss(pos)} من ${mmss(tl.dur)}", color = TextMain, fontSize = 15.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.width(330.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (exporting) ExportPanel(e, rev) else { SelectPanel(e, rev, t); ReviewPanel(e, rev) }
        }
    }
    Spacer(Modifier.height(8.dp))
    TimelineView(e, rev, t)
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).padding(12.dp)) {
        Text(title, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp)); content()
    }
}

/** الجزء المحدد: مين يظهر فيه، وقصّه أو رجّعه */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectPanel(e: Editor, rev: Int, t: Double) {
    val s = Studio.sel.value
    if (s == null) {
        Section("عدّل لقطة") { Text("اكبس على لقطة بالخط اللي تحت، أو اسحب فوقه بالماوس لتحدد أي جزء.", color = TextDim, fontSize = 14.sp, lineHeight = 20.sp) }
        return
    }
    val (a, b) = s
    val shot = remember(rev, s) { e.shotAt((a + b) / 2) }
    val cutHere = remember(rev, s) { PodStudio.liveCuts(e.p).any { it.a < b - 0.05 && it.b > a + 0.05 } }
    val whole = remember(rev, s) { e.cutAt((a + b) / 2) != null && e.cutAt(a + 0.02) != null && e.cutAt(b - 0.02) != null }
    val locked = remember(rev, s) { e.p.shots.any { it.locked && it.end > a + 0.05 && it.start < b - 0.05 } }
    Section("من ${mmss(a)} لـ ${mmss(b)}  (${secs(b - a)})") {
        if (!whole) {
            Text("مين يظهر هون؟", color = TextDim, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val cams = e.cams
                for (i in cams) Pick(e.camName(i), shot?.type == PodShot.FULL && e.d.setup.people.getOrNull(shot.main)?.camDev == e.d.setup.people[i].camDev, colorOf(i)) { Studio.run { it.show(a, b, i) } }
                if (cams.size > 1) Pick("الكل مع بعض", shot?.type == PodShot.MULTI, Accent) { Studio.run { it.show(a, b, Editor.ALL) } }
                if (e.tl.cams.containsKey("w0")) Pick("الكمرة العامة", shot?.type == PodShot.WIDE, Gray) { Studio.run { it.show(a, b, Editor.WIDE) } }
            }
            Spacer(Modifier.height(4.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!whole) Button(onClick = { Studio.run { it.cut(a, b) } }, colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Color.White)) { Text("قصّ هالجزء") }
            if (cutHere) Button(onClick = { Studio.run { it.restore(a, b) } }) { Text("رجّع المقصوص") }
        }
        if (locked) TextButton(onClick = { Studio.run { it.auto(a, b) } }) { Text("خلّي البرنامج يقرر هون", fontSize = 13.sp) }
        Row {
            TextButton(onClick = { Studio.sel.value = min(t, b - 0.2) to b }, enabled = t < b - 0.2) { Text("ابدأ من الخط الأصفر", fontSize = 12.sp) }
            TextButton(onClick = { Studio.sel.value = a to max(t, a + 0.2) }, enabled = t > a + 0.2) { Text("وقّف عنده", fontSize = 12.sp) }
        }
        TextButton(onClick = { Studio.sel.value = null }) { Text("شيل التحديد", fontSize = 13.sp) }
    }
}

@Composable
private fun Pick(text: String, on: Boolean, c: Color, click: () -> Unit) {
    Row(
        Modifier.padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp)).background(if (on) c.copy(alpha = 0.28f) else Panel).border(1.dp, if (on) c else Color(0xFF3A3F4B), RoundedCornerShape(8.dp)).clickable(onClick = click).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { Text(text, color = TextMain, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal) }
}

/** المراجعة السريعة: السكتات مرة وحدة، وبعدها اللحظات وحدة وحدة */
@Composable
private fun ReviewPanel(e: Editor, rev: Int) {
    val gaps by produceState(emptyList<PCut>(), rev) { value = withContext(Dispatchers.Default) { e.gaps() } }
    val items by produceState<List<PodReview.Item>?>(null, rev) { value = withContext(Dispatchers.Default) { e.moments() } }
    var skip by remember(e) { mutableStateOf(0) }
    fun name(i: Int) = e.d.names.getOrNull(i) ?: "؟"
    Section("المراجعة السريعة") {
        val list = items
        if (list == null) return@Section
        if (gaps.isEmpty() && list.isEmpty()) { Text("✓ ما في إشي بدّه رأيك.", color = Green, fontSize = 14.sp); return@Section }
        if (gaps.isNotEmpty()) {
            val sum = gaps.sumOf { it.b - it.a }
            Text(count(gaps.size, "سكتة طويلة وحدة", "سكتتين طوال", "سكتات طويلة").let { if (gaps.size > 10) "${gaps.size} سكتة طويلة" else it } + "، المجموع ${secs(sum)}.", color = TextMain, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { val g = gaps; Studio.run { it.gapsDone(g, true) } }) { Text(if (gaps.size == 1) "قصّها" else "قصّهم كلهم") }
                OutlinedButton(onClick = { val g = gaps; Studio.run { it.gapsDone(g, false) } }) { Text(if (gaps.size == 1) "خلّيها" else "خلّيهم") }
            }
            if (list.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color(0xFF3A3F4B))
        }
        if (list.isNotEmpty()) {
            val i = skip.coerceIn(0, list.size - 1); val x = list[i]; val o = x.who.firstOrNull() ?: x.shown
            fun done(f: ((com.reactionrecorder.PodProject) -> Unit)?) = Studio.run { it.decide(x.key, f) }
            Text("${i + 1} من ${list.size} · عند ${mmss(x.t)}", color = TextDim, fontSize = 13.sp)
            Text(
                when (x.kind) {
                    PodReview.OOPS -> "✖ حطيت علامة غلطة. نقص ${secs(x.b - x.a)}؟"
                    PodReview.WRONG -> "${name(o)} بيحكي لحاله ${secs(x.b - x.a)}، بس الظاهر ${name(x.shown)}."
                    else -> "${name(x.shown)} و${name(o)} بيحكوا مع بعض ${secs(x.b - x.a)}. مين يظهر؟"
                }, color = TextMain, fontSize = 15.sp, lineHeight = 21.sp,
            )
            TextButton(onClick = { Studio.sel.value = x.a to x.b; Studio.run { it.player.stop(); it.go(max(0.0, x.a - 2)); it.player.play() } }) { Text("شوفها", fontSize = 14.sp) }
            when (x.kind) {
                PodReview.OOPS -> { Big("قصّها") { done { p -> PodReview.cut(p, x) } }; Small("خلّيها") { done(null) } }
                PodReview.WRONG -> { Big("اعرض ${name(o)}") { done { p -> PodReview.show(p, x, listOf(o)) } }; Small("الاثنين مع بعض") { done { p -> PodReview.show(p, x, listOf(x.shown, o)) } }; Small("خلّي ${name(x.shown)}") { done(null) } }
                else -> { Big("الاثنين مع بعض") { done { p -> PodReview.show(p, x, listOf(x.shown, o)) } }; Small(name(o)) { done { p -> PodReview.show(p, x, listOf(o)) } }; Small("${name(x.shown)} (زي ما هو)") { done(null) } }
            }
            if (list.size > 1) Row {
                TextButton(onClick = { skip = i - 1 }, enabled = i > 0) { Text("السابق") }
                TextButton(onClick = { skip = i + 1 }, enabled = i < list.size - 1) { Text("بعدين، اللي بعدها") }
            }
        }
    }
}

@Composable private fun Big(t: String, f: () -> Unit) = Button(onClick = f, modifier = Modifier.fillMaxWidth()) { Text(t, fontWeight = FontWeight.Bold) }
@Composable private fun Small(t: String, f: () -> Unit) = OutlinedButton(onClick = f, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { Text(t) }

private fun exportDir() = File(Settings.str("exportDir") ?: File(File(System.getProperty("user.home"), "Videos"), "ReactionRecorder").path)

@Composable
private fun ExportPanel(e: Editor, rev: Int) {
    var h by remember { mutableStateOf(Settings.int("exportH", 1080)) }
    val x = Studio.export.value
    val vertical = remember(rev) { e.p.st.orient == "v" }
    Section("تصدير الفيديو") {
        if (x != null && !x.done.value) { ExportProgress(x); return@Section }
        if (x != null && x.done.value) {
            if (x.error.value.isEmpty()) {
                Text("✓ خلص الفيديو", color = Green, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(x.file.name, color = TextDim, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { try { java.awt.Desktop.getDesktop().open(x.file) } catch (_: Throwable) {} }) { Text("شوف الفيديو") }
                    OutlinedButton(onClick = { try { java.awt.Desktop.getDesktop().open(x.file.parentFile) } catch (_: Throwable) {} }) { Text("افتح المجلد") }
                }
                for (w in x.ex.warnings.distinct().take(4)) Text("⚠ $w", color = Accent, fontSize = 12.sp)
            } else Text("ما زبط التصدير: ${x.error.value}", color = Red, fontSize = 13.sp)
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color(0xFF3A3F4B))
        }
        Text("الشكل", color = TextDim, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Pick("بالعرض", !vertical, Accent) { Studio.run { it.vertical(false) } }; Pick("بالطول", vertical, Accent) { Studio.run { it.vertical(true) } } }
        Text("الجودة", color = TextDim, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (q in listOf(720 to "720 (أسرع)", 1080 to "1080 (أوضح)")) Pick(q.second, h == q.first, Accent) { h = q.first; Settings.put("exportH", h) } }
        Spacer(Modifier.height(8.dp))
        Big("ابدأ التصدير") { Studio.export(e, h, exportDir()) }
        Spacer(Modifier.height(6.dp))
        Text("بينحفظ بمجلد الفيديوهات: ${exportDir().name}", color = TextDim, fontSize = 12.sp)
        Text("أسماء الأشخاص والكتابة والإنترو والانتقالات الناعمة لسا على الجوال بس.", color = TextDim, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
internal fun ExportProgress(x: Studio.Export) {
    var p by remember(x) { mutableStateOf(0f) }; var step by remember(x) { mutableStateOf("") }
    LaunchedEffect(x) { while (true) { p = x.ex.progress; step = x.ex.step; delay(300) } }
    val el = (System.currentTimeMillis() - x.t0) / 1000.0
    Text("$step… ${(p * 100).toInt()}%" + if (p > 0.12f && el > 8) " · باقي تقريبًا ${mmss(el / p * (1 - p))}" else "", color = TextMain, fontSize = 14.sp)
    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
    OutlinedButton(onClick = { x.ex.cancel() }) { Text("ألغي التصدير") }
}

/** خط الزمن (زمن التسجيل كله، والمقصوص غامق): اللقطات، ومين بيحكي، والعلامات */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TimelineView(e: Editor, rev: Int, t: Double) {
    val total = e.d.duration.coerceAtLeast(1.0)
    var width by remember { mutableStateOf(1f) }
    var zoom by remember(e) { mutableStateOf(max(1.0, total / 180.0)) } // بالبداية: 3 دقايق ظاهرة
    var left by remember(e) { mutableStateOf(0.0) }
    var drag by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    val span = total / zoom
    fun clampLeft(v: Double) = v.coerceIn(0.0, max(0.0, total - total / zoom))
    // الخط الأصفر بيضل ظاهر
    LaunchedEffect(t) { if (drag == null && (t < left || t > left + span)) left = clampLeft(t - span * 0.1) }
    val names = e.d.names
    val m = rememberTextMeasurer()
    val lanes = e.d.an.active.size.coerceAtMost(8)
    val h = 78 + lanes * 9
    fun setZoom(z: Double, at: Double) { val n = z.coerceIn(1.0, max(1.0, total / 8)); left = (at - (at - left) * zoom / n); zoom = n; left = clampLeft(left) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).padding(8.dp)) {
        Box(
            Modifier.fillMaxWidth().height(h.dp).onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
                .onPointerEvent(PointerEventType.Scroll) { ev ->
                    val c = ev.changes.first(); val d = c.scrollDelta.y + c.scrollDelta.x; val at = left + c.position.x / width * span
                    if (ev.keyboardModifiers.isCtrlPressed) setZoom(zoom * (if (d < 0) 1.25 else 0.8), at) else left = clampLeft(left + d * span * 0.06)
                }
                .pointerInput(e) {
                    awaitEachGesture {
                        val dn = awaitFirstDown(); fun at(x: Float) = (left + x / width * (total / zoom)).coerceIn(0.0, total)
                        val a = at(dn.position.x); var moved = false
                        while (true) {
                            val c = awaitPointerEvent().changes.first(); val b = at(c.position.x)
                            if (abs(c.position.x - dn.position.x) > 5) moved = true
                            if (moved) drag = min(a, b) to max(a, b)
                            c.consume(); if (!c.pressed) break
                        }
                        val r = drag; drag = null
                        if (moved && r != null && r.second - r.first > 0.1) { Studio.sel.value = r; Studio.run { it.go(r.first) } }
                        else {
                            // كبسة: اللقطة (أو المقصوص) اللي تحت الماوس
                            val x = e.cutAt(a)?.let { it.a to it.b } ?: e.shotAt(a)?.let { it.start to it.end }
                            Studio.sel.value = x; Studio.run { it.go(a) }
                        }
                    }
                },
        ) {
            val s = drag ?: Studio.sel.value
            Canvas(Modifier.fillMaxSize()) {
                val k = size.width / span.toFloat(); fun x(v: Double) = ((v - left) * k).toFloat()
                val top = 18.dp.toPx(); val sh = 44.dp.toPx(); val ln = 9.dp.toPx()
                // الوقت
                val step = listOf(1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 1200).firstOrNull { it * k > 62.dp.toPx() } ?: 1800
                var g = (left / step).toLong() * step
                while (g < left + span) { drawLine(Color(0xFF3A3F4B), Offset(x(g.toDouble()), 0f), Offset(x(g.toDouble()), size.height)); drawText(m, mmss(g.toDouble()), Offset(x(g.toDouble()) + 3, 0f), TextStyle(color = TextDim, fontSize = 11.sp)); g += step }
                // اللقطات
                for (q in e.p.shots) {
                    if (q.end < left || q.start > left + span) continue
                    val a = x(q.start); val w = x(q.end) - a
                    val who = if (q.type == PodShot.MULTI) q.others.toList() else listOf(q.main)
                    val hh = sh / who.size
                    for ((i, p) in who.withIndex()) drawRect((if (q.type == PodShot.WIDE) Gray else colorOf(p)).copy(alpha = 0.55f), Offset(a + 1, top + i * hh), Size(max(1f, w - 2), hh - (if (i < who.size - 1) 1 else 0)))
                    if (q.locked) drawRect(Accent, Offset(a + 1, top), Size(max(1f, w - 2), 3.dp.toPx()))
                    val label = when (q.type) { PodShot.MULTI -> "مع بعض"; PodShot.WIDE -> "العامة"; else -> names.getOrNull(q.main) ?: "" }
                    if (w > 30.dp.toPx()) clipRect(a, top, a + w, top + sh) {
                        val l = m.measure(label, TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = (w - 8).toInt().coerceAtLeast(1)))
                        drawText(l, topLeft = Offset(a + (w - l.size.width) / 2, top + (sh - l.size.height) / 2))
                    }
                }
                // مين بيحكي
                val fs = e.d.an.frameSec; val px = 2.dp.toPx()
                for (p in 0 until lanes) {
                    val r = e.d.an.active[p]; val y = top + sh + 6.dp.toPx() + p * ln; var cx = 0f
                    while (cx < size.width) {
                        val f0 = ((left + cx / k) / fs).toInt(); val f1 = ((left + (cx + px) / k) / fs).toInt().coerceAtLeast(f0)
                        var on = false; var f = f0; while (f <= f1 && !on) { if (f in r.indices && r[f]) on = true; f++ }
                        if (on) drawRect(colorOf(p), Offset(cx, y), Size(px, ln - 3.dp.toPx())); cx += px
                    }
                }
                // المقصوص
                for (c in PodStudio.liveCuts(e.p)) if (c.b > left && c.a < left + span) {
                    val a = x(c.a); val w = x(c.b) - a
                    drawRect(Color(0xD914161B), Offset(a, top), Size(w, size.height - top)); drawRect(Red, Offset(a, top), Size(max(1f, w), 2.dp.toPx()))
                    if (w > 44.dp.toPx()) { val l = m.measure("مقصوص", TextStyle(color = TextDim, fontSize = 12.sp)); drawText(l, topLeft = Offset(a + (w - l.size.width) / 2, top + (sh - l.size.height) / 2)) }
                }
                for (q in e.d.markers) if (q.t in left..(left + span)) drawText(m, if (q.kind == "star") "⭐" else "✖", Offset(x(q.t) - 6, 0f), TextStyle(color = if (q.kind == "star") Accent else Red, fontSize = 12.sp))
                if (s != null) { val a = x(s.first); val w = x(s.second) - a; drawRect(Color.White.copy(alpha = 0.10f), Offset(a, top), Size(w, size.height - top)); drawRect(Color.White, Offset(a, top), Size(max(2f, w), sh), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())) }
                if (rev < -1) return@Canvas // rev: إعادة رسم بعد كل تعديل
            }
            Canvas(Modifier.fillMaxSize()) { val x = ((t - left) / span * size.width).toFloat(); if (x in 0f..size.width) drawLine(Accent, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx()) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("اسحب بالماوس لتحدد جزء · العجلة بتحرّك الخط · المسطرة (Space) تشغيل · Delete قص", color = TextDim, fontSize = 12.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
            TextButton(onClick = { setZoom(zoom * 1.6, t) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("كبّر الخط", fontSize = 13.sp) }
            TextButton(onClick = { setZoom(zoom / 1.6, t) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("صغّره", fontSize = 13.sp) }
            TextButton(onClick = { setZoom(1.0, t) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("كله", fontSize = 13.sp) }
        }
    }
}
