# Contexto Técnico: Automatización de Pantalla Dividida en ZQ9109 (BMW F31)

Documento de referencia con todos los hallazgos, comandos ADB y estado actual del proyecto **MyDualLaunch** (`com.example.myduallaunch`) sobre la unidad multimedia **ZQ9109 (Android 14, resolución 1920x720)**.

---

## 1. Conexión ADB y Depuración

* **Puerto y conexión:** El puerto `5555` permite obtener la IP y establecer la conexión ADB TCP/IP (`adb connect <IP>:5555`), pero en esta unidad **es necesario mantener el cable USB conectado** para operar de forma estable.
* **Cierre limpio de sesión:**
  * Desconectar desde Ubuntu: `adb disconnect`
  * Retirar el cable USB con normalidad.
  * *(Opcional)* Cerrar el puerto TCP en la unidad: `adb tcpip 0` (si se ejecuta, se perderá el acceso por IP hasta volver a habilitarlo con cable).

---

## 2. Habilitación del `AccessibilityService` en Android 14

* **Servicio:** `com.example.myduallaunch/com.example.duallaunch.DualLaunchAccessibilityService`
* **Problema inicial:** Al ejecutar directamente `settings put secure enabled_accessibility_services ...`, Android 14 bloqueaba y limpiaba la clave devolviendo `null` (manteniendo `accessibility_enabled` en `1`), debido a la restricción de ajustes restringidos para apps instaladas fuera de Play Store.
* **Solución que sí funcionó:** Conceder previamente `ACCESS_RESTRICTED_SETTINGS` vía `appops` antes de registrar el servicio:

