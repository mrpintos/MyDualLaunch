package com.example.duallaunch

import android.app.Activity
import android.app.ActivityOptions
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.widget.Toast

enum class SplitState {
    IDLE,
    LAUNCHING_APP1,
    SPLITTING,
    COOLDOWN,
    ERROR
}

object SplitStateGuard {
    @Volatile
    var currentState: SplitState = SplitState.IDLE
        private set

    private var lastStateChangeMs: Long = 0L

    @Synchronized
    fun tryAcquireLaunch(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (currentState != SplitState.IDLE) {
            if (now - lastStateChangeMs > 8000L) {
                Log.w("DualLaunchDiag", "[GUARD] Forcing reset from stale state $currentState")
                currentState = SplitState.IDLE
            } else {
                return false
            }
        }
        currentState = SplitState.LAUNCHING_APP1
        lastStateChangeMs = now
        return true
    }

    @Synchronized
    fun transitionTo(newState: SplitState) {
        lastStateChangeMs = SystemClock.elapsedRealtime()
        Log.i("DualLaunchDiag", "[STATE] $currentState -> $newState")
        currentState = newState
    }

    @Synchronized
    fun releaseWithCooldown(handler: Handler, cooldownMs: Long = 1000L) {
        transitionTo(SplitState.COOLDOWN)
        handler.postDelayed({
            synchronized(this) {
                if (currentState == SplitState.COOLDOWN) {
                    currentState = SplitState.IDLE
                    lastStateChangeMs = SystemClock.elapsedRealtime()
                    Log.i("DualLaunchDiag", "[STATE] COOLDOWN -> IDLE")
                }
            }
        }, cooldownMs)
    }
}

class SplitLaunchActivity : Activity() {

