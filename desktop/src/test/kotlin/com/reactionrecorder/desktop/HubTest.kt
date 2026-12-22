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

    /** المرحلة 3: أوامر التحكم بتوصل والجهاز بيرجّع القيم، والاسم والكتم بيتحدّثوا عند المدير */
    @Test
    fun fullControlRoundTrip() {
        Hub.links.clear(); Hub.start()
        val dev = FakeDev("127.0.0.1:${Hub.port}", Hub.pin, "ctl-dev", "تحكم", both = true, test = false, n = 3)
        val t = Thread { dev.run(8) }.also { it.start() }
        Thread.sleep(1500)
        val l = Hub.links["ctl-dev"]!!
        assertEquals(2, l.caps?.optInt("v"), "caps v2 ما وصل")
        assertTrue(l.caps!!.optBoolean("manualFocus"))
        val o = org.json.JSONObject().put("afLock", true).put("aeLock", true).put("awb", "cloudy").put("awbLock", true)
            .put("focusDist", 2.5).put("fps", 24).put("lens", "2").put("zoom", 2.0).put("exp", -3).put("torch", true).put("gain", 1.5).put("aSrc", 2).put("saver", true)
        Hub.sendCfg("ctl-dev", o)
        Hub.sendCfg("ctl-dev", org.json.JSONObject().put("afx", 0.25).put("afy", 0.75))
        Hub.sendCfg("ctl-dev", org.json.JSONObject().put("restartCam", true))
        Hub.sendCfg("ctl-dev", org.json.JSONObject().put("name", "كمرة يمين"))
        Thread.sleep(800)
        val c = l.cfgs!!
        for (k in o.keys()) {
            if (k == "t") continue
            val a = o.get(k); val b = c.get(k)
            if (a is Number) assertEquals(a.toDouble(), (b as Number).toDouble(), 1e-9, "القيمة $k ما رجعت")
            else assertEquals(a.toString(), b.toString(), "القيمة $k ما رجعت")
        }
        assertEquals("0.25,0.75", dev.lastTap)
        assertEquals(1, dev.restarts)
        assertEquals("كمرة يمين", l.name, "الاسم ما تحدّث عند المدير")
        // المعاينة المكبّرة: شبه مباشر لهالجهاز بس، وبترجع لما يرجع
        Hub.setBig("ctl-dev"); Thread.sleep(400)
        assertEquals(150, dev.pvIv); assertEquals(480, dev.pvPx)
        Hub.setBig(null); Thread.sleep(400)
        assertEquals(Hub.previewIvMs, dev.pvIv); assertEquals(320, dev.pvPx)
        // إطفاء الشاشة وتصحيتها: المدير بيعرف حالتها من lvl.scr
        assertEquals(true, l.screenOn)
        Hub.sendCfg("ctl-dev", org.json.JSONObject().put("lockNow", true)); Thread.sleep(800)
        assertEquals(false, l.screenOn, "الشاشة ما انطفت")
        Hub.sendCfg("ctl-dev", org.json.JSONObject().put("wakeNow", true)); Thread.sleep(800)
        assertEquals(true, l.screenOn, "الشاشة ما صحيت")
        Hub.setMuted("ctl-dev", true)
        val sid = Hub.startSession()!!
        assertEquals(false, SessionStore.load(sid)!!.devices["ctl-dev"]!!.useAudio, "الكتم ما انحفظ بالجلسة")
        Hub.stopSession()
        Hub.setMuted("ctl-dev", false)
        t.join()
        Hub.stop()
    }

    /** المرحلة 4: التنبيهات (سخونة، بطارية، كمرة وقفت)، علامات ⭐✖، والفحص السريع */
    @Test
    fun alertsMarksAndQuickCheck() {
        Hub.links.clear(); Hub.start()
        val host = "127.0.0.1:${Hub.port}"
        val bad = FakeDev(host, Hub.pin, "bad-dev", "جوال مشاكل", both = true, test = false, n = 4).also { it.temp = 3; it.camFail = true; it.batOverride = 8 }
        val ok = FakeDev(host, Hub.pin, "ok-dev", "جوال تمام", both = false, test = false, n = 5)
        val slow = FakeDev(host, Hub.pin, "slow-dev", "جوال بطيء", both = true, test = false, n = 6).also { it.fpsOut = 12.0 }
        val ts = listOf(bad, ok, slow).map { d -> Thread { d.run(30) }.also { it.start() } }
        Thread.sleep(1500)
        var keys = Alerts.compute().map { it.key }
        assertTrue("hot-bad-dev" in keys && "bat-bad-dev" in keys, "تنبيهات قبل التسجيل: $keys")
        assertTrue(keys.none { it.endsWith("ok-dev") }, "الجوال السليم إله تنبيه: $keys")

        val sid = Hub.startSession()!!
        Thread.sleep(1500)
        Hub.mark("star"); Hub.mark("x")
        keys = Alerts.compute().map { it.key }
        assertTrue("cam-bad-dev" in keys, "ما طلع تنبيه الكمرة وقفت: $keys")
        assertTrue(keys.none { it == "fps-ok-dev" || it == "fps-bad-dev" }, "تنبيه إطارات بالغلط: $keys")
        Thread.sleep(4500) // تنبيه الإطارات بيستنى 4 ثواني ورا بعض
        keys = Alerts.compute().map { it.key }
        assertTrue("fps-slow-dev" in keys, "ما طلع تنبيه ضياع الإطارات: $keys")
        Hub.stopSession()
        val marks = org.json.JSONArray(java.io.File(SessionStore.dir(sid), "markers.json").readText())
        assertEquals(2, marks.length()); assertEquals("star", marks.getJSONObject(0).getString("k")); assertEquals("oops", marks.getJSONObject(1).getString("k"))

        // فحص سريع: بيسجّل 5 ثواني وبيوقف لحاله، والملفات بتوصل
        Thread.sleep(2500)
        val c = Hub.quickCheck()!!
        assertTrue(c.startsWith("c"))
        val tq = System.currentTimeMillis()
        while (Hub.activeSession != null && System.currentTimeMillis() - tq < 10_000) Thread.sleep(200)
        assertEquals(null, Hub.activeSession, "الفحص ما وقف لحاله")
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 10_000 && SessionStore.load(c)!!.devices.values.any { !it.uploaded }) Thread.sleep(300)
        val s = SessionStore.load(c)!!
        assertEquals("check", s.kind)
        assertTrue(s.devices.values.all { it.uploaded }, "ملفات الفحص ما وصلت")
        assertTrue(java.io.File(SessionStore.devDir(c, "ok-dev"), "audio.wav").length() > 44)
        ts.forEach { it.join() }
        Hub.stop()
    }

    /** مايك الكمبيوتر الحقيقي: بيسجّل WAV بطول صح ومعه meta.json (بيتخطى إذا ما في مايك) */
    @Test
    fun pcMicRecordsWav() {
        LocalMics.refresh()
        println("pc mics: " + LocalMics.mics.values.joinToString { "'${it.key}'" })
        val m = LocalMics.mics.values.firstOrNull() ?: run { println("SKIP: no mic"); return }
        LocalMics.setOn(m, true)
        assertTrue(m.on, "ما انفتح المايك: ${m.error}")
        Hub.links.clear(); Hub.start()
        val sid = Hub.startSession()!!
        Thread.sleep(3000)
        Hub.stopSession()
        LocalMics.setOn(m, false)
        val wav = java.io.File(SessionStore.devDir(sid, m.id), "audio.wav")
        val meta = org.json.JSONObject(java.io.File(SessionStore.devDir(sid, m.id), "meta.json").readText())
        val frames = meta.getJSONObject("audio").getLong("frames")
        val rate = meta.getJSONObject("audio").getInt("rate")
        println("pc mic '${m.key}': rate=$rate frames=$frames (${frames * 1000 / rate} ms) wav=${wav.length()} bytes")
        assertEquals(44L + frames * 2, wav.length())
        assertTrue(frames * 1000 / rate in 2500..3600, "طول التسجيل غلط: ${frames * 1000 / rate} ms")
        val s = SessionStore.load(sid)!!
        assertTrue(s.devices[m.id]!!.uploaded)
        Hub.stop()
    }

    /** المرحلة 2: ابدأ للكل، مؤقت، أوقف، والملفات بتوصل (مع رفع بينقطع بالنص وبيكمّل) */
    @Test
    fun recordStopAndCollectFiles() {
        Hub.links.clear()
        Hub.start()
        val host = "127.0.0.1:${Hub.port}"
        val cam = FakeDev(host, Hub.pin, "rec-cam", "كمرة", both = true, test = false, n = 1).also { it.dropFirstUpload = true }
        val mic = FakeDev(host, Hub.pin, "rec-mic", "مايك", both = false, test = false, n = 2)
        val threads = listOf(cam, mic).map { d -> Thread { d.run(25) }.also { it.start() } }
        Thread.sleep(2000)
        assertEquals(2, Hub.usableLinks().size)

        // بطاقة شخص: كمرة rec-cam مع مايك جوال ثاني rec-mic
        People.save(listOf(People.Person("ليث", "rec-cam", "rec-mic")), emptySet())
        val sid = Hub.startSession()
        People.save(emptyList(), emptySet())
        assertNotNull(sid)
        Thread.sleep(1500)
        assertEquals(1, cam.starts); assertEquals(1, mic.starts)
        Hub.pause(); Thread.sleep(600); Hub.resume()
        Thread.sleep(2500) // لازم يجي ping كمان مرة عشان تنحفظ عيّنات وقت الجلسة
        Hub.stopSession()

        // نستنى الرفع (بعد 1.5 ثانية المدير بيطلب الملفات)
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 15_000) {
            val s = SessionStore.load(sid)!!
            if (s.devices.values.all { it.uploaded }) break
            Thread.sleep(300)
        }
        val s = SessionStore.load(sid)!!
        assertTrue(s.ended && s.endElapsedNs > s.startElapsedNs, "الجلسة ما انقفلت صح")
        assertEquals("podcast", s.kind)
        val extra = org.json.JSONObject(s.extra)
        val ppl = extra.getJSONArray("people")
        assertEquals(1, ppl.length(), "توزيع الأشخاص غلط: ${s.extra}")
        ppl.getJSONObject(0).let { assertEquals("ليث|rec-cam|rec-mic", it.getString("n") + "|" + it.getString("c") + "|" + it.getString("m")) }
        for (id in listOf("rec-cam", "rec-mic")) {
            val dv = s.devices[id]!!
            assertTrue(dv.started && dv.stopped && dv.uploaded, "$id: started=${dv.started} stopped=${dv.stopped} uploaded=${dv.uploaded}")
            assertTrue(dv.samples.size >= 3, "$id: عيّنات الساعة قليلة (${dv.samples.size})")
        }
        // الملفات نفس الحجم بالزبط
        for ((d, files) in listOf(cam to listOf("audio.wav", "video.mp4", "meta.json"), mic to listOf("audio.wav", "meta.json"))) {
            for (f in files) {
                val src = java.io.File(java.io.File(d.dir, sid), f)
                val got = java.io.File(SessionStore.devDir(sid!!, d.id), f)
                assertTrue(got.exists(), "${d.id}/$f ما وصل")
                assertEquals(src.length(), got.length(), "${d.id}/$f الحجم مختلف")
                assertTrue(src.readBytes().contentEquals(got.readBytes()), "${d.id}/$f المحتوى مختلف")
            }
            assertTrue(!java.io.File(SessionStore.devDir(sid!!, d.id), "video.mp4.part").exists())
        }
        val pauses = org.json.JSONArray(java.io.File(SessionStore.dir(sid!!), "pauses.json").readText())
        assertEquals(1, pauses.length()); assertTrue(pauses.getJSONObject(0).has("b"))

        // المرحلة 5: ابعت الجلسة كاملة لجوال (أول ملف بينقطع بالنص ولازم يكمل من وين وقف)
        mic.cutFirstFetch = true
        assertTrue(Hub.offerTo("rec-mic", sid!!), "العرض ما انبعت")
        val t1 = System.currentTimeMillis()
        while (mic.received == null && System.currentTimeMillis() - t1 < 15_000) Thread.sleep(200)
        val recv = mic.received
        assertNotNull(recv, "الجلسة ما وصلت للجوال")
        val want = Hub.sessionFiles(sid)
        assertEquals("session.json", want.last().first)
        assertTrue(want.any { it.first == "rec-cam/video.mp4" } && want.any { it.first == "pauses.json" })
        for ((p, f) in want) {
            val g = java.io.File(recv, p)
            assertTrue(g.exists(), "$p ما وصل للجوال")
            assertTrue(f.readBytes().contentEquals(g.readBytes()), "$p المحتوى مختلف")
        }
        assertTrue(recv.walkTopDown().none { it.name.endsWith(".part") }, "ضل ملف .part")
        Thread.sleep(300)
        assertEquals(100, Hub.links["rec-mic"]!!.takePct)
        threads.forEach { it.join() }
        Hub.stop()
    }
}
