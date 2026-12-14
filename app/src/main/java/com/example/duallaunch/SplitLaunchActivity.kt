package com.example.duallaunch

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

class SplitLaunchActivity : Activity() {

    companion object {
        private const val TAG = "DualLaunchDiag"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("dual_launch_prefs", MODE_PRIVATE)
        val pkg1 = intent.getStringExtra("pkg1") ?: prefs.getString("pkg1", null)
        val pkg2 = intent.getStringExtra("pkg2") ?: prefs.getString("pkg2", null)

        val useAdjacent = prefs.getBoolean("use_adjacent", true)
        val useMultipleTask = prefs.getBoolean("use_multiple_task", false)
        val useBounds = prefs.getBoolean("use_bounds", true)
        val verticalSplit = prefs.getBoolean("vertical_split", false)
        val useNewTask = prefs.getBoolean("use_new_task", true)
        val runDiag = prefs.getBoolean("run_diag", false)
        val trySplitAction = prefs.getBoolean("try_split_action", false)
        val splitRatio = prefs.getString("split_ratio", "50_50") ?: "50_50"
        val delayMs = prefs.getLong("delay_ms", 300L)

        val firstFraction = when (splitRatio) {
            "25_75" -> 0.25f
            "75_25" -> 0.75f
            else -> 0.50f
        }

        val configLine = "Cfg: delay=${delayMs}ms | RATIO=$splitRatio | ADJ=${onOff(useAdjacent)} | " +
                "MULT=${onOff(useMultipleTask)} | BOUNDS=${onOff(useBounds)} | " +
                "VERT=${onOff(verticalSplit)} | NEWTASK=${onOff(useNewTask)} | " +
                "SPLIT_INTENT=${onOff(trySplitAction)}"

        val diagResult = if (runDiag) {
            dumpFirmwareSplitCandidates()
        } else {
            "Diagnóstico de intents: desactivado"
        }

        val app1Ok = if (!pkg1.isNullOrBlank()) {
            launchApp(
                packageName = pkg1,
                isSecond = false,
                useAdjacent = false,
                useMultipleTask = useMultipleTask,
                useBounds = useBounds,
                verticalSplit = verticalSplit,
                firstFraction = firstFraction,
                useNewTask = useNewTask
            )
        } else {
            false
        }

        val handler = Handler(Looper.getMainLooper())
        var splitIntentResult = "No solicitado"

        if (trySplitAction) {
            handler.postDelayed({
                splitIntentResult = tryTriggerSplitIntent()
            }, (delayMs / 2).coerceAtLeast(100L))
        }

        if (!pkg2.isNullOrBlank()) {
            handler.postDelayed({
                val app2Ok = launchApp(
                    packageName = pkg2,
                    isSecond = true,
                    useAdjacent = useAdjacent,
                    useMultipleTask = useMultipleTask,
                    useBounds = useBounds,
                    verticalSplit = verticalSplit,
                    firstFraction = firstFraction,
                    useNewTask = useNewTask
                )
                saveSummary(
                    prefs = prefs,
                    configLine = configLine,
                    appsLine = "Apps: ${pkg1 ?: "-"} ($app1Ok) -> ${pkg2} ($app2Ok)",
                    splitIntentResult = splitIntentResult,
                    diagResult = diagResult
                )
                finish()
            }, delayMs)
        } else {
            saveSummary(
                prefs = prefs,
                configLine = configLine,
                appsLine = "Apps: ${pkg1 ?: "-"} ($app1Ok) -> (sin app2)",
                splitIntentResult = splitIntentResult,
                diagResult = diagResult
            )
            finish()
        }
    }

    private fun saveSummary(
        prefs: SharedPreferences,
        configLine: String,
        appsLine: String,
        splitIntentResult: String,
        diagResult: String
    ) {
        val summary = buildString {
            appendLine(configLine)
            appendLine(appsLine)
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
        firstFraction: Float,
        useNewTask: Boolean
    ): Boolean {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Log.w(TAG, "No launch intent for package=$packageName")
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
        if (useBounds && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val metrics = resources.displayMetrics
            val w = metrics.widthPixels
            val h = metrics.heightPixels
            val rect = if (!verticalSplit) {
                val cutX = (w * firstFraction).toInt()
                if (!isSecond) Rect(0, 0, cutX, h) else Rect(cutX, 0, w, h)
            } else {
                val cutY = (h * firstFraction).toInt()
                if (!isSecond) Rect(0, 0, w, cutY) else Rect(0, cutY, w, h)
            }
            options.setLaunchBounds(rect)
            Log.d(TAG, "Bounds for $packageName (isSecond=$isSecond): $rect")
        }

        Log.d(
            TAG,
            "Launching pkg=$packageName isSecond=$isSecond flags=${launchIntent.flags} " +
                    "adj=$useAdjacent mult=$useMultipleTask bounds=$useBounds vert=$verticalSplit ratio=$firstFraction"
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