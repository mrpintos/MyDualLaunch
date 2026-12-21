package com.example.duallaunch

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.View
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
    private lateinit var tvAccessibilityPermStatus: TextView
    private lateinit var spinnerSlot: Spinner

    private var isDarkMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        isDarkMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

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

        // --- Encabezados y Selectores de App ---
        val tvApp1 = createLabelText("Primera Aplicación (Izquierda / Arriba):")
        val spinner1 = Spinner(this)
        val spinner1Container = wrapInStyledInput(spinner1)

        val tvApp2 = createLabelText("Segunda Aplicación (Derecha / Abajo):", topPadding = 12)
        val spinner2 = Spinner(this)
        val spinner2Container = wrapInStyledInput(spinner2)

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, apps)
        spinner1.adapter = adapter
        spinner2.adapter = adapter

        apps.indexOfFirst { it.packageName == savedPkg1 }.takeIf { it >= 0 }?.let { spinner1.setSelection(it) }
        apps.indexOfFirst { it.packageName == savedPkg2 }.takeIf { it >= 0 }?.let { spinner2.setSelection(it) }

        // --- Slots del Cajón de Aplicaciones ---
        val tvSlotTitle = createLabelText("Asignar pareja a Slot del Cajón del Coche:")
        spinnerSlot = Spinner(this)
        val spinnerSlotContainer = wrapInStyledInput(spinnerSlot)
        refreshSlotSpinner(prefs)

        val btnBindSlot = createStyledButton("Vincular apps al Slot seleccionado", isPrimary = false) {
            val app1 = spinner1.selectedItem as? AppItem ?: return@createStyledButton
            val app2 = spinner2.selectedItem as? AppItem ?: return@createStyledButton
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

        // --- Permisos de Uso ---
        tvUsagePermStatus = TextView(this).apply {
            setPadding(24, 16, 24, 16)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val btnOpenUsageSettings = createStyledButton("Abrir ajustes de Acceso al uso", isPrimary = false) {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        refreshUsagePermStatus()

        // --- Permiso de Accesibilidad ---
        tvAccessibilityPermStatus = TextView(this).apply {
            setPadding(24, 16, 24, 16)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val btnOpenAccessibilitySettings = createStyledButton("Abrir ajustes de Accesibilidad", isPrimary = false) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        refreshAccessibilityPermStatus()

        // --- Checkboxes de Opciones y Pruebas ---
        val cbUseAccessibility = createStyledCheckBox(
            "Usar Servicio de Accesibilidad para dividir pantalla (si está concedido)",
            prefs.getBoolean("use_accessibility", false)
        )
        val cbWindowingMode = createStyledCheckBox(
            "Usar setLaunchWindowingMode (Primary/Secondary via reflexión)",
            prefs.getBoolean("use_windowing_mode", false)
        )
        val cbAdjacent = createStyledCheckBox(
            "FLAG_ACTIVITY_LAUNCH_ADJACENT en 2ª app",
            prefs.getBoolean("use_adjacent", true)
        )
        val cbNewTask = createStyledCheckBox(
            "Usar FLAG_ACTIVITY_NEW_TASK",
            prefs.getBoolean("use_new_task", true)
        )
        val cbMultipleTask = createStyledCheckBox(
            "Añadir FLAG_ACTIVITY_MULTIPLE_TASK",
            prefs.getBoolean("use_multiple_task", false)
        )
        val cbBounds = createStyledCheckBox(
            "Aplicar setLaunchBounds",
            prefs.getBoolean("use_bounds", true)
        )
        val cbVertical = createStyledCheckBox(
            "Dividir arriba/abajo (si no, izq./der.)",
            prefs.getBoolean("vertical_split", false)
        )
        val cbTrySplitAction = createStyledCheckBox(
            "Probar intent de split tras App 1",
            prefs.getBoolean("try_split_action", false)
        )
        val cbRunDiag = createStyledCheckBox(
            "Registrar diagnóstico de intents/actividades",
            prefs.getBoolean("run_diag", true)
        )
        val cbWaitUsageStats = createStyledCheckBox(
            "Esperar evento UsageStats + extra ms (si OFF: delay fijo)",
            prefs.getBoolean("use_usage_stats", true)
        )
        val cbConfigChange = createStyledCheckBox(
            "Esperar evento CONFIGURATION_CHANGE (en vez de FG)",
            prefs.getBoolean("use_config_change", false)
        )

        val tvDelay = createLabelText("Retardo extra (ms, 0-5000):", topPadding = 12)
        val etDelayMs = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            val savedDelay = prefs.getLong("delay_ms", 600L).coerceIn(0L, 5000L)
            setText(savedDelay.toString())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(if (isDarkMode) Color.WHITE else Color.BLACK)
        }
        val etDelayContainer = wrapInStyledInput(etDelayMs)

        tvDiagInfo = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(if (isDarkMode) Color.parseColor("#CBD5E1") else Color.parseColor("#475569"))
            setPadding(0, 4, 0, 4)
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
                .putBoolean("use_accessibility", cbUseAccessibility.isChecked)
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

        val btnTestNow = createStyledButton("Probar apertura ahora", isPrimary = true) {
            val app1 = spinner1.selectedItem as? AppItem ?: return@createStyledButton
            val app2 = spinner2.selectedItem as? AppItem ?: return@createStyledButton

            saveCurrentConfig(app1, app2)
            startActivity(Intent(this@MainActivity, SplitLaunchActivity::class.java).apply {
                putExtra("pkg1", app1.packageName)
                putExtra("pkg2", app2.packageName)
            })
        }

        val btnSaveAndPin = createStyledButton("Guardar y crear acceso directo (anclar)", isPrimary = false) {
            val app1 = spinner1.selectedItem as? AppItem ?: return@createStyledButton
            val app2 = spinner2.selectedItem as? AppItem ?: return@createStyledButton

            saveCurrentConfig(app1, app2)
            createPinnedShortcut(app1, app2)
        }

        // --- Agrupamiento en Cards de la Interfaz ---
        val headerTitle = TextView(this).apply {
            text = "Dual Launch — Coche"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (isDarkMode) Color.parseColor("#8AB4F8") else Color.parseColor("#1A73E8"))
            setPadding(8, 4, 0, 2)
        }
        val headerSubtitle = TextView(this).apply {
            text = "Lanzador y Automatizador de Pantalla Dividida"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(if (isDarkMode) Color.parseColor("#94A3B8") else Color.parseColor("#5F6368"))
            setPadding(8, 0, 0, 24)
        }

        val cardApps = createCard("📱 1. Selección de Aplicaciones", tvApp1, spinner1Container, tvApp2, spinner2Container)
        val cardSlots = createCard("📌 2. Slots del Cajón de Aplicaciones", tvSlotTitle, spinnerSlotContainer, btnBindSlot)
        val cardActions = createCard("🚀 3. Ejecución y Accesos Directos", btnTestNow, btnSaveAndPin)
        val cardPermissions = createCard("🔑 4. Permisos de Uso (UsageStats)", tvUsagePermStatus, btnOpenUsageSettings)
        val cardAccessibility = createCard("🔑 5. Permiso de Accesibilidad (AccessibilityService)", tvAccessibilityPermStatus, btnOpenAccessibilitySettings)
        val cardOptions = createCard(
            "⚙️ 6. Parámetros de Ventana y Sincronización",
            cbUseAccessibility,
            cbWindowingMode,
            cbAdjacent,
            cbNewTask,
            cbMultipleTask,
            cbBounds,
            cbVertical,
            cbTrySplitAction,
            cbRunDiag,
            cbWaitUsageStats,
            cbConfigChange,
            tvDelay,
            etDelayContainer
        )
        val cardDiag = createCard("📊 7. Último Diagnóstico", tvDiagInfo)

        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val contentLayout = if (isLandscape) {
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                // Fila 1: 1 y 2
                addView(createCardRow(cardApps, cardSlots))
                // Fila 2: 3 y 4
                addView(createCardRow(cardActions, cardPermissions))
                // Fila 3: 5 y 6
                addView(createCardRow(cardAccessibility, cardOptions))
                // Fila 4: 7
                addView(cardDiag)
            }
        } else {
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(cardApps)
                addView(cardSlots)
                addView(cardActions)
                addView(cardPermissions)
                addView(cardAccessibility)
                addView(cardOptions)
                addView(cardDiag)
            }
        }

        val pageBgColor = if (isDarkMode) Color.parseColor("#090D16") else Color.parseColor("#F1F5F9")

        val mainContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 28, 28, 28)
            setBackgroundColor(pageBgColor)
            addView(headerTitle)
            addView(headerSubtitle)
            addView(contentLayout)
        }

        setContentView(ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(pageBgColor)
            addView(mainContainer)
        })
    }

    private fun createCardRow(leftCard: View, rightCard: View): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 0, 0, 16)
            }

            leftCard.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = 10
            }
            rightCard.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = 10
            }

            addView(leftCard)
            addView(rightCard)
        }
    }

    private fun createCard(titleText: String, vararg views: View): LinearLayout {
        val cardLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 28)

            val bgShape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 32f
                if (isDarkMode) {
                    setColor(Color.parseColor("#1E2A3C"))
                    setStroke(2, Color.parseColor("#33435C"))
                } else {
                    setColor(Color.parseColor("#FFFFFF"))
                    setStroke(2, Color.parseColor("#CBD5E1"))
                }
            }
            background = bgShape
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                elevation = if (isDarkMode) 4f else 8f
            }

            val header = TextView(this@MainActivity).apply {
                text = titleText
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (isDarkMode) Color.parseColor("#8AB4F8") else Color.parseColor("#1A73E8"))
                setPadding(0, 0, 0, 16)
            }
            addView(header)

            for (v in views) {
                addView(v)
            }
        }

        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 0, 0, 16)
            }
            addView(cardLayout)
        }
        return wrapper
    }

    private fun wrapInStyledInput(view: View): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 8)
            val shape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                if (isDarkMode) {
                    setColor(Color.parseColor("#0F172A"))
                    setStroke(2, Color.parseColor("#475569"))
                } else {
                    setColor(Color.parseColor("#F8FAFC"))
                    setStroke(2, Color.parseColor("#CBD5E1"))
                }
            }
            background = shape
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 4, 0, 12)
            }
            layoutParams = params
            addView(view)
        }
    }

    private fun createStyledButton(text: String, isPrimary: Boolean, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            isAllCaps = false
            setPadding(24, 16, 24, 16)

            val shape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 48f
                if (isPrimary) {
                    if (isDarkMode) {
                        setColor(Color.parseColor("#8AB4F8"))
                    } else {
                        setColor(Color.parseColor("#1A73E8"))
                    }
                } else {
                    if (isDarkMode) {
                        setColor(Color.parseColor("#1E293B"))
                        setStroke(2, Color.parseColor("#8AB4F8"))
                    } else {
                        setColor(Color.parseColor("#F1F5F9"))
                        setStroke(2, Color.parseColor("#1A73E8"))
                    }
                }
            }
            background = shape
            setTextColor(
                if (isPrimary) {
                    if (isDarkMode) Color.parseColor("#0F172A") else Color.WHITE
                } else {
                    if (isDarkMode) Color.parseColor("#8AB4F8") else Color.parseColor("#1A73E8")
                }
            )

            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 6, 0, 10)
            }
            layoutParams = params

            setOnClickListener { onClick() }
        }
    }

    private fun createStyledCheckBox(labelText: String, defaultChecked: Boolean): CheckBox {
        return CheckBox(this).apply {
            text = labelText
            isChecked = defaultChecked
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(if (isDarkMode) Color.parseColor("#E2E8F0") else Color.parseColor("#334155"))
            setPadding(8, 8, 8, 8)
        }
    }

    private fun createLabelText(labelText: String, topPadding: Int = 4): TextView {
        return TextView(this).apply {
            text = labelText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.NORMAL)
            setTextColor(if (isDarkMode) Color.parseColor("#CBD5E1") else Color.parseColor("#475569"))
            setPadding(0, topPadding, 0, 4)
        }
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
        if (::tvAccessibilityPermStatus.isInitialized) {
            refreshAccessibilityPermStatus()
        }
    }

    private fun refreshAccessibilityPermStatus() {
        val granted = DualLaunchAccessibilityService.isAccessibilityEnabled(this)
        if (granted) {
            tvAccessibilityPermStatus.text = "Servicio de Accesibilidad: ACTIVO / CONCEDIDO"
            tvAccessibilityPermStatus.setTextColor(if (isDarkMode) Color.parseColor("#4ADE80") else Color.parseColor("#15803D"))
            tvAccessibilityPermStatus.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(if (isDarkMode) Color.parseColor("#064E3B") else Color.parseColor("#E6F4EA"))
            }
        } else {
            tvAccessibilityPermStatus.text = "Servicio de Accesibilidad: NO ACTIVO"
            tvAccessibilityPermStatus.setTextColor(if (isDarkMode) Color.parseColor("#F87171") else Color.parseColor("#B91C1C"))
            tvAccessibilityPermStatus.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(if (isDarkMode) Color.parseColor("#7F1D1D") else Color.parseColor("#FCE8E6"))
            }
        }
    }

    private fun refreshUsagePermStatus() {
        val granted = hasUsageStatsPermission()
        if (granted) {
            tvUsagePermStatus.text = "Acceso al uso (UsageStats): CONCEDIDO"
            tvUsagePermStatus.setTextColor(if (isDarkMode) Color.parseColor("#4ADE80") else Color.parseColor("#15803D"))
            tvUsagePermStatus.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(if (isDarkMode) Color.parseColor("#064E3B") else Color.parseColor("#E6F4EA"))
            }
        } else {
            tvUsagePermStatus.text = "Acceso al uso (UsageStats): NO CONCEDIDO (requerido para eventos)"
            tvUsagePermStatus.setTextColor(if (isDarkMode) Color.parseColor("#F87171") else Color.parseColor("#B91C1C"))
            tvUsagePermStatus.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(if (isDarkMode) Color.parseColor("#7F1D1D") else Color.parseColor("#FCE8E6"))
            }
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