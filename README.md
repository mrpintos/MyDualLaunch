# DualLaunch — Lanzador en pantalla dividida para unidades Android de coche

**DualLaunch** es una aplicación para Android diseñada para automatizar la apertura de dos aplicaciones simultáneas en modo de pantalla dividida (split screen) en pantallas multimedia de vehículos (por ejemplo, Navegación + Música), evitando tener que lanzar y acoplar manualmente las ventanas en cada trayecto.

---

## 🚀 Características principales

- **Accesos directos y Widgets personalizados:** Permite crear accesos directos anclados en el launcher y widgets de escritorio con parejas de aplicaciones configuradas.
- **Panel de pruebas e inspección:** Ajuste configurable en tiempo real de banderas de Intent (`FLAG_ACTIVITY_LAUNCH_ADJACENT`, `FLAG_ACTIVITY_NEW_TASK`, `FLAG_ACTIVITY_MULTIPLE_TASK`), retardos (delay en ms), proporciones de pantalla y división vertical/horizontal.
- **Diagnóstico integrado sin PC:** Debido a la falta de Logcat en vivo durante la conducción, la app almacena un informe completo del último intento (`last_diag_summary` en `SharedPreferences`), visible directamente en la pantalla principal (`MainActivity`).

---

## 🛠️ Arquitectura y componentes

- **`MainActivity`**: Interfaz de configuración donde se seleccionan las dos aplicaciones a vincular, los parámetros de prueba (flags, proporciones, tiempos) y se generan los accesos directos/widgets.
- **`SplitLaunchActivity`**: Actividad transparente encargada de ejecutar la secuencia de lanzamiento de la pareja de aplicaciones aplicando los flags de `ActivityOptions` y `Intent` con el retardo establecido.
- **`SplitWidgetProvider`**: Provider para gestionar los widgets del escritorio del vehículo.

---

## ⚠️ Dificultades técnicas y limitaciones en ROMs de vehículos

1. **Sin consola/Logcat en directo:** Al realizar pruebas sin un ordenador conectado, el flujo se diagnostica guardando métricas y estados en la interfaz mediante el panel *Último diagnóstico*.
2. **Restricciones de la ROM del vehículo:**
   - **`AccessibilityService` restringido:** El firmware de la unidad multimedia suele capar los servicios de accesibilidad de terceros, imposibilitando la automatización por gestos o detección activa de ventanas.
   - **`WindowManager` propietario:** El divisor multiventana está gestionado por el sistema del fabricante. Los bounds arbitrarios (ej. 25/75 o 75/25) pueden ser ignorados o causar estados encadenados impredecibles.
3. **Gestión de tareas y `launchMode`:** Cuando dos accesos directos comparten una aplicación (por ejemplo, *Maps + Amazon Music* y posteriormente *Waze + Amazon Music*), el sistema puede reutilizar la tarea previa en memoria.
4. **Ausencia de callback de carga:** Android no notifica cuando una app ha finalizado su renderizado inicial. Por ello, la segunda ventana se desencadena tras un retardo calibrado (`delay_ms`).

---

## 💡 Observaciones de pruebas en vehículo

- **`FLAG_ACTIVITY_LAUNCH_ADJACENT`:** Es la bandera clave al lanzar la segunda aplicación para forzar el acoplamiento en pantalla dividida.
- **Retardo óptimo (Delay):** Es un parámetro crítico (~600 ms suele ser el valor óptimo para parejas como *Maps + Amazon Music*).
  - *Si el retardo es muy corto:* La segunda app se abre a pantalla completa sobre la primera.
  - *Si el retardo es muy largo:* El sistema tiende a maximizar la primera app perdiendo el foco del divisor.
- **Carga del sistema:** El tiempo óptimo puede variar según la carga de trabajo y rendimiento instantáneo de la unidad multimedia.

---

## 📦 Compilación

Para compilar e instalar la aplicación en el dispositivo o unidad de pruebas:

```bash
./gradlew assembleDebug
```
