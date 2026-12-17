# DualLaunch v0.2.0 — Lanzador en pantalla dividida para unidades Android de coche

**DualLaunch** es una aplicación Android diseñada para automatizar la apertura simultánea de dos aplicaciones en modo de pantalla dividida (split screen) en pantallas multimedia de vehículos (por ejemplo, Navegación + Música), evitando tener que lanzar y acoplar manualmente las ventanas en cada trayecto.

---

## 📖 Descripción general y flujo de uso

La aplicación actúa como un centro de configuración y gestión de accesos directos:

1. **Configuración de parejas de apps:** Permite seleccionar la **App 1** (lado izquierdo o superior) y la **App 2** (lado derecho o inferior).
2. **Lanzamiento directo o mediante accesos directos:** Puedes probar la apertura en tiempo real, anclar un acceso directo en el escritorio del coche o asociar la pareja a cualquiera de los **4 Slots del cajón de aplicaciones del sistema**.
3. **Ajuste fino del comportamiento de ventana:** Incluye opciones avanzadas para ajustar banderas de Intent (`FLAG_ACTIVITY_LAUNCH_ADJACENT`, `FLAG_ACTIVITY_NEW_TASK`), modos de ventana nativos (`setLaunchWindowingMode`), permiso de sistema privilegiado (`MANAGE_ACTIVITY_TASKS`) y sincronización por eventos del sistema (`UsageStatsManager`).

---

## 🛠️ Guía detallada de controles, checks y botones (`MainActivity`)

La interfaz principal de la aplicación está dividida en **tarjetas con diseño Material Design 3 (estilo Google/Gmail)** organizadas de forma responsive en filas para pantallas horizontales de coche:

### 📱 1. Selección de Aplicaciones
- **Primera Aplicación (Izquierda / Arriba):** Selector desplegable con todas las apps instaladas en el dispositivo para elegir la primera aplicación (ej. Google Maps, Waze, Sygic).
- **Segunda Aplicación (Derecha / Abajo):** Selector desplegable para elegir la segunda aplicación (ej. Spotify, Amazon Music, Radio).

### 📌 2. Slots del Cajón de Aplicaciones
- **Asignar pareja a Slot del Cajón del Coche:** Desplegable para seleccionar el slot deseado (`Slot 1` a `Slot 4`).
- **Botón `Vincular apps al Slot seleccionado`:** Asocia la pareja de apps actual al slot seleccionado y activa el acceso directo correspondiente en el cajón de aplicaciones del vehículo con su icono vectorial dedicado (`ic_slot_1.xml` a `ic_slot_4.xml`).

### 🚀 3. Ejecución y Accesos Directos
- **Botón `Probar apertura ahora` (Acción principal):** Guarda la configuración actual y ejecuta inmediatamente la secuencia de apertura de las dos apps en pantalla dividida.
- **Botón `Guardar y crear acceso directo (anclar)`:** Guarda los parámetros y solicita al launcher del dispositivo crear un icono anclado en el escritorio con la pareja configurada.

### 🔑 4. Permisos de Uso (UsageStats)
- **Badge de estado de permiso:** Chip informativo que indica si la app dispone del permiso especial de lectura de estadísticas de uso (`CONCEDIDO` en verde o `NO CONCEDIDO` en rojo).
- **Botón `Abrir ajustes de Acceso al uso`:** Abre directamente la pantalla de ajustes de Android para autorizar el acceso al uso necesario para la detección por eventos.

### ⚙️ 5. Parámetros de Ventana y Sincronización (Opciones de Prueba)
- **Check `Usar setLaunchWindowingMode (Primary/Secondary via reflexión)`:** Utiliza métodos de `ActivityOptions` por reflexión (`WINDOWING_MODE_SPLIT_SCREEN_PRIMARY` = 3 y `WINDOWING_MODE_SPLIT_SCREEN_SECONDARY` = 4) para forzar a las apps a crearse directamente en su mitad de pantalla desde el primer frame.
- **Check `FLAG_ACTIVITY_LAUNCH_ADJACENT en 2ª app`:** Añade la bandera oficial de Android para solicitar al `WindowManager` que acople la segunda ventana al lado de la primera.
- **Check `Usar FLAG_ACTIVITY_NEW_TASK`:** Añade la bandera `FLAG_ACTIVITY_NEW_TASK` en los intents de lanzamiento.
- **Check `Añadir FLAG_ACTIVITY_MULTIPLE_TASK`:** Añade `FLAG_ACTIVITY_MULTIPLE_TASK` para permitir reutilizar instancias de tareas existentes.
- **Check `Aplicar setLaunchBounds`:** Calcula y aplica los rectángulos de límites de pantalla (`Rect`) en `ActivityOptions`.
- **Check `Dividir arriba/abajo (si no, izq./der.)`:** Cambia la división de pantalla a formato horizontal (arriba/abajo) en lugar de vertical (izquierda/derecha).
- **Check `Probar intent de split tras App 1`:** Intenta invocar acciones de intent de split nativas del firmware del vehículo (`android.intent.action.SPLIT_SCREEN`, etc.) tras iniciar la primera app.
- **Check `Registrar diagnóstico de intents/actividades`:** Inspecciona las acciones de split soportadas por la ROM del vehículo.
- **Check `Esperar evento UsageStats + extra ms (si OFF: delay fijo)`:** Activa la sincronización inteligente basada en eventos de `UsageStatsManager`.
- **Check `Esperar evento CONFIGURATION_CHANGE (en vez de FG)`:** Cambia el evento desencadenante a `CONFIGURATION_CHANGE` (tipo 5, emitido cuando el layout visual de la App 1 se adapta) en lugar de `MOVE_TO_FOREGROUND`.
- **Campo `Retardo extra (ms, 0-5000)`:** Establece los milisegundos adicionales de espera tras el evento o en modo de retardo fijo directo.

### 📊 6. Último Diagnóstico
- **Panel de texto de diagnóstico:** Muestra un informe completo del último intento de lanzamiento, incluyendo la fuente de activación (*Slot X*, *Directo/Shortcut*, *Prefs*), el modo de temporización utilizado, los tiempos exactos en ms y los eventos capturados.

---

## 🛠️ Arquitectura y componentes

- **`MainActivity`**: Interfaz principal de configuración responsive con tarjetas estilo Material Design 3.
- **`SplitLaunchActivity`**: Actividad transparente que gestiona la secuencia de apertura aplicando `ActivityOptions` e `Intent` flags.
- **`SplitSlot1Activity` ... `SplitSlot4Activity`**: Aliases de actividad (`<activity-alias>`) expuestos en el launcher del coche con iconos vectoriales dedicados.
- **`SplitWidgetProvider`**: Provider para los widgets del escritorio del vehículo.

---

## ⚠️ Limitaciones en ROMs de vehículos

1. **Sin Logcat en directo:** El diagnóstico se visualiza en el panel *Último diagnóstico* de `MainActivity`.
2. **Restricciones de firmware:** `AccessibilityService` suele estar bloqueado en pantallas de vehículos.
3. **`WindowManager` propietario:** El divisor multiventana es gestionado por la ROM de la unidad multimedia.

---

## 📦 Compilación

```bash
./gradlew assembleDebug
```
