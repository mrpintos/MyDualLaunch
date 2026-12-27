# DualLaunch v1.0.0 — Lanzador en pantalla dividida para unidades Android de coche

**DualLaunch** es una aplicación Android diseñada para automatizar la apertura simultánea de dos aplicaciones en modo de pantalla dividida (split screen) en pantallas multimedia de vehículos (por ejemplo, Navegación + Música), evitando tener que lanzar y acoplar manualmente las ventanas en cada trayecto.

---

## 📖 Descripción general y flujo de uso

La aplicación actúa como un centro de configuración y gestión de accesos directos:

1. **Configuración de parejas de apps:** Permite seleccionar la **App 1** (lado izquierdo o superior) y la **App 2** (lado derecho o inferior).
2. **Lanzamiento directo o mediante accesos directos:** Puedes probar la apertura en tiempo real, anclar un acceso directo en el escritorio del coche o asociar la pareja a cualquiera de los **4 Slots del cajón de aplicaciones del sistema**.
3. **Sincronización por Acceso al Uso (UsageStats):** Detecta automáticamente cuándo la primera aplicación se dibuja en pantalla y lanza la segunda aplicación en pantalla dividida en el momento exacto.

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

### 🔑 5. Permisos de Accesibilidad (Opcional)
- **Badge de estado del servicio:** Indica si el servicio de accesibilidad opcional está habilitado o no en el sistema.

### ⚙️ 6. Parámetros de Ventana y Sincronización (Opciones de Prueba)
- **Check `FLAG_ACTIVITY_LAUNCH_ADJACENT en 2ª app`:** Añade la bandera oficial de Android para solicitar al `WindowManager` que acople la segunda ventana al lado de la primera.
- **Check `Usar FLAG_ACTIVITY_NEW_TASK`:** Añade la bandera `FLAG_ACTIVITY_NEW_TASK` en los intents de lanzamiento.
- **Check `Aplicar setLaunchBounds`:** Calcula y aplica los rectángulos de límites de pantalla (`Rect`) en `ActivityOptions`.
- **Check `Esperar evento UsageStats + extra ms (si OFF: delay fijo)`:** Activa la sincronización inteligente basada en eventos de `UsageStatsManager`.
- **Campo `Retardo extra (ms, 0-5000)`:** Establece los milisegundos adicionales de espera tras el evento o en modo de retardo fijo directo (recomendado: 300 ms).

### 📊 7. Último Diagnóstico
- **Panel de texto de diagnóstico:** Muestra un informe completo del último intento de lanzamiento.

---

## 🛠️ Arquitectura y componentes

- **`MainActivity`**: Interfaz principal de configuración responsive con tarjetas estilo Material Design 3.
- **`SplitLaunchActivity`**: Actividad transparente que gestiona la secuencia de apertura aplicando `ActivityOptions` e `Intent` flags.
- **`SplitSlot1Activity` ... `SplitSlot4Activity`**: Aliases de actividad (`<activity-alias>`) expuestos en el launcher del coche con iconos vectoriales dedicados.
- **`DualLaunchAccessibilityService`**: Servicio opcional de accesibilidad.
- **`SplitWidgetProvider`**: Provider para los widgets del escritorio del vehículo.

---

## 📦 Compilación

```bash
./gradlew assembleDebug
```
