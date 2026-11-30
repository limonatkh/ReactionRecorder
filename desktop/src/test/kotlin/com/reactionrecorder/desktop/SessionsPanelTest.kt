package com.reactionrecorder.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import kotlin.test.Test
import kotlin.test.assertTrue

/** يرسم شاشة «كل الجلسات» لصورة (بدون نافذة) عشان نشوفها: build/ui/sessions.png */
class SessionsPanelTest {
    @Test
    fun rendersSessionsPanel() {
        // جلستين: وحدة كاملة ووحدة ناقصة ملف
        val a = SessionStore.create("p" + System.currentTimeMillis())
        SessionStore.update(a.id) { s ->
            s.kind = "podcast"; s.ended = true; s.startElapsedNs = 0; s.endElapsedNs = 95_000_000_000
            s.devices["cam1"] = DevInfo("cam1", "عماد", "both").also { it.started = true; it.uploaded = true }
            s.devices["pc-1"] = DevInfo("pc-1", "مايك الكمبيوتر", "mic").also { it.started = true; it.uploaded = true }
            s.extra = """{"people":[{"n":"عماد","c":"cam1","m":"pc-1"}]}"""
        }
        val b = SessionStore.create("p" + (System.currentTimeMillis() + 1))
        SessionStore.update(b.id) { s ->
            s.kind = "podcast"; s.ended = true; s.endElapsedNs = 30_000_000_000
            s.devices["cam2"] = DevInfo("cam2", "جوال 2", "both").also { it.started = true; it.uploaded = false }
        }
        val phone = DevView("ph", "عماد", "both", true, false, 80, 20000, 1080, 20, null, 0, 0, "", 0, null, null, false, ver = 3)
        val scene = ImageComposeScene(1100, 520) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(Modifier.fillMaxSize().background(Bg).padding(20.dp)) { SessionsPanel(listOf(phone)) }
            }
        }
        var img = scene.render(0)
        // القائمة بتنقرأ بالخلفية: نرسم كم مرة لحد ما تطلع
        for (i in 1..20) { Thread.sleep(150); img = scene.render(i * 150_000_000L) }
        val out = java.io.File("build/ui").also { it.mkdirs() }.resolve("sessions.png")
        out.writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
        assertTrue(out.length() > 5000)
    }
}
