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

    fun request(ctx: Context) {
        try {
            val i = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, comp(ctx))
                .putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    tx("عشان غرفة التحكم تقدر تطفّي شاشة الجوال وقت التسجيل (توفير بطارية). بس قفل الشاشة، ولا إشي ثاني.", "So the control room can turn this phone's screen off while recording (saves battery). Screen lock only, nothing else."),
                )
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (_: Throwable) {}
    }
}
