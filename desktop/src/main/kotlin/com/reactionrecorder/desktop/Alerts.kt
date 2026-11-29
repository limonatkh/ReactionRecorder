package com.reactionrecorder.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** تنبيه: نص بالعربي، وهل هو خطير (أحمر) ولا تحذير (أصفر) */
data class Alert(val key: String, val text: String, val bad: Boolean)

object Alerts {
    private val seen = HashSet<String>()

    /** كل التنبيهات هلأ. وقت التسجيل في تنبيهات أكثر (سكوت، تشويش، الكمرة وقفت) */
    fun compute(): List<Alert> {
        val out = ArrayList<Alert>()
        val now = System.currentTimeMillis()
        val rec = Hub.activeSession != null
        val inSession = Hub.activeSession?.let { SessionStore.load(it)?.devices?.keys } ?: emptySet()
        for (l in Hub.links.values) {
            val n = l.name
            if (!l.connected) {
                if (l.id in inSession) out += Alert("off-${l.id}", "$n انقطع — بيضل يسجّل عنده وبيبعت ملفاته لما يرجع", true)
                continue
            }
            if (l.battery in 0..10) out += Alert("bat-${l.id}", "بطارية $n خلصانة (${l.battery}%) — وصّله عالشاحن", true)
            else if (l.battery in 11..20) out += Alert("bat-${l.id}", "بطارية $n ضعيفة (${l.battery}%)", false)
            when {
                l.temp >= 3 -> out += Alert("hot-${l.id}", "$n سخن كثير — ممكن يوقف أو يبطّئ الكمرة", true)
                l.temp == 2 -> out += Alert("hot-${l.id}", "$n عم يسخن", false)
            }
            if (l.freeMb >= 0) {
                val hours = hoursLeft(l)
                if (hours < 0.25) out += Alert("disk-${l.id}", "مساحة $n رح تخلص — بتكفي أقل من ربع ساعة", true)
                else if (hours < 1) out += Alert("disk-${l.id}", "مساحة $n قليلة — بتكفي حوالي ${(hours * 60).toInt()} دقيقة", false)
            }
            if (l.rssi != 0 && l.rssi < -78) out += Alert("wifi-${l.id}", "الواي فاي عند $n ضعيف (${l.rssi}) — قرّبه من الراوتر", false)
            if (l.recording) {
                if (l.camOk == false) out += Alert("cam-${l.id}", "كمرة $n وقفت تصوّر! (الصوت لسا شغّال)", true)
                // ناقص أكثر من 4 ثواني ورا بعض: الجوال عم يضيّع صور (سخونة، ضغط، أو الشاشة مطفية)
                if (l.camOk != false && l.fpsLowSince > 0 && now - l.fpsLowSince > 4_000)
                    out += Alert("fps-${l.id}", "كمرة $n عم تضيّع صور: ${l.fpsOut.toInt()} إطار بالثانية بدل ${l.fpsWant}", l.fpsOut < l.fpsWant * 0.5)
                if (now - l.loudAt > 30_000) out += Alert("mute-${l.id}", "مايك $n ساكت من ${(now - l.loudAt) / 1000} ثانية", false)
                if (now - l.clipAt < 3_000) out += Alert("clip-${l.id}", "صوت $n عالي لدرجة التشويش — بعّد المايك أو نزّل التكبير", true)
            }
        }
        if (rec) for (m in LocalMics.mics.values) if (m.rec != null) {
            if (now - m.loudAt > 30_000) out += Alert("mute-${m.id}", "مايك ${m.name} ساكت من ${(now - m.loudAt) / 1000} ثانية", false)
            if (now - m.clipAt < 3_000) out += Alert("clip-${m.id}", "صوت ${m.name} عالي لدرجة التشويش", true)
        }
        if (Hub.links.values.count { it.connected } > 10) out += Alert("many", "في أكثر من 10 أجهزة — هوتسبوت الجوال ما بيتحمّل، استعمل راوتر", false)
        // صوت تنبيه بس لما يطلع تنبيه خطير جديد
        val keys = out.map { it.key }.toSet()
        if (out.any { it.bad && it.key !in seen }) try { java.awt.Toolkit.getDefaultToolkit().beep() } catch (_: Throwable) {}
        synchronized(seen) { seen.clear(); seen.addAll(keys) }
        return out
    }

    /** نفس حساب storageText: كم ساعة تسجيل بتكفي */
    fun hoursLeft(l: Hub.Link): Double {
        val audioMbH = 44100.0 * 2 * 3600 / 1_048_576
        val videoBr = when (l.quality) { 480 -> 2_500_000; 1080 -> 12_000_000; else -> 5_000_000 }
        val mbH = audioMbH + if (l.role == "both") videoBr / 8.0 * 3600 / 1_048_576 else 0.0
        return l.freeMb / mbH
    }
}

@Composable
fun AlertsBar(alerts: List<Alert>) {
    if (alerts.isEmpty()) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text("تنبيهات", color = if (alerts.any { it.bad }) Red else Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        for (a in alerts.sortedBy { !it.bad }) Text("• " + a.text, color = if (a.bad) Red else Accent, fontSize = 13.sp)
    }
}