    companion object {
        private const val TAG = "DualLaunchDiag"
        private const val POLL_INTERVAL_MS = 50L
        private const val USAGE_TIMEOUT_MS = 4500L
        private const val DEFAULT_APP1_MARGIN_MS = 300L
        private const val MAX_ACC_SPLIT_WAIT_MS = 3000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var pollRunnable: Runnable? = null
    private var secondLaunchRunnable: Runnable? = null
    private var splitActionRunnable: Runnable? = null
    private var postObserveRunnable: Runnable? = null

    private var hasFinished = false

    @Synchronized
    private fun safeFinish() {
        if (hasFinished || isFinishing) return
        hasFinished = true
        Log.i(TAG, "[FINISH_ACTIVITY] Executing safeFinish()")
        finish()
    }

    private data class RecordedEvent(
        val elapsedMs: Long,
        val pkgShort: String,
        val eventName: String,
        val className: String
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Debounce / StateGuard check to block concurrent executions
        if (!SplitStateGuard.tryAcquireLaunch()) {
            val blockedState = SplitStateGuard.currentState
            Log.w(TAG, "[ABORT] Concurrent execution blocked by StateGuard (state=$blockedState)")
            val prefs = getSharedPreferences("dual_launch_prefs", MODE_PRIVATE)
            prefs.edit().putString(
                "last_diag_summary",
                "[ABORT] Ejecución concurrente bloqueada por StateGuard (estado=$blockedState)"
            ).apply()
            Toast.makeText(this, "Ejecución concurrente bloqueada por seguridad", Toast.LENGTH_SHORT).show()
            safeFinish()
            return
        }

        val prefs = getSharedPreferences("dual_launch_prefs", MODE_PRIVATE)
        val slotNum = detectSlotNumber()

        val pkg1: String?
        val pkg2: String?
        val sourceLabel: String

        if (slotNum != null) {
            pkg1 = prefs.getString("slot_${slotNum}_pkg1", null)
            pkg2 = prefs.getString("slot_${slotNum}_pkg2", null)
            sourceLabel = "Slot $slotNum"
            if (pkg1.isNullOrBlank() || pkg2.isNullOrBlank()) {
                Toast.makeText(
                    this,
                    "Slot $slotNum sin configurar. Abre Dual Launch MVP para vincular apps.",
                    Toast.LENGTH_LONG
                ).show()
                SplitStateGuard.transitionTo(SplitState.ERROR)
                SplitStateGuard.releaseWithCooldown(handler, 500L)
                safeFinish()
                return
            }
        } else {
            pkg1 = intent.getStringExtra("pkg1") ?: prefs.getString("pkg1", null)
            pkg2 = intent.getStringExtra("pkg2") ?: prefs.getString("pkg2", null)
            sourceLabel = if (intent.hasExtra("pkg1")) "Directo/Shortcut" else "Prefs"
        }

        val useAccessibility = prefs.getBoolean("use_accessibility", false)
        val canUseAccessibility = useAccessibility && DualLaunchAccessibilityService.isServiceRunning()

        val useAdjacent = prefs.getBoolean("use_adjacent", true)
        val useMultipleTask = prefs.getBoolean("use_multiple_task", false)
        val useBounds = prefs.getBoolean("use_bounds", true)
        val verticalSplit = prefs.getBoolean("vertical_split", false)
        val useNewTask = prefs.getBoolean("use_new_task", true)
        val runDiag = prefs.getBoolean("run_diag", true)
        val trySplitAction = prefs.getBoolean("try_split_action", false)
        val useWindowingMode = prefs.getBoolean("use_windowing_mode", false)
        val useConfigChange = prefs.getBoolean("use_config_change", false)
        val useUsageStats = prefs.getBoolean("use_usage_stats", true)
        val delayMs = prefs.getLong("delay_ms", DEFAULT_APP1_MARGIN_MS).coerceIn(0L, 2000L)

        val multiWindowBefore = isInMultiWindowMode

        val modeLabel = if (useUsageStats) {
            val evLabel = if (useConfigChange) "CONFIG" else "FG"
            "USAGE_$evLabel+${delayMs}ms"
        } else {
            "FIXED_${delayMs}ms"
        }
        val configLine = "Cfg [$sourceLabel]: mode=$modeLabel | multiWinBefore=$multiWindowBefore | " +
                "ACCESSIBILITY=${onOff(canUseAccessibility)} | ADJ=${onOff(useAdjacent)} | " +
                "WIN_MODE=${onOff(useWindowingMode)} | MULT=${onOff(useMultipleTask)} | " +
                "BOUNDS=${onOff(useBounds)} | VERT=${onOff(verticalSplit)} | NEWTASK=${onOff(useNewTask)} | " +
                "SPLIT_INTENT=${onOff(trySplitAction)}"

        Log.i(TAG, "[START] pkg1=$pkg1, pkg2=$pkg2, source=$sourceLabel, multiWindowBefore=$multiWindowBefore, delayMs=$delayMs, accessibility=$canUseAccessibility")

        val diagResult = if (runDiag) {
            dumpFirmwareSplitCandidates()
        } else {
            "Diagnóstico de intents: desactivado"
        }

        val launchStartWallMs = System.currentTimeMillis()
        val launchStartElapsedMs = SystemClock.elapsedRealtime()

        val app1Ok = if (!pkg1.isNullOrBlank()) {
            launchApp(
                packageName = pkg1,
                isSecond = false,
                useAdjacent = false,
                useMultipleTask = useMultipleTask,
                useBounds = useBounds,
                verticalSplit = verticalSplit,
                useNewTask = useNewTask,
                useWindowingMode = useWindowingMode
            )
        } else {
            false
        }

        if (pkg2.isNullOrBlank()) {
            Log.i(TAG, "[FINISH] Single app launch. pkg1=$pkg1, app1Ok=$app1Ok")
            saveSummary(
                prefs = prefs,
                configLine = configLine,
                appsLine = "Apps: ${pkg1 ?: "-"} ($app1Ok) -> (sin app2)",
                triggerInfo = "Sin 2ª app",
                pkg1EventsLog = "Eventos pkg1: ninguno",
                postEventsLog = "Eventos post: ninguno",
                splitIntentResult = "No solicitado",
                diagResult = diagResult
            )
            SplitStateGuard.releaseWithCooldown(handler, 500L)
            safeFinish()
            return
        }

        val canUseUsageStats = useUsageStats && !pkg1.isNullOrBlank() && hasUsageStatsPermission()
        if (useUsageStats && !canUseUsageStats) {
            Log.w(TAG, "UsageStats requested but permission not granted; falling back to delay=${delayMs}ms")
        }

        if (canUseUsageStats) {
            waitForForegroundThenLaunchSecond(
                prefs = prefs,
                configLine = configLine,
                pkg1 = pkg1!!,
                pkg2 = pkg2,
                app1Ok = app1Ok,
                launchStartWallMs = launchStartWallMs,
                launchStartElapsedMs = launchStartElapsedMs,
                extraDelayMs = delayMs,
                useAdjacent = useAdjacent,
                useMultipleTask = useMultipleTask,
                useBounds = useBounds,
                verticalSplit = verticalSplit,
                useNewTask = useNewTask,
                useWindowingMode = useWindowingMode,
                useConfigChange = useConfigChange,
                trySplitAction = trySplitAction,
                canUseAccessibility = canUseAccessibility,
                diagResult = diagResult
            )
        } else {
            val permNote = if (useUsageStats) " (sin permiso UsageStats)" else ""
            scheduleSecondApp(
                prefs = prefs,
                configLine = configLine,
                pkg1 = pkg1,
                pkg2 = pkg2,
                app1Ok = app1Ok,
                launchStartWallMs = launchStartWallMs,
                launchStartElapsedMs = launchStartElapsedMs,
                waitMs = delayMs,
                triggerInfo = "Delay fijo ${delayMs}ms$permNote",
                pkg1EventsLog = "Eventos pkg1: modo delay fijo",
                useAdjacent = useAdjacent,
                useMultipleTask = useMultipleTask,
                useBounds = useBounds,
                verticalSplit = verticalSplit,
                useNewTask = useNewTask,
                useWindowingMode = useWindowingMode,
                trySplitAction = trySplitAction,
                canUseAccessibility = canUseAccessibility,
                diagResult = diagResult
            )
        }
    }

    private fun detectSlotNumber(): Int? {
        val className = intent.component?.className ?: return null
        return when {
            className.endsWith(".SplitSlot1Activity") -> 1
            className.endsWith(".SplitSlot2Activity") -> 2
            className.endsWith(".SplitSlot3Activity") -> 3
            className.endsWith(".SplitSlot4Activity") -> 4
            else -> null
        }
    }

    private fun waitForForegroundThenLaunchSecond(
        prefs: SharedPreferences,
        configLine: String,
        pkg1: String,
        pkg2: String,
        app1Ok: Boolean,
        launchStartWallMs: Long,
        launchStartElapsedMs: Long,
        extraDelayMs: Long,
        useAdjacent: Boolean,
        useMultipleTask: Boolean,
        useBounds: Boolean,
        verticalSplit: Boolean,
        useNewTask: Boolean,
        useWindowingMode: Boolean,
        useConfigChange: Boolean,
        trySplitAction: Boolean,
        canUseAccessibility: Boolean,
        diagResult: String
    ) {
        val usageStatsManager = getSystemService(USAGE_STATS_SERVICE) as? UsageStatsManager
        val collectedPkg1Events = mutableListOf<RecordedEvent>()
        val seenKeys = mutableSetOf<String>()
        var triggered = false
        var firstDetectedMs: Long? = null
        var firstDetectedClass = "-"

        val targetEvName = if (useConfigChange) "CONFIG_CHANGE" else "MOVE_TO_FOREGROUND"

        val checkRunnable = object : Runnable {
            override fun run() {
                if (triggered || isFinishing || hasFinished) return

                val nowWall = System.currentTimeMillis()
                val nowElapsed = SystemClock.elapsedRealtime()
                val elapsedSinceLaunch = nowElapsed - launchStartElapsedMs

                if (usageStatsManager != null) {
                    val newEvents = pollEventsForPackages(
                        usm = usageStatsManager,
                        targetPkgs = setOf(pkg1),
                        sinceWallMs = launchStartWallMs - 300L,
                        endWallMs = nowWall,
                        launchStartWallMs = launchStartWallMs,
                        launchStartElapsedMs = launchStartElapsedMs,
                        seenKeys = seenKeys
                    )
                    for (ev in newEvents) {
                        collectedPkg1Events.add(ev)
                        Log.d(
                            TAG,
                            "pkg1 event @${ev.elapsedMs}ms: ${ev.eventName} (${ev.className})"
                        )
                        if (firstDetectedMs == null && ev.eventName == targetEvName) {
                            firstDetectedMs = ev.elapsedMs
                            firstDetectedClass = ev.className
                        }
                    }
                }

                val detected = firstDetectedMs != null
                if (detected || elapsedSinceLaunch >= USAGE_TIMEOUT_MS) {
                    triggered = true
                    SplitStateGuard.transitionTo(SplitState.SPLITTING)
                    val reason = if (detected) {
                        "$targetEvName [$firstDetectedClass] en ${firstDetectedMs}ms + ${extraDelayMs}ms margin"
                    } else {
                        "TIMEOUT (${elapsedSinceLaunch}ms) + ${extraDelayMs}ms margin"
                    }
                    Log.i(TAG, "[WAIT_COMPLETE] $reason. Transitioning to SPLITTING")

                    val pkg1EventsSummary = formatEventsLog("Eventos pkg1", collectedPkg1Events)
                    scheduleSecondApp(
                        prefs = prefs,
                        configLine = configLine,
                        pkg1 = pkg1,
                        pkg2 = pkg2,
                        app1Ok = app1Ok,
                        launchStartWallMs = launchStartWallMs,
                        launchStartElapsedMs = launchStartElapsedMs,
                        waitMs = extraDelayMs,
                        triggerInfo = reason,
                        pkg1EventsLog = pkg1EventsSummary,
                        useAdjacent = useAdjacent,
                        useMultipleTask = useMultipleTask,
                        useBounds = useBounds,
                        verticalSplit = verticalSplit,
                        useNewTask = useNewTask,
                        useWindowingMode = useWindowingMode,
                        trySplitAction = trySplitAction,
                        canUseAccessibility = canUseAccessibility,
                        diagResult = diagResult
                    )
                } else {
                    handler.postDelayed(this, POLL_INTERVAL_MS)
                }
            }
        }

        pollRunnable = checkRunnable
        handler.postDelayed(checkRunnable, POLL_INTERVAL_MS)
    }

    private fun pollEventsForPackages(
        usm: UsageStatsManager,
        targetPkgs: Set<String>,
        sinceWallMs: Long,
        endWallMs: Long,
        launchStartWallMs: Long,
        launchStartElapsedMs: Long,
        seenKeys: MutableSet<String>
    ): List<RecordedEvent> {
        val events = usm.queryEvents(sinceWallMs, endWallMs) ?: return emptyList()
        val event = UsageEvents.Event()
        val result = mutableListOf<RecordedEvent>()

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            if (pkg !in targetPkgs) continue

            val cls = shortenClassName(pkg, event.className)
            val evName = eventTypeName(event.eventType)
            val relElapsed = (launchStartElapsedMs + (event.timeStamp - launchStartWallMs))
                .coerceAtLeast(0L) - launchStartElapsedMs
            val safeElapsed = relElapsed.coerceAtLeast(0L)

            val dedupKey = "${event.timeStamp}|${event.eventType}|$pkg|${event.className ?: ""}"
            if (seenKeys.add(dedupKey)) {
                result.add(RecordedEvent(safeElapsed, pkg.substringAfterLast('.'), evName, cls))
            }
        }
        return result.sortedBy { it.elapsedMs }
    }

