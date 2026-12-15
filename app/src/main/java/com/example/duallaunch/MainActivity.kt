package com.example.duallaunch

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

data class AppItem(val label: String, val packageName: String) {
    override fun toString(): String = label
}

class MainActivity : AppCompatActivity() {

    private lateinit var apps: List<AppItem>
    private lateinit var tvDiagInfo: TextView
    private lateinit var tvUsagePermStatus: TextView
    private lateinit var spinnerSlot: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos: List<ResolveInfo> = packageManager.queryIntentActivities(mainIntent, 0)
        apps = resolveInfos
            .filter { it.activityInfo.packageName != packageName }
            .map { AppItem(it.loadLabel(packageManager).toString(), it.activityInfo.packageName) }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }

        val prefs = getSharedPreferences("dual_launch_prefs", MODE_PRIVATE)
        val savedPkg1 = prefs.getString("pkg1", null)
        val savedPkg2 = prefs.getString("pkg2", null)

        val tvApp1 = TextView(this).apply { text = "App 1:" }
        val spinner1 = Spinner(this)

        val tvApp2 = TextView(this).apply { text = "App 2:" }
        val spinner2 = Spinner(this)

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, apps)
        spinner1.adapter = adapter
        spinner2.adapter = adapter

        apps.indexOfFirst { it.packageName == savedPkg1 }.takeIf { it >= 0 }?.let { spinner1.setSelection(it) }
        apps.indexOfFirst { it.packageName == savedPkg2 }.takeIf { it >= 0 }?.let { spinner2.setSelection(it) }

        val tvSlotTitle = TextView(this).apply {
            text = "Slot del cajón de aplicaciones (1-4):"
            setPadding(0, 16, 0, 4)
        }
        spinnerSlot = Spinner(this)
        refreshSlotSpinner(prefs)

        val btnBindSlot = Button(this).apply {
            text = "Vincular apps al Slot seleccionado"
            setOnClickListener {
                val app1 = spinner1.selectedItem as? AppItem ?: return@setOnClickListener
                val app2 = spinner2.selectedItem as? AppItem ?: return@setOnClickListener
                val slotNum = spinnerSlot.selectedItemPosition + 1

                prefs.edit()
                    .putString("slot_${slotNum}_pkg1", app1.packageName)
                    .putString("slot_${slotNum}_pkg2", app2.packageName)
                    .putString("slot_${slotNum}_label", "${app1.label} + ${app2.label}")
                    .apply()

                enableSlotAlias(slotNum)
                refreshSlotSpinner(prefs, keepSelection = slotNum - 1)
                Toast.makeText(
                    this@MainActivity,
                    "Slot $slotNum vinculado: ${app1.label} + ${app2.label}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        tvUsagePermStatus = TextView(this).apply {
            setPadding(0, 16, 0, 6)
        }
        val btnOpenUsageSettings = Button(this).apply {
            text = "Abrir ajustes de Acceso al uso"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        }
        refreshUsagePermStatus()

        val tvOptionsTitle = TextView(this).apply {
            text = "Opciones de prueba (WindowManager / Split):"
            setPadding(0, 20, 0, 8)
        }

        val cbAdjacent = CheckBox(this).apply {
            text = "FLAG_ACTIVITY_LAUNCH_ADJACENT en 2ª app"
            isChecked = prefs.getBoolean("use_adjacent", true)
        }
        val cbMultipleTask = CheckBox(this).apply {
            text = "Añadir FLAG_ACTIVITY_MULTIPLE_TASK"
            isChecked = prefs.getBoolean("use_multiple_task", false)
        }
        val cbBounds = CheckBox(this).apply {
            text = "Aplicar setLaunchBounds"
            isChecked = prefs.getBoolean("use_bounds", true)
        }
        val cbVertical = CheckBox(this).apply {
            text = "Dividir arriba/abajo (si no, izq./der.)"
            isChecked = prefs.getBoolean("vertical_split", false)
        }
        val cbNewTask = CheckBox(this).apply {
            text = "Usar FLAG_ACTIVITY_NEW_TASK"
            isChecked = prefs.getBoolean("use_new_task", true)
        }
        val cbTrySplitAction = CheckBox(this).apply {
            text = "Probar intent de split tras App 1"
            isChecked = prefs.getBoolean("try_split_action", false)
        }
        val cbRunDiag = CheckBox(this).apply {
            text = "Registrar diagnóstico de intents/actividades"
            isChecked = prefs.getBoolean("run_diag", true)
        }

        val cbWindowingMode = CheckBox(this).apply {
            text = "Usar setLaunchWindowingMode (Primary/Secondary via reflexión)"
            isChecked = prefs.getBoolean("use_windowing_mode", true)
        }
        val cbConfigChange = CheckBox(this).apply {
            text = "Esperar evento CONFIGURATION_CHANGE (en vez de MOVE_TO_FOREGROUND)"
            isChecked = prefs.getBoolean("use_config_change", false)
        }
        val cbWaitUsageStats = CheckBox(this).apply {
            text = "Esperar evento UsageStats + extra ms (si OFF: delay fijo directo)"
            isChecked = prefs.getBoolean("use_usage_stats", true)
            setPadding(0, 12, 0, 4)
        }

        val tvDelay = TextView(this).apply {
            text = "Milisegundos (extra tras evento o delay fijo directo, 0-5000):"
            setPadding(0, 8, 0, 4)
        }
        val etDelayMs = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            val savedDelay = prefs.getLong("delay_ms", 150L).coerceIn(0L, 5000L)
            setText(savedDelay.toString())
        }

        tvDiagInfo = TextView(this).apply {
            setPadding(0, 16, 0, 16)
        }
        refreshDiagSummary()

        fun readDelayMs(): Long {
            val raw = etDelayMs.text.toString().trim().toLongOrNull()
            val clamped = (raw ?: 0L).coerceIn(0L, 5000L)
            if (etDelayMs.text.toString().trim() != clamped.toString()) {
                etDelayMs.setText(clamped.toString())
            }
            return clamped
        }

        fun saveCurrentConfig(app1: AppItem, app2: AppItem): Long {
            val delayVal = readDelayMs()
            prefs.edit()
                .putString("pkg1", app1.packageName)
                .putString("pkg2", app2.packageName)
                .putBoolean("use_adjacent", cbAdjacent.isChecked)
                .putBoolean("use_multiple_task", cbMultipleTask.isChecked)
                .putBoolean("use_bounds", cbBounds.isChecked)
                .putBoolean("vertical_split", cbVertical.isChecked)
                .putBoolean("use_new_task", cbNewTask.isChecked)
                .putBoolean("try_split_action", cbTrySplitAction.isChecked)
                .putBoolean("run_diag", cbRunDiag.isChecked)
                .putBoolean("use_windowing_mode", cbWindowingMode.isChecked)
                .putBoolean("use_config_change", cbConfigChange.isChecked)
                .putBoolean("use_usage_stats", cbWaitUsageStats.isChecked)
                .putLong("delay_ms", delayVal)
                .apply()
            return delayVal
        }

        val btnSaveAndPin = Button(this).apply {
            text = "Guardar y crear acceso directo (anclar)"
            setOnClickListener {
                val app1 = spinner1.selectedItem as? AppItem ?: return@setOnClickListener
                val app2 = spinner2.selectedItem as? AppItem ?: return@setOnClickListener

                saveCurrentConfig(app1, app2)
                createPinnedShortcut(app1, app2)
            }
        }

        val btnTestNow = Button(this).apply {
            text = "Probar apertura ahora"
            setOnClickListener {
                val app1 = spinner1.selectedItem as? AppItem ?: return@setOnClickListener
                val app2 = spinner2.selectedItem as? AppItem ?: return@setOnClickListener

                saveCurrentConfig(app1, app2)
                startActivity(Intent(this@MainActivity, SplitLaunchActivity::class.java).apply {
                    putExtra("pkg1", app1.packageName)
                    putExtra("pkg2", app2.packageName)
                })
            }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(tvApp1)
            addView(spinner1)
            addView(tvApp2)
            addView(spinner2)
            addView(tvSlotTitle)
            addView(spinnerSlot)
            addView(btnBindSlot)
            addView(btnSaveAndPin)
            addView(btnTestNow)
            addView(tvUsagePermStatus)
            addView(btnOpenUsageSettings)
            addView(tvOptionsTitle)
            addView(cbAdjacent)
            addView(cbMultipleTask)
            addView(cbBounds)
            addView(cbVertical)
            addView(cbNewTask)
            addView(cbTrySplitAction)
            addView(cbRunDiag)
            addView(cbWindowingMode)
            addView(cbConfigChange)
            addView(cbWaitUsageStats)
            addView(tvDelay)
            addView(etDelayMs)
            addView(tvDiagInfo)
        }

        setContentView(ScrollView(this).apply { addView(layout) })
    }

    private fun refreshSlotSpinner(prefs: SharedPreferences, keepSelection: Int = 0) {
        val items = (1..4).map { slot ->
            val label = prefs.getString("slot_${slot}_label", null)
            if (label.isNullOrBlank()) "Slot $slot (sin asignar)" else "Slot $slot: $label"
        }
        spinnerSlot.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        spinnerSlot.setSelection(keepSelection.coerceIn(0, 3))
    }

    private fun enableSlotAlias(slotNum: Int) {
        try {
            val comp = ComponentName(
                packageName,
                "com.example.duallaunch.SplitSlot${slotNum}Activity"
            )
            packageManager.setComponentEnabledSetting(
                comp,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
        } catch (e: Exception) {
            android.util.Log.w("DualLaunchDiag", "No se pudo habilitar SplitSlot${slotNum}Activity: ${e.message}")
        }
    }

    override fun onResume() {
        super.onResume()
        if (::tvDiagInfo.isInitialized) {
            refreshDiagSummary()
        }
        if (::tvUsagePermStatus.isInitialized) {
            refreshUsagePermStatus()
        }
    }

    private fun refreshUsagePermStatus() {
        val granted = hasUsageStatsPermission()
        tvUsagePermStatus.text = if (granted) {
            "Acceso al uso (UsageStats): CONCEDIDO"
        } else {
            "Acceso al uso (UsageStats): NO CONCEDIDO (requerido para esperar evento)"
        }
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

    private fun refreshDiagSummary() {
        val prefs = getSharedPreferences("dual_launch_prefs", MODE_PRIVATE)
        val lastDiag = prefs.getString("last_diag_summary", "Aún sin diagnóstico ejecutado")
        tvDiagInfo.text = "Último diagnóstico:\n$lastDiag"
    }

    private fun createPinnedShortcut(app1: AppItem, app2: AppItem) {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this)) {
            Toast.makeText(this, "Este launcher no soporta anclar accesos directos", Toast.LENGTH_LONG).show()
            return
        }

        val launchIntent = Intent(this, SplitLaunchActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra("pkg1", app1.packageName)
            putExtra("pkg2", app2.packageName)
        }

        val shortcut = ShortcutInfoCompat.Builder(this, "dual_${app1.packageName}_${app2.packageName}")
            .setShortLabel("${app1.label} + ${app2.label}")
            .setLongLabel("${app1.label} / ${app2.label}")
            .setIcon(IconCompat.createWithResource(this, android.R.drawable.ic_menu_view))
            .setIntent(launchIntent)
            .build()

        ShortcutManagerCompat.requestPinShortcut(this, shortcut, null)
    }
}