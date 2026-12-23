package com.reactionrecorder.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

/**
 * الأشخاص: مين كمرته ومين مايكه. نفس اللي بيفهمه المونتاج بالجوال (extra.people [{n,c,m}] و wides).
 *  • كل كمرة موصولة مش محددة = شخص لحاله بمايكها (تلقائي، بدون ما تعمل إشي).
 *  • شخصين قدام نفس الكمرة: نفس الكمرة ومايكين.
 *  • جوال شغّال مايك، أو مايك لابتوب: بينربط بشخص إله كمرة.
 */
object People {
    data class Person(val name: String, val cam: String, val mic: String) {
        val empty get() = cam.isEmpty() && mic.isEmpty()
    }

    /** جهاز متاح هلأ: cam = بيصوّر (وإلا مايك بس) */
    data class Dev(val id: String, val name: String, val cam: Boolean)

    enum class Lvl { OK, INFO, WARN }

    /**
     * شخص للعرض وللتسجيل. saved = رقمه بالمحفوظين (-1 = تلقائي). cam/mic = المختار (ممكن مش موصول)،
     * useCam/useMic = اللي رح يتسجّل فعلًا.
     */
    data class Slot(val saved: Int, val name: String, val cam: String, val mic: String, val useCam: String, val useMic: String, val note: String, val lvl: Lvl) {
        val live get() = useCam.isNotEmpty() || useMic.isNotEmpty()
    }

    data class Plan(val slots: List<Slot>, val wides: List<String>) {
        val warnings get() = slots.filter { it.lvl == Lvl.WARN && (it.live || it.saved < 0) }.map { "${it.name}: ${it.note}" }
        val real get() = slots.filter { it.live }
    }

    /** المنطق كله هون (بدون واجهة ولا أجهزة، عشان ينفحص) */
    fun plan(saved: List<Person>, wides: Set<String>, devs: List<Dev>): Plan {
        val by = devs.associateBy { it.id }
        val wideOn = devs.filter { it.cam && it.id in wides }.map { it.id }
        val used = HashSet<String>(wideOn)
        val out = ArrayList<Slot>()
        for ((i, p) in saved.withIndex()) {
            if (p.cam.isNotEmpty()) used += p.cam
            if (p.mic.isNotEmpty()) used += p.mic
            val cam = by[p.cam]?.takeIf { it.cam }?.id ?: ""
            val mic = by[p.mic]?.id ?: cam
            val name = p.name.ifBlank { by[p.cam]?.name ?: by[p.mic]?.name ?: "شخص ${i + 1}" }
            val (n, l) = when {
                p.empty -> "اختار كمرته ومايكه" to Lvl.WARN
                cam.isEmpty() && mic.isEmpty() -> "أجهزته مش موصولة" to Lvl.INFO
                p.cam.isNotEmpty() && cam.isEmpty() -> (if (by[p.cam] != null) "جهاز كمرته شغّال مايك بس" else "كمرته مش موصولة") to Lvl.WARN
                p.mic.isNotEmpty() && by[p.mic] == null -> "مايكه مش موصول، رح يتسجّل بمايك كمرته" to Lvl.WARN
                cam.isEmpty() -> "بدون كمرة: صوته بس" to Lvl.INFO
                else -> "" to Lvl.OK
            }
            out += Slot(i, name, p.cam, p.mic.ifEmpty { p.cam }, cam, mic, n, l)
        }
        for (d in devs) if (d.id !in used) {
            out += if (d.cam) Slot(-1, d.name, d.id, d.id, d.id, d.id, "", Lvl.OK)
            else if (devs.none { it.cam }) Slot(-1, d.name, "", d.id, "", d.id, "صوته بس", Lvl.INFO)
            else Slot(-1, d.name, "", d.id, "", d.id, "مايك مش مربوط بكمرة: الكمرة ما رح تقلب عليه", Lvl.WARN)
        }
        // نفس المايك لشخصين: ما بنقدر نعرف مين فيهم بيحكي
        val dup = out.filter { it.useMic.isNotEmpty() }.groupBy { it.useMic }.filterValues { it.size > 1 }
        return Plan(out.map { s ->
            val o = dup[s.useMic]?.firstOrNull { it !== s }
            if (o != null && s.lvl != Lvl.WARN) s.copy(note = "نفس مايك ${o.name}: ما بينعرف مين بيحكي فيهم", lvl = Lvl.WARN) else s
        }, wideOn)
    }

    // ───── المحفوظ ─────

    private val lock = Any()
    private var list: List<Person>? = null
    private var wideSet: Set<String> = emptySet()

