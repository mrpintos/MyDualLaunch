package com.example.duallaunch

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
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
        private const val TV_APP_NAME_ID = "com.android.quicksplitscreen:id/tv_app_name"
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

        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return
        }

        Log.i(TAG, "[ACCESSIBILITY_EVENT] TYPE_WINDOW_STATE_CHANGED: pkg=$pkgName, cls=$clsName, state=${session.state}")

        when (session.state) {
            AccSessionState.WAITING_RECENTS -> {
                if (pkgName == QUICKSTEP_PKG) {
                    Log.i(TAG, "[STEP_3A_TRIGGER] Recents window detected. Triggering processPhase3A...")
                    handler.postDelayed({
                        processPhase3A(session)
                    }, 150L)
                }
            }
            AccSessionState.WAITING_SPLIT_MENU -> {
                if (pkgName == QUICKSTEP_PKG) {
                    Log.i(TAG, "[STEP_3B_TRIGGER] Split menu window detected. Triggering processPhase3B...")
                    handler.postDelayed({
                        processPhase3B(session)
                    }, 150L)
                }
            }
            AccSessionState.WAITING_SECOND_APP -> {
                val rightPkg = session.rightTargetPkg.ifBlank { session.expectedPkg2 }
                Log.i(TAG, "[STEP_3C_TRIGGER] AppResolveInfoDialog drawer window detected! Searching for $rightPkg...")
                handler.postDelayed({
                    checkAndClickDialogRecyclerViewItem(rightPkg)
                }, 100L)
            }
            else -> {
                // IDLE
            }
        }
    }

    private fun processPhase3A(session: AccSession) {
        if (activeSession?.sessionId != session.sessionId) return
        if (session.state != AccSessionState.WAITING_RECENTS) return

        Log.i(TAG, "[STEP_3A] Searching for $IV_ICON_ID in $QUICKSTEP_PKG for expectedPkg1=${session.expectedPkg1}...")
        val rootNode = findQuickStepRootNode()
        var clicked = false

        if (rootNode != null) {
            val pkg1Short = session.expectedPkg1.substringAfterLast('.').lowercase()
            val pkg1Label = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(session.expectedPkg1, 0)).toString().lowercase()
            } catch (_: Exception) {
                pkg1Short
            }

            Log.i(TAG, "[STEP_3A] Search terms for App 1: short='$pkg1Short', label='$pkg1Label'")

            val iconNodes = rootNode.findAccessibilityNodeInfosByViewId(IV_ICON_ID)
            val nameNodes = rootNode.findAccessibilityNodeInfosByViewId(TV_TASK_NAME_ID)

            var targetIconNode: AccessibilityNodeInfo? = null

            if (!nameNodes.isNullOrEmpty()) {
                for (i in nameNodes.indices) {
                    val text = nameNodes[i].text?.toString()?.lowercase() ?: ""
                    Log.i(TAG, "[STEP_3A] Inspecting Recents card $i text: '$text'")
                    if (text.contains(pkg1Short) || text.contains(pkg1Label) || pkg1Label.contains(text)) {
                        if (i < iconNodes.size) {
                            targetIconNode = iconNodes[i]
                            Log.i(TAG, "[STEP_3A] Matched App 1 '$text' on Recents card $i!")
                            break
                        }
                    }
                }
            }

            if (targetIconNode == null && !iconNodes.isNullOrEmpty()) {
                targetIconNode = iconNodes.firstOrNull()
                Log.w(TAG, "[STEP_3A] Could not match card title; falling back to first Recents card icon")
            }

            if (targetIconNode != null && targetIconNode.isClickable) {
                clicked = targetIconNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (clicked) {
                    session.lastTriggerMethod = "NODE_CLICK_IV_ICON"
                    Log.i(TAG, "[STEP_3A] Successfully clicked $IV_ICON_ID via NODE_CLICK")
                }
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

        val startTime = SystemClock.elapsedRealtime()
        val pollTimeoutMs = 4000L

        val checkRunnable = object : Runnable {
            override fun run() {
                val currentSession = activeSession ?: lastSessionData ?: session
                val rightPkg = currentSession.rightTargetPkg.ifBlank { currentSession.expectedPkg2 }
                val elapsed = SystemClock.elapsedRealtime() - startTime

                val clickedInDrawer = checkAndClickDialogRecyclerViewItem(rightPkg)

                if (clickedInDrawer) {
                    Log.i(TAG, "[ACC_DRAWER_SUCCESS] Dynamically located and clicked $rightPkg in AppResolveInfoDialog after ${elapsed}ms!")
                } else if (elapsed < pollTimeoutMs) {
                    handler.postDelayed(this, 150L)
                } else {
                    Log.w(TAG, "[ACC_DRAWER_TIMED_OUT] $rightPkg not matched by text in drawer after ${elapsed}ms. Swiping up on drawer and retrying search...")
                    dispatchSwipeUpDrawer()
                    handler.postDelayed({
                        val retrySuccess = checkAndClickDialogRecyclerViewItem(rightPkg)
                        if (!retrySuccess) {
                            Log.w(TAG, "[ACC_DRAWER_FIRST_ITEM_FALLBACK] Clicking first item in right drawer as final fallback...")
                            clickFirstRightDrawerItem()
                        }
                    }, 500L)
                }
            }
        }

        deferredLaunchRunnable = checkRunnable
        handler.postDelayed(checkRunnable, 300L)
    }

    private fun findQuickStepRootNode(): AccessibilityNodeInfo? {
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

        val root = rootInActiveWindow
        if (root != null && root.packageName?.toString() == QUICKSTEP_PKG) {
            return root
        }
        return null
    }

    private fun checkAndClickDialogRecyclerViewItem(targetPkg: String): Boolean {
        val rootNode = findQuickStepRootNode()
        if (rootNode == null) {
            Log.d(TAG, "[ACC_DIALOG_CHECK] quickstep rootNode is null in all windows")
            return false
        }

        var clicked = false
        val targetShort = targetPkg.substringAfterLast('.').lowercase()

        val appLabel = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(targetPkg, 0)).toString().lowercase()
        } catch (_: Exception) {
            targetShort
        }

        Log.i(TAG, "[ACC_DIALOG_CHECK] QuickStep window found! Searching drawer for $targetPkg: short='$targetShort', label='$appLabel'")

        val nameNodes = rootNode.findAccessibilityNodeInfosByViewId(TV_APP_NAME_ID)

        if (!nameNodes.isNullOrEmpty()) {
            for (node in nameNodes) {
                val text = node.text?.toString()?.lowercase() ?: ""
                Log.d(TAG, "[ACC_DIALOG_ITEM] Inspecting drawer item tv_app_name: '$text'")

                if (text.isNotEmpty() && (text.contains(targetShort) || text.contains(appLabel) || appLabel.contains(text))) {
                    val parentContainer = node.parent
                    val bounds = Rect()
                    if (parentContainer != null) {
                        parentContainer.getBoundsInScreen(bounds)
                    } else {
                        node.getBoundsInScreen(bounds)
                    }

                    if (bounds.width() > 0 && bounds.height() > 0) {
                        val tapX = bounds.centerX().toFloat()
                        val tapY = bounds.centerY().toFloat()
                        Log.i(TAG, "[ACC_DIALOG_MATCH] MATCHED '$text' for $targetPkg! Center bounds: ($tapX, $tapY). Executing gesture tap...")
                        dispatchTap(tapX, tapY)
                        clicked = true
                        break
                    }
                }
            }
        }

        if (!clicked) {
            val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
            queue.add(rootNode)

            while (!queue.isEmpty()) {
                val node = queue.poll() ?: continue
                val textStr = node.text?.toString()?.lowercase() ?: ""
                val descStr = node.contentDescription?.toString()?.lowercase() ?: ""

                val textMatches = (textStr.isNotEmpty() && (textStr.contains(targetShort) || textStr.contains(appLabel) || appLabel.contains(textStr)))
                val descMatches = (descStr.isNotEmpty() && (descStr.contains(targetShort) || descStr.contains(appLabel) || appLabel.contains(descStr)))

                if (textMatches || descMatches) {
                    val bounds = Rect()
                    node.getBoundsInScreen(bounds)

                    if (bounds.left >= 800 && bounds.width() > 0 && bounds.height() > 0) {
                        val tapX = bounds.centerX().toFloat()
                        val tapY = bounds.centerY().toFloat()
                        Log.i(TAG, "[ACC_DIALOG_MATCH_FALLBACK] Matched '$textStr' for $targetPkg at ($tapX, $tapY). Executing gesture tap...")
                        dispatchTap(tapX, tapY)
                        clicked = true
                        break
                    }

                    if (node.isClickable) {
                        clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        Log.i(TAG, "[ACC_DIALOG_ITEM_CLICK] Clicked node for $targetPkg, result=$clicked")
                        if (clicked) break
                    } else {
                        var parent = node.parent
                        while (parent != null) {
                            if (parent.isClickable) {
                                clicked = parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                                Log.i(TAG, "[ACC_DIALOG_ITEM_CLICK] Clicked parent container for $targetPkg, result=$clicked")
                                if (clicked) break
                            }
                            parent = parent.parent
                        }
                        if (clicked) break
                    }
                }

                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { queue.add(it) }
                }
            }
        }

        if (!clicked) {
            Log.w(TAG, "[ACC_DIALOG_ITEM_CLICK] Could not locate text node for $targetPkg in AppResolveInfoDialog")
        }

        @Suppress("DEPRECATION")
        rootNode.recycle()
        return clicked
    }

    private fun clickFirstRightDrawerItem(): Boolean {
        val rootNode = findQuickStepRootNode() ?: return false
        val bounds = Rect()
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(rootNode)

        while (!queue.isEmpty()) {
            val node = queue.poll() ?: continue
            node.getBoundsInScreen(bounds)

            // Filter for items inside the right drawer (x >= 960)
            if (bounds.left >= 960 && bounds.width() > 50 && bounds.height() > 50) {
                val tapX = bounds.centerX().toFloat()
                val tapY = bounds.centerY().toFloat()
                Log.i(TAG, "[ACC_FIRST_RIGHT_ITEM] Clicking item in right drawer at bounds $bounds (center $tapX, $tapY)...")
                dispatchTap(tapX, tapY)
                @Suppress("DEPRECATION")
                rootNode.recycle()
                return true
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }

        @Suppress("DEPRECATION")
        rootNode.recycle()
        return false
    }

    private fun dispatchSwipeUpDrawer() {
        val path = Path().apply {
            moveTo(1440f, 550f)
            lineTo(1440f, 200f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 300)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                super.onCompleted(gestureDescription)
                Log.i(TAG, "[ACCESSIBILITY] Swipe up drawer gesture completed successfully")
            }
        }, null)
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
