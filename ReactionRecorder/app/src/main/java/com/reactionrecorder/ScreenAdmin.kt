package com.reactionrecorder

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * إطفاء الشاشة فعليًا (مش تعتيم) من غرفة التحكم: DevicePolicyManager.lockNow.
 * بده إذن «مسؤول الجهاز» مرة وحدة (بس force-lock، ولا إشي ثاني).
 */
class ScreenAdmin : DeviceAdminReceiver()

object ScreenOff {
    private fun comp(ctx: Context) = ComponentName(ctx, ScreenAdmin::class.java)
    private fun dpm(ctx: Context) = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    fun active(ctx: Context): Boolean = try { dpm(ctx).isAdminActive(comp(ctx)) } catch (_: Throwable) { false }

    /** يطفّي الشاشة هلأ. إذا الإذن مش موجود بيفتح طلبه على الجوال ويرجع false */
    fun lock(ctx: Context): Boolean {
        if (active(ctx)) {
            return try { dpm(ctx).lockNow(); true } catch (_: Throwable) { false }
        }
        request(ctx)
        return false
    }

    /** يصحّي الشاشة من غرفة التحكم (بتضل على شاشة القفل إذا في رمز، وبعدين بتطفى لحالها حسب إعدادات الجوال) */
    @Suppress("DEPRECATION")
    fun wake(ctx: Context) {
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            pm.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP, "rr:wake").acquire(3000)
        } catch (_: Throwable) {}
    }

    /** الطلب لازم ينفتح من جوّا شاشة: سامسونج بيرفض ADD_DEVICE_ADMIN كمهمة جديدة من الخدمة */
    fun request(ctx: Context) {
        try {
            ctx.startActivity(Intent(ctx, ScreenAdminAsk::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {}
    }

    fun askIntent(ctx: Context): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, comp(ctx))
        .putExtra(
            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
            tx("عشان غرفة التحكم تقدر تطفّي شاشة الجوال وقت التسجيل (توفير بطارية). بس قفل الشاشة، ولا إشي ثاني.", "So the control room can turn this phone's screen off while recording (saves battery). Screen lock only, nothing else."),
        )
}

/** شاشة شفافة: بتفتح طلب الإذن من جوّاها (مش مهمة جديدة) وبتسكّر لما يخلص */
class ScreenAdminAsk : android.app.Activity() {
    override fun onCreate(b: android.os.Bundle?) {
        super.onCreate(b)
        if (b != null) return
        try { startActivityForResult(ScreenOff.askIntent(this), 1) } catch (_: Throwable) { finish() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        finish()
    }
}