    private fun formatEventsLog(prefix: String, events: List<RecordedEvent>): String {
        if (events.isEmpty()) return "$prefix: ninguno capturado"
        val items = events.takeLast(8).joinToString(" | ") {
            "[${it.pkgShort}] ${it.eventName}(${it.className})@${it.elapsedMs}ms"
        }
        return "$prefix: $items"
    }

    private fun shortenClassName(pkg: String, rawClass: String?): String {
        if (rawClass.isNullOrBlank()) return "-"
        return if (rawClass.startsWith("$pkg.")) {
            rawClass.removePrefix("$pkg.")
        } else {
            rawClass.substringAfterLast('.')
        }
    }

    private fun eventTypeName(type: Int): String {
        return when (type) {
            UsageEvents.Event.MOVE_TO_FOREGROUND -> "MOVE_TO_FOREGROUND"
            UsageEvents.Event.MOVE_TO_BACKGROUND -> "MOVE_TO_BACKGROUND"
            UsageEvents.Event.ACTIVITY_PAUSED -> "ACTIVITY_PAUSED"
            UsageEvents.Event.ACTIVITY_STOPPED -> "ACTIVITY_STOPPED"
            UsageEvents.Event.USER_INTERACTION -> "USER_INTERACTION"
            UsageEvents.Event.CONFIGURATION_CHANGE -> "CONFIG_CHANGE"
            UsageEvents.Event.KEYGUARD_SHOWN -> "KEYGUARD_SHOWN"
            UsageEvents.Event.KEYGUARD_HIDDEN -> "KEYGUARD_HIDDEN"
            else -> "TYPE_$type"
        }
    }

