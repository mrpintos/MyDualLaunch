package com.example.duallaunch

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent

class DualLaunchAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "DualLaunchDiag"

        @Volatile
        var instance: DualLaunchAccessibilityService? = null
            private set

        fun isServiceRunning(): Boolean = instance != null

        fun toggleSplitScreen(): Boolean {
            val s = instance
            if (s != null) {
                val ok = s.performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
                Log.i(TAG, "[ACCESSIBILITY] performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN) result=$ok")
                return ok
            }
            Log.w(TAG, "[ACCESSIBILITY] Service instance is null, cannot toggle split screen")
            return false
        }

        fun isAccessibilityEnabled(context: Context): Boolean {
            val expectedComponent = ComponentName(context, DualLaunchAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val stringSplitter = android.text.TextUtils.SimpleStringSplitter(':')
            stringSplitter.setString(enabledServices)

            while (stringSplitter.hasNext()) {
                val componentNameString = stringSplitter.next()
                val enabledComponent = ComponentName.unflattenFromString(componentNameString)
                if (enabledComponent != null && enabledComponent == expectedComponent) {
                    return true
                }
            }
            return false
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "[ACCESSIBILITY] DualLaunchAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkgName = event.packageName?.toString() ?: ""
            val clsName = event.className?.toString() ?: ""
            Log.d(TAG, "[ACCESSIBILITY_EVENT] TYPE_WINDOW_STATE_CHANGED: pkg=$pkgName, cls=$clsName")
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "[ACCESSIBILITY] Service interrupted")
    }

    override fun onDestroy() {
        if (instance == this) {
            instance = null
        }
        Log.i(TAG, "[ACCESSIBILITY] DualLaunchAccessibilityService destroyed")
        super.onDestroy()
    }
}
