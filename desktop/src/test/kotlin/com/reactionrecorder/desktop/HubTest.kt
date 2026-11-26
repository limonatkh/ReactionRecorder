package com.reactionrecorder.desktop

import com.reactionrecorder.desktop.fake.FakeDev
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** المدير + جهاز وهمي بنفس البروتوكول، بنفس العملية: نفس اللي بتعمله أزرار الواجهة */
class HubTest {
    @Test
    fun qrPayloadMatchesPhoneFormat() {
        val q = SatNet.qrPayload(listOf("192.168.137.1", "10.0.0.5"), "0420", 47600, "abc123", "كمبيوتر|X")
        assertEquals("RRSAT2|192.168.137.1:47600,10.0.0.5:47600|47600|0420|abc123|كمبيوتر X", q)
        // نفس فحص parseQr تبع الجوال: 4 أرقام، النوع RRSAT2، 6 أجزاء
        val p = q.split('|')
        assertEquals(6, p.size)
        assertTrue(p[3].matches(Regex("[0-9]{4}")))
    }

    @Test
    fun connectSwitchRolePreviewAndInterval() {
        Hub.start()
        assertTrue(Hub.running, Hub.lastError)
        val host = "127.0.0.1:${Hub.port}"
        val dev = FakeDev(host, Hub.pin, "test-dev", "تجربة", both = false, test = false, n = 1)
        val t = Thread { dev.run(9) }.also { it.start() }

        Thread.sleep(1500)
        val link = Hub.links["test-dev"]
        assertNotNull(link, "الجهاز ما ظهر عند المدير")
        assertTrue(link.connected)
        assertEquals("mic", link.role)
        assertTrue(link.battery >= 0, "ما وصلت البطارية")
        assertTrue(link.freeMb > 0, "ما وصلت المساحة")

        Hub.setPreviewInterval(2000)   // زر «2 ث»
        Hub.setRole("test-dev", "both") // زر «خليه كمرة ومايك»
        t.join()

        assertTrue(dev.roleChanged, "الجهاز ما وصله أمر تغيير الدور")
        assertEquals("both", link.role, "المدير ما عرف إنه الدور تغيّر")
        assertEquals(2000, dev.pvIv, "فترة المعاينة ما وصلت الجهاز")
        assertTrue(dev.framesSent >= 2, "الجهاز بعت ${dev.framesSent} صور بس")
        assertNotNull(link.frame, "ولا صورة انفكّت عند المدير")
        assertTrue(link.rttMs >= 0, "ما انقاست الساعة")
        Thread.sleep(500)
        assertTrue(!link.connected, "لما الجهاز سكّر، المدير لسا شايفه موصول")
        Hub.setPreviewInterval(3000)
        Hub.stop()
    }
}