    private fun scheduleSecondApp(
        prefs: SharedPreferences,
        configLine: String,
        pkg1: String?,
        pkg2: String,
        app1Ok: Boolean,
        launchStartWallMs: Long,
        launchStartElapsedMs: Long,
        waitMs: Long,
        triggerInfo: String,
        pkg1EventsLog: String,
        useAdjacent: Boolean,
        useMultipleTask: Boolean,
        useBounds: Boolean,
        verticalSplit: Boolean,
        useNewTask: Boolean,
        useWindowingMode: Boolean,
        trySplitAction: Boolean,
        canUseAccessibility: Boolean,
        diagResult: String
    ) {
        var splitIntentResult = "No solicitado"

        if (trySplitAction && waitMs >= 100L) {
            val splitRun = Runnable {
                splitIntentResult = tryTriggerSplitIntent()
            }
            splitActionRunnable = splitRun
            handler.postDelayed(splitRun, waitMs / 2)
        } else if (trySplitAction) {
            splitIntentResult = tryTriggerSplitIntent()
        }

        val launchSecondRun = Runnable {
            if (isFinishing || hasFinished) return@Runnable

            val multiWindowMid = isInMultiWindowMode
            Log.i(TAG, "[SPLIT] Launching pkg2=$pkg2 with FLAG_ACTIVITY_LAUNCH_ADJACENT. multiWindowMid=$multiWindowMid")

            if (canUseAccessibility && !pkg1.isNullOrBlank()) {
                // Step 1: Start session in DualLaunchAccessibilityService
                val sessionId = DualLaunchAccessibilityService.startSplitSession(pkg1, pkg2)
                Log.i(TAG, "[QUICKSTEP_ACC] Started session $sessionId for $pkg1 -> $pkg2")

                // Step 2: Open QuickStepRecentsActivity
                val recentsIntent = Intent().apply {
                    component = ComponentName("com.android.quicksplitscreen", "com.android.quicksplitscreen.QuickStepRecentsActivity")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    startActivity(recentsIntent)
                    Log.i(TAG, "[QUICKSTEP] Started QuickStepRecentsActivity")
                } catch (e: Exception) {
                    Log.e(TAG, "[QUICKSTEP_ERROR] Could not start QuickStepRecentsActivity: ${e.message}")
                }

                // Step 3 & 4: Dynamic Event/State Polling instead of fixed delay (max limit 3000 ms)
                val pollIntervalMs = 50L
                val maxWaitMs = MAX_ACC_SPLIT_WAIT_MS
                val startPollMs = SystemClock.elapsedRealtime()

                val pollStep3BRunnable = object : Runnable {
                    override fun run() {
                        if (isFinishing || hasFinished) return

                        val elapsed = SystemClock.elapsedRealtime() - startPollMs
                        val session = DualLaunchAccessibilityService.activeSession
                        val step3BComplete = session != null && session.state == AccSessionState.WAITING_SECOND_APP

                        if (step3BComplete || elapsed >= maxWaitMs) {
                            val rightPkg = session?.rightTargetPkg ?: pkg2
                            val leftPkg = session?.leftPinnedPkg ?: pkg1
                            val clickMethod = session?.lastTriggerMethod ?: "NONE"
                            val waitReason = if (step3BComplete) {
                                "STEP_3B_DETECTED (${elapsed}ms)"
                            } else {
                                "TIMEOUT (${elapsed}ms >= ${maxWaitMs}ms)"
                            }

                            Log.i(
                                TAG,
                                "[WAIT_EVENT] Reason=$waitReason, sessionId=${session?.sessionId}, leftPinnedPkg=$leftPkg, rightTargetPkg=$rightPkg, clickMethod=$clickMethod"
                            )

                            Log.i(
                                TAG,
                                "[FINAL_START_SENT] Reason=$waitReason, leftPinnedPkg=$leftPkg, rightTargetPkg=$rightPkg. Executing startActivity with FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_LAUNCH_ADJACENT"
                            )

                            val rightOk = launchApp(
                                packageName = rightPkg,
                                isSecond = true,
                                useAdjacent = useAdjacent,
                                useMultipleTask = useMultipleTask,
                                useBounds = useBounds,
                                verticalSplit = verticalSplit,
                                useNewTask = useNewTask,
                                useWindowingMode = useWindowingMode
                            )

                            val canObservePost = hasUsageStatsPermission()
                            val usm = if (canObservePost) {
                                getSystemService(USAGE_STATS_SERVICE) as? UsageStatsManager
                            } else {
                                null
                            }
                            val postSeenKeys = mutableSetOf<String>()
                            val postEvents = mutableListOf<RecordedEvent>()
                            val watchedPkgs = buildSet {
                                add(pkg1)
                                add(pkg2)
                            }

                            val finishAndSaveAcc = {
                                val multiWindowAfter = isInMultiWindowMode
                                val totalElapsed = SystemClock.elapsedRealtime() - launchStartElapsedMs
                                val postSummary = if (usm != null) {
                                    formatEventsLog("Eventos pkg1+pkg2", postEvents)
                                } else {
                                    "Eventos pkg1+pkg2: sin permiso UsageStats"
                                }
                                val accSessionInfo = DualLaunchAccessibilityService.getSessionResult()

                                val finalStatus = if (rightOk && multiWindowAfter) {
                                    "SUCCESS"
                                } else if (rightOk) {
                                    "PARTIAL_OR_ROM_BLOCKED"
                                } else if (!step3BComplete) {
                                    "TIMEOUT"
                                } else {
                                    "ERROR_APP2_LAUNCH_FAILED"
                                }

                                Log.i(
                                    TAG,
                                    "[SPLIT_ACC_SUMMARY] sessionId=${session?.sessionId}, Reason=$waitReason, LeftPinned=$leftPkg, RightLaunched=$rightPkg, clickMethod=$clickMethod, Status=$finalStatus, totalElapsedMs=${totalElapsed}ms, multiWindowAfter=$multiWindowAfter, accInfo=[$accSessionInfo]"
                                )

                                saveSummary(
                                    prefs = prefs,
                                    configLine = "$configLine | multiWinAfter=$multiWindowAfter | Status=$finalStatus | LeftPinned=$leftPkg | RightLaunched=$rightPkg | $accSessionInfo",
                                    appsLine = "Apps: Left=$leftPkg -> Right=$rightPkg ($rightOk)",
                                    triggerInfo = triggerInfo,
                                    pkg1EventsLog = pkg1EventsLog,
                                    postEventsLog = postSummary,
                                    splitIntentResult = splitIntentResult,
                                    diagResult = diagResult
                                )

                                SplitStateGuard.releaseWithCooldown(handler, 1000L)
                                safeFinish()
                            }

                            if (usm != null) {
                                val observeRun = Runnable {
                                    if (isFinishing || hasFinished) return@Runnable
                                    postEvents.addAll(
                                        pollEventsForPackages(
                                            usm = usm,
                                            targetPkgs = watchedPkgs,
                                            sinceWallMs = launchStartWallMs - 300L,
                                            endWallMs = System.currentTimeMillis(),
                                            launchStartWallMs = launchStartWallMs,
                                            launchStartElapsedMs = launchStartElapsedMs,
                                            seenKeys = postSeenKeys
                                        )
                                    )
                                    finishAndSaveAcc()
                                }
                                postObserveRunnable = observeRun
                                handler.postDelayed(observeRun, 500L)
                            } else {
                                finishAndSaveAcc()
                            }
                        } else {
                            handler.postDelayed(this, pollIntervalMs)
                        }
                    }
                }
                handler.post(pollStep3BRunnable)
                return@Runnable
            }

            val app2Ok = launchApp(
                packageName = pkg2,
                isSecond = true,
                useAdjacent = useAdjacent,
                useMultipleTask = useMultipleTask,
                useBounds = useBounds,
                verticalSplit = verticalSplit,
                useNewTask = useNewTask,
                useWindowingMode = useWindowingMode
            )

            val canObservePost = hasUsageStatsPermission()
            val usm = if (canObservePost) {
                getSystemService(USAGE_STATS_SERVICE) as? UsageStatsManager
            } else {
                null
            }
            val postSeenKeys = mutableSetOf<String>()
            val postEvents = mutableListOf<RecordedEvent>()
            val watchedPkgs = buildSet {
                if (!pkg1.isNullOrBlank()) add(pkg1)
                add(pkg2)
            }

            val finishAndSave = {
                val multiWindowAfter = isInMultiWindowMode
                val totalElapsed = SystemClock.elapsedRealtime() - launchStartElapsedMs
                val postSummary = if (usm != null) {
                    formatEventsLog("Eventos pkg1+pkg2", postEvents)
                } else {
                    "Eventos pkg1+pkg2: sin permiso UsageStats"
                }

                val finalStatus = if (app2Ok && multiWindowAfter) "SUCCESS" else if (app2Ok) "PARTIAL_OR_ROM_BLOCKED" else "ERROR_APP2_LAUNCH_FAILED"
                Log.i(
                    TAG,
                    "[FINISH] Status=$finalStatus, totalElapsedMs=${totalElapsed}ms, multiWindowAfter=$multiWindowAfter"
                )

                saveSummary(
                    prefs = prefs,
                    configLine = "$configLine | multiWinAfter=$multiWindowAfter | Status=$finalStatus",
                    appsLine = "Apps: ${pkg1 ?: "-"} ($app1Ok) -> $pkg2 ($app2Ok)",
                    triggerInfo = triggerInfo,
                    pkg1EventsLog = pkg1EventsLog,
                    postEventsLog = postSummary,
                    splitIntentResult = splitIntentResult,
                    diagResult = diagResult
                )

                SplitStateGuard.releaseWithCooldown(handler, 1000L)
                safeFinish()
            }

            if (usm != null) {
                val observeRun = Runnable {
                    if (isFinishing || hasFinished) return@Runnable
                    postEvents.addAll(
                        pollEventsForPackages(
                            usm = usm,
                            targetPkgs = watchedPkgs,
                            sinceWallMs = launchStartWallMs - 300L,
                            endWallMs = System.currentTimeMillis(),
                            launchStartWallMs = launchStartWallMs,
                            launchStartElapsedMs = launchStartElapsedMs,
                            seenKeys = postSeenKeys
                        )
                    )
                    finishAndSave()
                }
                postObserveRunnable = observeRun
                handler.postDelayed(observeRun, 400L)
            } else {
                finishAndSave()
            }
        }

        secondLaunchRunnable = launchSecondRun
        handler.postDelayed(launchSecondRun, waitMs)
    }

