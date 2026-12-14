# DualLaunch — Lanzador en pantalla dividida para unidades Android de coche

**DualLaunch** es una aplicación para Android diseñada para automatizar la apertura de dos aplicaciones simultáneas en modo de pantalla dividida (split screen) en pantallas multimedia de vehículos (por ejemplo, Navegación + Música), evitando tener que lanzar y acoplar manualmente las ventanas en cada trayecto.

---

## 🚀 Características principales

- **Slots dedicados en el cajón de aplicaciones:** Soporte para hasta 4 accesos directos independientes en el cajón de aplicaciones del sistema (`Split Slot 1` a `Split Slot 4`), configurables dinámicamente con iconos vectoriales individuales.
- **Accesos directos anclados y Widgets personalizados:** Permite crear accesos directos anclados en el escritorio y widgets con parejas de aplicaciones personalizadas.
- **Panel de pruebas e inspección:** Ajuste configurable en tiempo real de banderas de Intent (`FLAG_ACTIVITY_LAUNCH_ADJACENT`, `FLAG_ACTIVITY_NEW_TASK`, `FLAG_ACTIVITY_MULTIPLE_TASK`), retardos (delay en ms), modo de espera `UsageStats` y división vertical/horizontal.
- **Diagnóstico integrado sin PC:** Muestra un informe detallado del último intento de lanzamiento (`last_diag_summary` en `SharedPreferences`), incluyendo la fuente de activación (*Slot X*, *Directo/Shortcut*, *Prefs*).
- **Filtrado de auto-selección:** Exclusión automática del propio paquete de DualLaunch en los selectores para evitar lanzamientos recursivos.

---

## 🛠️ Arquitectura y componentes

- **`MainActivity`**: Interfaz principal de configuración donde se seleccionan las aplicaciones a vincular, se asignan y habilitan los Slots (1-4), se ajustan los parámetros del sistema y se generan los accesos directos/widgets.
- **`SplitLaunchActivity`**: Actividad transparente que gestiona la secuencia de apertura de las dos aplicaciones aplicando las opciones de `ActivityOptions` e `Intent`. Detecta automáticamente la procedencia del lanzamiento (vía alias de Slot `SplitSlot1Activity`...`SplitSlot4Activity` o extras del intent).
- **`SplitSlot1Activity` ... `SplitSlot4Activity`**: Aliases de actividad (`<activity-alias>`) expuestos en el launcher del coche con iconos vectoriales dedicados (`ic_slot_1.xml` a `ic_slot_4.xml`).
- **`SplitWidgetProvider`**: Provider para gestionar los widgets del escritorio del vehículo.

---

## ⚠️ Dificultades técnicas y limitaciones en ROMs de vehículos

1. **Sin consola/Logcat en directo:** Al realizar pruebas en el coche sin PC conectado, el diagnóstico se visualiza en el panel *Último diagnóstico* de `MainActivity`.
2. **Restricciones de la ROM del vehículo:**
   - **`AccessibilityService` restringido:** El firmware de las unidades multimedia suele bloquear servicios de accesibilidad de terceros, impidiendo la automatización por gestos.
   - **`WindowManager` propietario:** El divisor multiventana es controlado por la ROM. Los bounds arbitrarios (ej. 25/75 o 75/25) pueden ser ignorados o romper la división en ciertas combinaciones de apps.
3. **Gestión de tareas y `launchMode`:** Al reutilizar aplicaciones en distintas combinaciones (ej. *Maps + Amazon Music* y luego *Waze + Amazon Music*), el sistema puede reutilizar tareas vivas en memoria.
4. **Ausencia de callback de carga:** Se utiliza detección con `UsageStatsManager` (evento `MOVE_TO_FOREGROUND`) o retardos de seguridad (`delay_ms`) para desencadenar la segunda ventana en el momento óptimo.

---

## 💡 Observaciones de pruebas en vehículo

- **`FLAG_ACTIVITY_LAUNCH_ADJACENT`:** Bandera fundamental al lanzar la segunda aplicación para forzar el acoplamiento en pantalla dividida.
- **Retardo óptimo (Delay):** Parámetro crítico (~600 ms suele ser ideal para parejas como *Maps + Amazon Music*).
  - *Si el retardo es muy corto:* La segunda app se abre a pantalla completa sobre la primera.
  - *Si el retardo es muy largo:* El sistema tiende a maximizar la primera app perdiendo el divisor.
- **Carga del sistema:** El tiempo óptimo varía según la carga instantánea del procesador de la pantalla del coche.

---

## 📦 Compilación

Para compilar e instalar la aplicación en el dispositivo o unidad de pruebas:

```bash
./gradlew assembleDebug
```