    private fun ensure(): List<Person> = list ?: run {
        val o = try { Settings.str("people")?.let { JSONObject(it) } } catch (_: Throwable) { null }
        val l = if (o != null) {
            wideSet = o.optJSONArray("w")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
            o.optJSONArray("p")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { Person(it.optString("n"), it.optString("c"), it.optString("m")) } } } ?: emptyList()
        } else oldLinks()
        list = l
        l
    }

    /** الربط القديم (مايك لابتوب ← كمرة) من الإعدادات */
    private fun oldLinks(): List<Person> = try {
        val o = JSONObject(Settings.str("mics") ?: "{}")
        o.keys().asSequence().map { k -> Person("", o.getJSONObject(k).optString("cam"), LocalMics.idOf(k)) }.filter { it.cam.isNotEmpty() }.toList()
    } catch (_: Throwable) { emptyList() }

    val saved: List<Person> get() = synchronized(lock) { ensure() }
    val wides: Set<String> get() = synchronized(lock) { ensure(); wideSet }

    fun save(l: List<Person>, w: Set<String> = wides) = synchronized(lock) {
        list = l; wideSet = w
        Settings.put("people", JSONObject().put("w", JSONArray(w.toList()))
            .put("p", JSONArray(l.map { JSONObject().put("n", it.name).put("c", it.cam).put("m", it.mic) })).toString())
    }

    fun devs(): List<Dev> = Hub.links.values.filter { it.connected }.sortedBy { it.name }.map { Dev(it.id, it.name, it.role == "both") } +
        LocalMics.active().sortedBy { it.key }.map { Dev(it.id, it.name, false) }

    fun current(): Plan = plan(saved, wides, devs())

    // ───── التعديل (بيرجّع القائمة الجديدة؛ منطق خالص) ─────

    /** شخص تلقائي بينتعدّل ← بينحفظ. المايك إلا لشخص واحد، والكمرة ممكن لأكثر من شخص */
    fun edited(l: List<Person>, s: Slot, name: String? = null, cam: String? = null, mic: String? = null): List<Person> {
        val old = if (s.saved >= 0) l[s.saved] else Person("", s.cam, if (s.mic == s.cam) "" else s.mic)
        val c = cam ?: old.cam
        var m = mic ?: old.mic
        if (cam == "" && m.isEmpty()) m = old.cam // شال الكمرة: بيضل صوت جهازها
        val p = Person(name ?: old.name, c, if (m == c) "" else m)
        val rest = l.mapIndexed { i, x -> if (i != s.saved && mic != null && mic.isNotEmpty() && x.mic == mic) x.copy(mic = "") else x }
        return if (s.saved >= 0) rest.toMutableList().also { it[s.saved] = p } else rest + p
    }

    /** زر «+ شخص»: التلقائيين اللي إلهم كمرة بينحفظوا أول، عشان الثاني يقدر يشاركهم نفس الكمرة */
    fun added(l: List<Person>, plan: Plan): List<Person> =
        l + plan.slots.filter { it.saved < 0 && it.cam.isNotEmpty() }.map { Person("", it.cam, "") } + Person("", "", "")
}

@OptIn(ExperimentalLayoutApi::class)
/** بطاقات الأشخاص: لكل واحد اسمه، كمرته، مايكه، ومستوى صوته الحي */
@Composable
fun PeoplePanel(plan: People.Plan, v: HubView, onSave: (List<People.Person>, Set<String>) -> Unit = { l, w -> People.save(l, w) }, saved: List<People.Person> = People.saved, wides: Set<String> = People.wides) {
    val rec = v.session != null
    val cams = v.devices.filter { it.connected && it.role == "both" }
    val names = v.devices.associate { it.id to it.name } + v.mics.associate { it.id to it.name }
    val levels = v.devices.associate { it.id to it.level } + v.mics.associate { it.id to it.level }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("الأشخاص", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            val w = plan.warnings.size
            if (plan.slots.isNotEmpty()) Text(
                if (w > 0) "⚠ $w بدهم انتباه" else "✓ كل واحد إله مايكه",
                color = if (w > 0) Accent else Green, fontSize = 13.sp,
            )
            Spacer(Modifier.weight(1f))
            if (!rec) {
                WideMenu(cams, wides) { onSave(saved, it) }
                TextButton(onClick = { onSave(People.added(saved, plan), wides) }) { Text("+ شخص", fontSize = 13.sp) }
            }
        }
        if (plan.slots.isEmpty()) Text("لما توصّل جوال أو تفتح مايك، كل واحد بيطلعله بطاقة هون: مين كمرته ومين مايكه.", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 10.dp))
        if (rec) Text("وقت التسجيل ما بيتغيّر الربط. بتقدر تغيّره بعدين من المونتاج.", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
        FlowRow(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val seen = HashMap<String, Int>()
            for (s in plan.slots) key("${s.cam}/${s.mic}".let { k -> val n = seen.merge(k, 1, Int::plus); "$k#$n" }) {
                PersonCard(s, cams.map { it.id to it.name }, v.devices.filter { it.connected }.map { it.id to it.name } + v.mics.filter { it.on }.map { it.id to it.name },
                    names, levels[s.useMic] ?: 0, !rec,
                    edit = { n, c, m -> onSave(People.edited(saved, s, n, c, m), wides) },
                    remove = { onSave(saved.filterIndexed { i, _ -> i != s.saved }, wides) })
            }
        }
    }
}

