package com.shiftlens.service

import android.content.ComponentName
import android.content.Context
import android.provider.Settings

object AccessibilityStatus {
    /** Whether the user has switched the ShiftLens accessibility service on in system settings. */
    fun isEnabled(context: Context): Boolean {
        if (ShiftLensAccessibilityService.running) return true
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val me = ComponentName(context, ShiftLensAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }
}
