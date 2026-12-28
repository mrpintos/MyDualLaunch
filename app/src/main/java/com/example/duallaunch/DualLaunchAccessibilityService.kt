package com.example.duallaunch

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

enum class AccSessionState {
    IDLE,
    WAITING_RECENTS,
    WAITING_SPLIT_MENU,
    WAITING_SECOND_APP
}

data class AccSession(
    val sessionId: Long,
    val expectedPkg1: String,
    val expectedPkg2: String,
    val startElapsedMs: Long,
    var state: AccSessionState = AccSessionState.WAITING_RECENTS,
    var lastTriggerMethod: String = "-",
    var detectedTaskName: String = "-",
    var leftPinnedPkg: String = "",
    var rightTargetPkg: String = ""
)

class DualLaunchAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "DualLaunchDiag"
        private const val QUICKSTEP_PKG = "com.android.quicksplitscreen"
        private const val IV_ICON_ID = "com.android.quicksplitscreen:id/iv_icon"
        private const val LY_SPLIT_SCREEN_ID = "com.android.quicksplitscreen:id/ly_split_screen"
        private const val TV_TASK_NAME_ID = "com.android.quicksplitscreen:id/tv_task_name"
        private const val TTL_TIMEOUT_MS = 8000L

        @Volatile
        var instance: DualLaunchAccessibilityService? = null
            private set

        @Volatile
        var activeSession: AccSession? = null
            private set

        @Volatile
        var lastSessionData: AccSession? = null
            private set

        fun isServiceRunning(): Boolean = instance != null

        fun startSplitSession(pkg1: String, pkg2: String): Long {
            val s = instance
            val now = SystemClock.elapsedRealtime()
            val newSession = AccSession(
                sessionId = now,
                expectedPkg1 = pkg1,
                expectedPkg2 = pkg2,
                startElapsedMs = now,
                leftPinnedPkg = pkg1,
                rightTargetPkg = pkg2
            )
            activeSession = newSession
            lastSessionData = newSession
            Log.i(TAG, "[ACC_SESSION] Started session $now for pkg1=$pkg1, pkg2=$pkg2")

            s?.handler?.postDelayed({
                synchronized(DualLaunchAccessibilityService::class.java) {
                    if (activeSession?.sessionId == now) {
                        Log.w(TAG, "[ACC_SESSION] Session $now timed out (TTL). Resetting state to IDLE.")
                        activeSession?.state = AccSessionState.IDLE
                    }
                }
            }, TTL_TIMEOUT_MS)

            return now
        }

        fun getSessionResult(): String {
            val session = activeSession ?: lastSessionData ?: return "SESSION_NONE"
            return "state=${session.state}, method=${session.lastTriggerMethod}, taskName=${session.detectedTaskName}, left=${session.leftPinnedPkg}, right=${session.rightTargetPkg}"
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

    private val handler = Handler(Looper.getMainLooper())
    private var deferredLaunchRunnable: Runnable? = null
    private var phase3BRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "[ACCESSIBILITY] DualLaunchAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val session = activeSession ?: return
        if (event == null) return

        val now = SystemClock.elapsedRealtime()
        if (now - session.startElapsedMs > TTL_TIMEOUT_MS) {
            Log.w(TAG, "[ACC_SESSION] Session ${session.sessionId} expired during event. Resetting state.")
            session.state = AccSessionState.IDLE
            return
        }

        val pkgName = event.packageName?.toString() ?: ""
        val clsName = event.className?.toString() ?: ""

        if (pkgName != QUICKSTEP_PKG) {
            return
        }

        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return
        }

        Log.i(TAG, "[ACCESSIBILITY_EVENT] TYPE_WINDOW_STATE_CHANGED: pkg=$pkgName, cls=$clsName, state=${session.state}")

        when (session.state) {
            AccSessionState.WAITING_RECENTS -> {
                Log.i(TAG, "[STEP_3A_TRIGGER] Recents window detected. Triggering processPhase3A...")
                handler.postDelayed({
                    processPhase3A(session)
                }, 150L)
            }
            AccSessionState.WAITING_SPLIT_MENU -> {
                Log.i(TAG, "[STEP_3B_TRIGGER] Split menu window detected. Triggering processPhase3B...")
                handler.postDelayed({
                    processPhase3B(session)
                }, 150L)
            }
            else -> {
                // IDLE or WAITING_SECOND_APP: ignore
            }
        }
    }

    private fun processPhase3A(session: AccSession) {
        if (activeSession?.sessionId != session.sessionId) return
        if (session.state != AccSessionState.WAITING_RECENTS) return

        Log.i(TAG, "[STEP_3A] Searching for $IV_ICON_ID in $QUICKSTEP_PKG...")
        val rootNode = findQuickStepRootNode()
        var clicked = false

        if (rootNode != null) {
            val nodes = rootNode.findAccessibilityNodeInfosByViewId(IV_ICON_ID)
            if (!nodes.isNullOrEmpty()) {
                for (node in nodes) {
                    if (node.isClickable) {
                        clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        if (clicked) {
                            session.lastTriggerMethod = "NODE_CLICK_IV_ICON"
                            Log.i(TAG, "[STEP_3A] Successfully clicked $IV_ICON_ID via NODE_CLICK")
                            break
                        }
                    }
                }
            } else {
                Log.w(TAG, "[STEP_3A] Node $IV_ICON_ID not found in active window root")
            }
            @Suppress("DEPRECATION")
            rootNode.recycle()
        }

        if (!clicked) {
            Log.i(TAG, "[STEP_3A] Fallback: Executing tap gesture at center (960, 184)")
            session.lastTriggerMethod = "GESTURE_FALLBACK_IV_ICON"
            dispatchTap(960f, 184f)
            clicked = true
        }

        if (clicked) {
            session.state = AccSessionState.WAITING_SPLIT_MENU
            Log.i(TAG, "[STEP_3A] Transitioned state -> WAITING_SPLIT_MENU")

            phase3BRunnable?.let { handler.removeCallbacks(it) }
            val run3B = Runnable {
                processPhase3B(session)
            }
            phase3BRunnable = run3B
            handler.postDelayed(run3B, 300L)
        }
    }

    private fun processPhase3B(session: AccSession) {
        if (activeSession?.sessionId != session.sessionId) return
        if (session.state != AccSessionState.WAITING_SPLIT_MENU) return

        Log.i(TAG, "[STEP_3B] Searching for split menu node $LY_SPLIT_SCREEN_ID in $QUICKSTEP_PKG...")
        val rootNode = findQuickStepRootNode()
        var clicked = false

        if (rootNode != null) {
            val nameNodes = rootNode.findAccessibilityNodeInfosByViewId(TV_TASK_NAME_ID)
            if (!nameNodes.isNullOrEmpty()) {
                val taskText = nameNodes.firstOrNull()?.text?.toString() ?: ""
                session.detectedTaskName = taskText
                Log.i(TAG, "[STEP_3B] Found tv_task_name text: '$taskText'")

                if (taskText.isNotEmpty() && taskText.contains(session.expectedPkg2, ignoreCase = true) && !taskText.contains(session.expectedPkg1, ignoreCase = true)) {
                    session.leftPinnedPkg = session.expectedPkg2
                    session.rightTargetPkg = session.expectedPkg1
                    Log.i(TAG, "[STEP_3B_SWAP] tv_task_name matched expectedPkg2 ('${session.expectedPkg2}'). Pinned left=$session.expectedPkg2, rightTarget=$session.expectedPkg1")
                } else if (taskText.isNotEmpty() && !taskText.contains(session.expectedPkg1, ignoreCase = true)) {
                    Log.w(TAG, "[STEP_3B_WARN] tv_task_name '$taskText' differs from expected '${session.expectedPkg1}'")
                }
            }

            val splitNodes = rootNode.findAccessibilityNodeInfosByViewId(LY_SPLIT_SCREEN_ID)
            if (!splitNodes.isNullOrEmpty()) {
                for (node in splitNodes) {
                    if (node.isClickable) {
                        clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        if (clicked) {
                            session.lastTriggerMethod = "${session.lastTriggerMethod} -> NODE_CLICK_LY_SPLIT_SCREEN"
                            Log.i(TAG, "[STEP_3B] Successfully clicked $LY_SPLIT_SCREEN_ID via NODE_CLICK")
                            break
                        }
                    }
                }
            } else {
                Log.w(TAG, "[STEP_3B] Node $LY_SPLIT_SCREEN_ID not found in split menu root")
            }
            @Suppress("DEPRECATION")
            rootNode.recycle()
        }

        if (!clicked) {
            Log.i(TAG, "[STEP_3B] Fallback: Executing tap gesture at center of ly_split_screen (960, 513)")
            session.lastTriggerMethod = "${session.lastTriggerMethod} -> GESTURE_FALLBACK_LY_SPLIT_SCREEN"
            dispatchTap(960f, 513f)
            clicked = true
        }

        if (clicked) {
            session.state = AccSessionState.WAITING_SECOND_APP
            Log.i(TAG, "[STEP_3B] Transitioned state -> WAITING_SECOND_APP. ROM pinned left='${session.leftPinnedPkg}' and opened drawer for right='${session.rightTargetPkg}'")

            scheduleDeferredSecondAppLaunch(session)
        }
    }

    private fun scheduleDeferredSecondAppLaunch(session: AccSession) {
        deferredLaunchRunnable?.let { handler.removeCallbacks(it) }

        val runnable = Runnable {
            val currentSession = activeSession ?: lastSessionData ?: session
            val rightPkg = currentSession.rightTargetPkg.ifBlank { currentSession.expectedPkg2 }

            Log.i(TAG, "[ACC_DRAWER_TAP] WindowManagerShell transition complete. Executing drawer tap at center (1440, 360) for $rightPkg...")
            dispatchTap(1440f, 360f)
        }

        deferredLaunchRunnable = runnable
        handler.postDelayed(runnable, 1000L)
    }

    private fun findQuickStepRootNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow
        if (root != null && root.packageName?.toString() == QUICKSTEP_PKG) {
            return root
        }

        try {
            val allWindows = windows
            if (!allWindows.isNullOrEmpty()) {
                for (w in allWindows) {
                    val wRoot = w.root ?: continue
                    val pkg = wRoot.packageName?.toString() ?: ""
                    if (pkg == QUICKSTEP_PKG) {
                        return wRoot
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error querying windows: ${e.message}")
        }

        return root
    }

    private fun dispatchTap(x: Float, y: Float) {
        val path = Path().apply {
            moveTo(x, y)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 80)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                super.onCompleted(gestureDescription)
                Log.i(TAG, "[ACCESSIBILITY] Tap gesture at ($x, $y) completed successfully")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                super.onCancelled(gestureDescription)
                Log.w(TAG, "[ACCESSIBILITY] Tap gesture at ($x, $y) cancelled")
            }
        }, null)
    }

    override fun onInterrupt() {
        Log.w(TAG, "[ACCESSIBILITY] Service interrupted")
    }

    override fun onDestroy() {
        deferredLaunchRunnable?.let { handler.removeCallbacks(it) }
        phase3BRunnable?.let { handler.removeCallbacks(it) }
        if (instance == this) {
            instance = null
        }
        Log.i(TAG, "[ACCESSIBILITY] DualLaunchAccessibilityService destroyed")
        super.onDestroy()
    }
}
