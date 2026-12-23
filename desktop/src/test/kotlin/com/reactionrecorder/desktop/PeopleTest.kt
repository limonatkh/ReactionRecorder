package com.reactionrecorder.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.reactionrecorder.desktop.People.Dev
import com.reactionrecorder.desktop.People.Lvl
import com.reactionrecorder.desktop.People.Person
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PeopleTest {
    private val cam1 = Dev("c1", "عماد", true); private val cam2 = Dev("c2", "جوال ليث", true)
    private val phoneMic = Dev("m1", "جوال مايك", false); private val pc = Dev("pc-a", "مايك لابتوب", false)
    private fun real(p: People.Plan) = p.real.map { Triple(it.name, it.useCam, it.useMic) }

    @Test
    fun withoutAnySetup() {
        val p = People.plan(emptyList(), emptySet(), listOf(cam1, cam2, phoneMic))
        assertEquals(listOf(Triple("عماد", "c1", "c1"), Triple("جوال ليث", "c2", "c2"), Triple("جوال مايك", "", "m1")), real(p))
        assertEquals(1, p.warnings.size) // المايك السايب بس
        // ولا كمرة: ما في داعي للتحذير
        assertTrue(People.plan(emptyList(), emptySet(), listOf(phoneMic, pc)).warnings.isEmpty())
    }

    @Test
    fun phoneAsMicForACamera() {
        val devs = listOf(cam1, phoneMic)
        val s = People.plan(emptyList(), emptySet(), devs).slots.first { it.cam == "c1" }
        var l = People.edited(emptyList(), s, mic = "m1")
        l = People.edited(l, People.plan(l, emptySet(), devs).slots[0], name = "ليث")
        val p = People.plan(l, emptySet(), devs)
        assertEquals(listOf(Triple("ليث", "c1", "m1")), real(p)); assertTrue(p.warnings.isEmpty())
        // المايك انقطع: صوت الكمرة، مع تحذير
        val off = People.plan(l, emptySet(), listOf(cam1))
        assertEquals(listOf(Triple("ليث", "c1", "c1")), real(off)); assertEquals(1, off.warnings.size)
        // ولا جهاز موصول: ما بيدخل بالتسجيل وما بيحذّر
        val none = People.plan(l, emptySet(), listOf(cam2))
        assertEquals(listOf("c2"), none.real.map { it.useCam }); assertTrue(none.warnings.isEmpty())
        // نفس الشي من جهة المايك: بيختار الكمرة، وشخص الكمرة التلقائي بيندمج معه
        val loose = People.plan(emptyList(), emptySet(), devs).slots.first { it.mic == "m1" }
        assertEquals(listOf(Triple("عماد", "c1", "m1")), real(People.plan(People.edited(emptyList(), loose, cam = "c1"), emptySet(), devs)))
    }

    @Test
    fun twoPeopleOnOneCamera() {
        val devs = listOf(cam1, phoneMic, pc)
        var l = People.edited(emptyList(), People.plan(emptyList(), emptySet(), devs).slots[0], mic = "m1")
        l = People.added(l, People.plan(l, emptySet(), devs))
        fun last() = People.plan(l, emptySet(), devs).slots.last { it.saved >= 0 }
        assertEquals(Lvl.WARN, last().lvl); assertTrue(!last().live)
        l = People.edited(l, last(), cam = "c1")
        assertEquals(Lvl.OK, last().lvl) // مايك الكمرة إله لحاله، والأول إله m1
        l = People.edited(l, last(), mic = "pc-a", name = "سامي")
        assertEquals(listOf(Triple("عماد", "c1", "m1"), Triple("سامي", "c1", "pc-a")), real(People.plan(l, emptySet(), devs)))
        // نفس المايك ما بيضل لشخصين: بينتقل
        l = People.edited(l, last(), mic = "m1")
        assertEquals(listOf("c1", "m1"), People.plan(l, emptySet(), devs).slots.filter { it.saved >= 0 }.map { it.useMic })
        // الاثنين على مايك الكمرة: تحذير
        l = People.edited(l, last(), mic = "")
        assertEquals(2, People.plan(l, emptySet(), devs).slots.count { it.saved >= 0 && it.lvl == Lvl.WARN })
    }

    @Test
    fun addKeepsTheAutomaticPeople() {
        val devs = listOf(cam1, cam2)
        val l = People.added(emptyList(), People.plan(emptyList(), emptySet(), devs))
        assertEquals(3, l.size); assertEquals(listOf("c1", "c2"), People.plan(l, emptySet(), devs).real.map { it.useCam })
    }

    @Test
    fun wideCameraAndNoCamera() {
        val p = People.plan(emptyList(), setOf("c2", "gone"), listOf(cam1, cam2))
        assertEquals(listOf("c2"), p.wides); assertEquals(listOf("c1"), p.real.map { it.useCam })
        val l = People.edited(emptyList(), People.plan(emptyList(), emptySet(), listOf(cam1)).slots[0], cam = "")
        assertEquals(listOf(Triple("عماد", "", "c1")), real(People.plan(l, emptySet(), listOf(cam1))))
    }

    private fun dev(id: String, name: String, role: String, level: Int) = DevView(id, name, role, true, false, 80, 20000, 1080, 20, null, 0, level, "", 0, null, null, false, ver = 3)

    /** بيرسم البطاقات وبيكبس عليهم فعلًا: build/ui/people*.png */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun clickingTheCardLinksTheMic() {
        val devs = listOf(cam1, cam2, phoneMic)
        val views = listOf(dev("c1", "عماد", "both", 9000), dev("c2", "جوال ليث", "both", 4000), dev("m1", "جوال مايك", "mic", 12000))
        var saved by mutableStateOf(emptyList<Person>()); var wides by mutableStateOf(emptySet<String>())
        val scene = ImageComposeScene(1000, 420) {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    val plan = People.plan(saved, wides, devs)
                    val v = HubView(true, "", "1", 1, 3000, emptyList(), "", views, 0, null, 0, false, emptyList(), null, emptyList(), null, emptyList(), 0, false, plan)
                    Box(Modifier.fillMaxSize().background(Bg).padding(16.dp)) { PeoplePanel(plan, v, { l, w -> saved = l; wides = w }, saved, wides) }
                }
            }
        }
        var t = 0L
        fun shot(n: String) { var i = scene.render(t); repeat(25) { t += 40_000_000; i = scene.render(t) }; File("build/ui").mkdirs(); File("build/ui/$n.png").writeBytes(i.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        fun click(x: Float, y: Float) {
            for (e in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) { scene.sendPointerEvent(e, Offset(x, y)); t += 40_000_000; scene.render(t) }
        }
        shot("people1")
        click(CARD_MIC_X, CARD_MIC_Y); shot("people2")
        click(MENU_X, MENU_Y); shot("people3")
        scene.close()
        assertEquals(listOf(Person("", "c1", "m1")), saved)
    }

    /** الشاشة كلها بمقاس اللابتوب الصغير (1366×768): build/ui/screen-*.png */
    @Test
    fun wholeScreenOnASmallLaptop() {
        val img = androidx.compose.ui.graphics.ImageBitmap(320, 180).also { b ->
            androidx.compose.ui.graphics.Canvas(b).drawRect(0f, 0f, 320f, 180f, androidx.compose.ui.graphics.Paint().apply { color = androidx.compose.ui.graphics.Color(0xFF3A6EA5) })
        }
        val views = listOf(dev("c1", "عماد", "both", 9000).copy(frame = img), dev("c2", "ليث", "both", 4000).copy(frame = img), dev("m1", "جوال مايك", "mic", 12000))
        val v = HubView(true, "", "1234", 47600, 3000, emptyList(), "RRSAT2|1.1.1.1:1|1|1234|x|y", views, 0, null, 0, false, emptyList(), null, emptyList(), null, emptyList(), 0, false, People.plan(emptyList(), emptySet(), listOf(cam1, cam2, phoneMic)))
        val was = UiPrefs.pair.value
        try {
            for ((tab, pair) in listOf("dev" to false, "dev" to true, "ppl" to false)) {
                UiPrefs.tab.value = tab; UiPrefs.pair.value = pair
                val scene = ImageComposeScene(1350, 690) {
                    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel)) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { MainScreen(v) }
                    }
                }
                var i = scene.render(0); for (k in 1..10) i = scene.render(k * 40_000_000L)
                File("build/ui").mkdirs(); val f = File("build/ui/screen-$tab-$pair.png"); f.writeBytes(i.encodeToData(EncodedImageFormat.PNG)!!.bytes); scene.close()
                assertTrue(f.length() > 8000)
            }
        } finally { UiPrefs.tab.value = "dev"; UiPrefs.pair.value = was }
    }

    private companion object { const val CARD_MIC_X = 830f; const val CARD_MIC_Y = 150f; const val MENU_X = 830f; const val MENU_Y = 293f }
}