    override fun onDestroy() {
        pollRunnable?.let { handler.removeCallbacks(it) }
        secondLaunchRunnable?.let { handler.removeCallbacks(it) }
        splitActionRunnable?.let { handler.removeCallbacks(it) }
        postObserveRunnable?.let { handler.removeCallbacks(it) }

        if (isFinishing && SplitStateGuard.currentState != SplitState.COOLDOWN && SplitStateGuard.currentState != SplitState.IDLE) {
            SplitStateGuard.releaseWithCooldown(handler, 800L)
        }
        super.onDestroy()
    }

    private fun hasUsageStatsPermission(): Boolean {
        val appOps = getSystemService(APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun saveSummary(
        prefs: SharedPreferences,
        configLine: String,
        appsLine: String,
        triggerInfo: String,
        pkg1EventsLog: String,
        postEventsLog: String,
        splitIntentResult: String,
        diagResult: String
    ) {
        val summary = buildString {
            appendLine(configLine)
            appendLine(appsLine)
            appendLine("Disparo: $triggerInfo")
            appendLine(pkg1EventsLog)
            appendLine(postEventsLog)
            appendLine("Intent split: $splitIntentResult")
            append(diagResult)
        }.trim()

        prefs.edit().putString("last_diag_summary", summary).apply()
        Log.i(TAG, "Saved summary:\n$summary")
    }

    private fun launchApp(
        packageName: String,
        isSecond: Boolean,
        useAdjacent: Boolean,
        useMultipleTask: Boolean,
        useBounds: Boolean,
        verticalSplit: Boolean,
        useNewTask: Boolean,
        useWindowingMode: Boolean
    ): Boolean {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Log.w(TAG, "[LAUNCH_ERROR] No launch intent for package=$packageName")
            return false
        }

        if (useNewTask) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (useMultipleTask) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }
        if (isSecond && useAdjacent) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        }