@Composable
private fun WideMenu(cams: List<DevView>, wides: Set<String>, save: (Set<String>) -> Unit) {
    if (cams.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val on = cams.filter { it.id in wides }
    Box {
        TextButton(onClick = { open = true }) { Text("كمرة عامة: " + if (on.isEmpty()) "ما في" else on.joinToString("، ") { it.name }, fontSize = 13.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text("كمرة بتجيب الكل: بتطلع بالسكوت أو لما الكل يحكي", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            for (c in cams) DropdownMenuItem(text = { Text((if (c.id in wides) "✓ " else "") + c.name) }, onClick = { save(if (c.id in wides) wides - c.id else wides + c.id); open = false })
        }
    }
}

@Composable
private fun PersonCard(
    s: People.Slot, cams: List<Pair<String, String>>, mics: List<Pair<String, String>>, names: Map<String, String>, level: Int, enabled: Boolean,
    edit: (String?, String?, String?) -> Unit, remove: () -> Unit,
) {
    // زر الماتيريال بياخذ 48 نقطة بالطول لحاله (للمس): على اللابتوب بماوس ما في داعي
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) { Column(Modifier.width(250.dp).clip(RoundedCornerShape(10.dp)).background(Panel).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            var typed by remember { mutableStateOf<String?>(null) } // وهو بيكتب بس؛ غير هيك الاسم المحفوظ
            BasicTextField(
                value = typed ?: s.name, onValueChange = { typed = it.take(30); if (it.isNotBlank()) edit(it.take(30).trim(), null, null) }, singleLine = true, enabled = enabled,
                textStyle = TextStyle(color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold), cursorBrush = SolidColor(Accent),
                modifier = Modifier.weight(1f).onFocusChanged { if (!it.isFocused) typed = null },
            )
            if (enabled && s.saved >= 0) TextButton(onClick = remove, modifier = Modifier.height(22.dp), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("شيله", fontSize = 12.sp, color = TextDim) }
        }
        Pick("الكمرة", s.cam, "بدون كمرة", cams, names, enabled, s.useCam.isEmpty() && s.cam.isNotEmpty()) { edit(null, it, null) }
        Pick("المايك", s.mic, "ما في مايك", mics.filter { it.first != s.cam }, names, enabled, s.mic.isNotEmpty() && s.useMic != s.mic, if (s.mic == s.cam && s.cam.isNotEmpty()) "مايك الكمرة نفسها" else null) { edit(null, null, it) }
        Spacer(Modifier.height(4.dp))
        if (s.useMic.isNotEmpty()) LevelBar(level)
        if (s.note.isNotEmpty()) Text(
            (if (s.lvl == People.Lvl.WARN) "⚠ " else "") + s.note, fontSize = 12.sp, lineHeight = 15.sp,
            color = if (s.lvl == People.Lvl.WARN) Accent else TextDim, modifier = Modifier.padding(top = 4.dp),
        )
    } }
}

@Composable
private fun Pick(label: String, cur: String, none: String, opts: List<Pair<String, String>>, names: Map<String, String>, enabled: Boolean, off: Boolean, show: String? = null, set: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextDim, fontSize = 13.sp, modifier = Modifier.width(48.dp))
        Box(Modifier.weight(1f)) {
            TextButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(
                    (show ?: if (cur.isEmpty()) none else names[cur] ?: "مش موصول") + (if (off && names[cur] != null) " (مش موصول)" else "") + " ▾",
                    fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text(if (label == "المايك") "مايك الكمرة نفسها" else none) }, onClick = { set(""); open = false })
                for ((id, n) in opts) DropdownMenuItem(text = { Text((if (id == cur) "✓ " else "") + n) }, onClick = { set(id); open = false })
            }
        }
    }
}
