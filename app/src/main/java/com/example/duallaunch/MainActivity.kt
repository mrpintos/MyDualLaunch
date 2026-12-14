package com.example.duallaunch

import android.content.Intent
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos: List<ResolveInfo> = packageManager.queryIntentActivities(mainIntent, 0)
        apps = resolveInfos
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

        val tvOptionsTitle = TextView(this).apply {
            text = "Opciones de prueba (WindowManager / Split):"
            setPadding(0, 24, 0, 8)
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
            text = "Registrar diagnóstico de intents/actividades en Logcat"
            isChecked = prefs.getBoolean("run_diag", true)
        }

        val tvRatio = TextView(this).apply {
            text = "Proporción de pantalla (App 1 / App 2):"
            setPadding(0, 12, 0, 4)
        }
        val ratios = listOf("40_60" to "40% / 60%", "50_50" to "50% / 50%", "60_40" to "60% / 40%")
        val spinnerRatio = Spinner(this).apply {
            this.adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                ratios.map { it.second }
            )
            val savedRatio = prefs.getString("split_ratio", "50_50")
            setSelection(ratios.indexOfFirst { it.first == savedRatio }.takeIf { it >= 0 } ?: 1)
        }

        val tvDelay = TextView(this).apply {
            text = "Retraso entre App 1 y App 2:"
            setPadding(0, 12, 0, 4)
        }
        val delays = listOf(0L, 50L, 100L, 200L, 300L, 600L, 1200L, 2000L, 4000L)
        val spinnerDelay = Spinner(this).apply {
            this.adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                delays.map { "${it} ms" }
            )
            val savedDelay = prefs.getLong("delay_ms", 300L)
            setSelection(delays.indexOf(savedDelay).takeIf { it >= 0 } ?: 2)
        }

        tvDiagInfo = TextView(this).apply {
            setPadding(0, 16, 0, 16)
        }
        refreshDiagSummary()

        fun saveCurrentConfig(app1: AppItem, app2: AppItem) {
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
                .putString("split_ratio", ratios[spinnerRatio.selectedItemPosition].first)
                .putLong("delay_ms", delays[spinnerDelay.selectedItemPosition])
                .apply()
        }

        val btnSaveAndPin = Button(this).apply {
            text = "Guardar y crear acceso directo"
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
            addView(tvOptionsTitle)
            addView(cbAdjacent)
            addView(cbMultipleTask)
            addView(cbBounds)
            addView(cbVertical)
            addView(cbNewTask)
            addView(cbTrySplitAction)
            addView(cbRunDiag)
            addView(tvRatio)
            addView(spinnerRatio)
            addView(tvDelay)
            addView(spinnerDelay)
            addView(btnSaveAndPin)
            addView(btnTestNow)
            addView(tvDiagInfo)
        }

        setContentView(ScrollView(this).apply { addView(layout) })
    }

    override fun onResume() {
        super.onResume()
        if (::tvDiagInfo.isInitialized) {
            refreshDiagSummary()
        }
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