        val options = ActivityOptions.makeBasic()
        if (useWindowingMode) {
            try {
                val method = ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                // 3 = WINDOWING_MODE_SPLIT_SCREEN_PRIMARY, 4 = WINDOWING_MODE_SPLIT_SCREEN_SECONDARY
                val mode = if (!isSecond) 3 else 4
                method.invoke(options, mode)
                Log.d(TAG, "Applied setLaunchWindowingMode($mode) via reflection")
            } catch (e: Exception) {
                Log.w(TAG, "setLaunchWindowingMode failed: ${e.message}")
            }
        }
        if (useBounds && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val metrics = resources.displayMetrics
            val w = metrics.widthPixels
            val h = metrics.heightPixels
            val rect = if (!verticalSplit) {
                val halfW = w / 2
                if (!isSecond) Rect(0, 0, halfW, h) else Rect(halfW, 0, w, h)
            } else {
                val halfH = h / 2
                if (!isSecond) Rect(0, 0, w, halfH) else Rect(0, halfH, w, h)
            }
            options.setLaunchBounds(rect)
        }

        Log.d(
            TAG,
            "Launching pkg=$packageName isSecond=$isSecond flags=${launchIntent.flags} " +
                    "adj=$useAdjacent mult=$useMultipleTask bounds=$useBounds vert=$verticalSplit"
        )