```bash
adb shell appops set com.example.myduallaunch ACCESS_RESTRICTED_SETTINGS allow
adb shell settings put secure enabled_accessibility_services com.example.myduallaunch/com.example.duallaunch.DualLaunchAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

* **Verificación:**
```bash
adb shell settings get secure accessibility_enabled
adb shell settings get secure enabled_accessibility_services
adb shell dumpsys accessibility | grep -i -E "duallaunch|Enabled services|Bound services|Binding services|Crashed" -C 2
```
* **Resultado confirmado:**
  * `Bound services`: `Dual Launch Accesibilidad` (capacidades `9`, eventos `TYPE_WINDOW_STATE_CHANGED`, `TYPE_WINDOW_CONTENT_CHANGED`).
  * `Enabled services`: `com.example.myduallaunch/com.example.duallaunch.DualLaunchAccessibilityService`.
  * `Crashed services`: vacío.
  * *Nota:* No tiene declarado `canRequestFilterKeyEvents` (necesario si en el futuro se quisiera interceptar eventos del mando iDrive).
  * *Nota:* Si tras reiniciar la radio el servicio desaparece, habrá que reaplicar `appops` y `settings put`.

---

## 3. Eventos, Intents y Acciones Probadas que NO Funcionan

### Intents estándar de split (todos devuelven `0 matches`)
* `android.intent.action.SPLIT_SCREEN`
* `android.intent.action.WINDOW_SPLIT`
* `android.intent.action.TOGGLE_SPLIT_SCREEN`
* `android.settings.SPLIT_SCREEN_SETTINGS`
* `com.android.systemui.action.SPLIT_SCREEN`

### Acciones de Accesibilidad y Flags
* **`performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)`:** Devuelve siempre `result=false` en esta ROM.
* **`FLAG_ACTIVITY_LAUNCH_ADJACENT` (en `pkg2`):** Por sí solo **no inicia** una sesión de pantalla dividida desde cero (`multiWindowBefore=false` -> `multiWindowAfter=false`). Solo coloca una ventana en el lado adyacente si el modo multi-ventana ya está activo manualmente.
* **Estado actual del servicio de accesibilidad:** Aunque está conectado y recibe `TYPE_WINDOW_STATE_CHANGED`, actualmente actúa solo como observador pasivo sin efecto real sobre el split.

---

## 4. Hallazgos en Pruebas en el Coche y Logs (`DualLaunchDiag`)

### Comportamiento en tiempo de ejecución
* **Falso positivo en `Status=SUCCESS`:** En múltiples ejecuciones, la app registra `Status=SUCCESS` aunque `multiWindowAfter=false`.
* **Carrera / robo de foco de Maps:** Al lanzar `pkg1` (`com.google.android.apps.maps`) y luego `pkg2` (`com.amazon.mp3` o `com.Project100Pi.themusicplayer`), Maps pasa a background y vuelve a `MOVE_TO_FOREGROUND` pocos milisegundos después, tapando a la segunda app.
* **Reinicio de proceso:** En una de las pruebas el PID de `MyDualLaunch` cambió de `17282` a `30828` (reconectando el servicio de accesibilidad) justo tras abrir `com.android.quicksplitscreen`.
* **Launchers detectados en la ROM:** `com.bmw4.launcher2`, `com.stradaos.launcher`, entre otros (`bmw03`, `bmw1`, `bmw2`, `ID801`–`ID803`, `benznew`, `benz2`, `audi1`).

### Análisis de `com.android.quicksplitscreen`
* Es un **Launcher3 / Quickstep** modificado por la ROM.
* No expone receptores ni acciones públicas de split en su manifiesto (`dumpsys package`).
* **Única actividad útil invocada con éxito por ADB:**
  ```bash
  adb shell am start -n com.android.quicksplitscreen/.QuickStepRecentsActivity
  ```
  Abre la vista de aplicaciones recientes (equivalente al botón de dos rectángulos superpuestos).
* También se observó en logs la clase interna `com.android.quicksplitscreen.view.AppResolveInfoDialog` cuando se abre el selector de apps para dividir pantalla.

### Análisis de volcados UI (`recents.xml` y `recents_split_dialog.xml`)
Ambos archivos (5,2 KB cada uno, capturados con `uiautomator dump`) resultaron ser **idénticos** (no se llegó a capturar el diálogo de split en el segundo volcado).

* **Resolución de pantalla:** `[0,0][1920,720]`
* **Etiquetas semánticas:** Todos los nodos tienen `text=""` y `content-desc=""` (no se puede buscar por texto).
* **Nodos clicables identificados:**
  * `com.android.quicksplitscreen:id/iv_icon` — `bounds="[908,132][1012,236]"` (centro aprox. **`x=960, y=184`**). Icono de la tarjeta principal en el carrusel `rv_quick_recent` (`clickable="true"`, `NAF="true"`).
  * `com.android.quicksplitscreen:id/iv_photo` — `bounds="[384,236][1536,668]"` (tarjeta principal) y `[1596,236][1920,668]` (segunda tarjeta).
  * `com.android.quicksplitscreen:id/ib_clean` — `bounds="[1816,120][1880,184]"`. Botón de limpiar recientes (**evitar** en cualquier automatización).

---

## 5. Próximos Pasos Sugeridos

1. **Corregir la evaluación de éxito en `MyDualLaunch`:** No marcar `SUCCESS` cuando `multiWindowAfter=false` y evitar reintentar `GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN` si ya devolvió `false`.
2. **Probar el paso intermedio `QuickStepRecentsActivity`:**
   * *Hipótesis simple:* Lanzar `pkg1` (Maps) -> `QuickStepRecentsActivity` -> `pkg2` (Amazon Music / TheMusicPlayer) para comprobar si evita el robo de foco de Maps.
   * *Automatización por Accesibilidad (si la hipótesis simple no activa el split):* Usar `DualLaunchAccessibilityService` para detectar `QuickStepRecentsActivity` y pulsar `com.android.quicksplitscreen:id/iv_icon` vía `ACTION_CLICK` (o fallback `dispatchGesture` en `960, 184`).
3. **Si se necesita un segundo volcado real:** Repetir `uiautomator dump` *después* de pulsar manualmente el icono `iv_icon` en la pantalla de recientes para capturar el diálogo `AppResolveInfoDialog`.