        return try {
            startActivity(launchIntent, options.toBundle())
            true
        } catch (e: Exception) {
            Log.e(TAG, "startActivity with options failed for $packageName: ${e.message}")
            try {
                startActivity(launchIntent)
                true
            } catch (e2: Exception) {
                Log.e(TAG, "Fallback startActivity failed for $packageName: ${e2.message}")
                false
            }
        }
    }

    private fun dumpFirmwareSplitCandidates(): String {
        val candidateActions = listOf(
            "android.intent.action.SPLIT_SCREEN",
            "android.intent.action.WINDOW_SPLIT",
            "android.intent.action.TOGGLE_SPLIT_SCREEN",
            "android.settings.SPLIT_SCREEN_SETTINGS",
            "com.android.systemui.action.SPLIT_SCREEN",
            Intent.ACTION_MAIN
        )

        val sb = StringBuilder("Firmware intents:")
        for (action in candidateActions) {
            val intent = Intent(action)
            if (action == Intent.ACTION_MAIN) {
                intent.addCategory(Intent.CATEGORY_HOME)
            }
            val matches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            }

            if (matches.isNotEmpty()) {
                val names = matches.joinToString(", ") { "${it.activityInfo.packageName}/${it.activityInfo.name}" }
                Log.i(TAG, "Action [$action] -> $names")
                if (action != Intent.ACTION_MAIN) {
                    sb.append("\n• $action (${matches.size}): $names")
                } else {
                    val homePkgs = matches.map { it.activityInfo.packageName }.distinct().joinToString(", ")
                    sb.append("\n• HOME pkgs: $homePkgs")
                }
            } else {
                Log.d(TAG, "Action [$action] -> 0 matches")
                if (action != Intent.ACTION_MAIN) {
                    sb.append("\n• $action: 0")
                }
            }
        }

        val result = sb.toString()
        Log.i(TAG, result)
        return result
    }

    private fun tryTriggerSplitIntent(): String {
        val actionsToTry = listOf(
            "android.intent.action.SPLIT_SCREEN",
            "android.intent.action.WINDOW_SPLIT",
            "android.intent.action.TOGGLE_SPLIT_SCREEN",
            "com.android.systemui.action.SPLIT_SCREEN"
        )
        for (act in actionsToTry) {
            val intent = Intent(act).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = packageManager.resolveActivity(intent, 0)
            if (resolved != null) {
                return try {
                    val target = "${resolved.activityInfo.packageName}/${resolved.activityInfo.name}"
                    Log.i(TAG, "Trying split activity $act -> $target")
                    startActivity(intent)
                    "Lanzado $act -> $target"
                } catch (e: Exception) {
                    Log.w(TAG, "Failed invoking $act: ${e.message}")
                    "Error en $act (${e.message})"
                }
            }
        }
        Log.d(TAG, "No resolvable split activity found among standard candidates")
        return "Ningún intent candidato resuelto"
    }

    private fun onOff(value: Boolean): String = if (value) "ON" else "OFF"
}
