# Estado del trabajo — YT Ligera (para continuar en el PC)

> Última actualización: 2026-12-14 (sesión en el teléfono). Repo:
> https://github.com/fmb4910-ops/yt-ligera · rama `main`.
> Este archivo va versionado a propósito: es la fuente de verdad al retomar.

## Qué es

App Android TV en Java **sin dependencias** (solo framework) para la TCL UnionTV
(Android 9 / SDK 28, armeabi-v7a, ~1,4 GB/RAM, `low_ram=true`).
Paquete `es.ligera.yt`, nombre en pantalla **YT Ligera**. APK release ~28 KB.

Objetivo del usuario: app de YouTube **súper liviana, rápida y bonita**, con
funciones normales de YouTube, **reproducción directa al hacer clic** dentro de
la propia app (no delegar en la oficial), y **memoria de vídeos vistos** para
mostrar sugerencias tipo YouTube.

## Estado de la TV al parar (no tocar sin permiso)

- Último uso: quedó abierto el reproductor embebido de la app con un vídeo de
  noticias (RTVE) iniciado en pruebas. Desde el mensaje «espera… no uses la tele»
  **no se ha hecho ningún ADB**.
- Conexión (puede cambiar por DHCP; despertar la TV con el mando si no responde):
  `adb connect 192.168.100.51:5555`. Detalle de la TV en `~/tv/registro-2026-12-10.md`.
- Instalado en la TV: YT Ligera v1.2 (release, 28 KB), la oficial
  `com.google.android.youtube.tv` 5.30.340 y **no** SmartTube (desinstalado;
  el usuario lo quitó porque tardaba mucho en empezar los vídeos).
- El token MCP de OmarchyTV (`~/.config/omarchytv/token`) dio `unauthorized`
  (revocado) al comprobarlo el 2026-12-14; por ADB sí se puede trabajar.

## Probado y verificado en la TV (2026-12-14)

1. **Datos sin clave**: `youtubei/v1/search` y `youtubei/v1/next` (cliente WEB,
   clave pública de navegador) funcionan anónimos. Búsqueda: 20 resultados en 755 ms.
   El parseo cubre `videoRenderer` (búsqueda) y el formato nuevo
   `lockupViewModel` (relacionados del endpoint `next`).
2. **Inicio anónimo por browse (`FEwhat_to_watch`)**: devuelve 0 vídeos en 2026.
   Por eso el inicio son filas-búsqueda (Tendencias/Noticias/Música/Deportes/Tecnología),
   que cargan progresivo en 1–3 s.
3. **Reproducción directa por extracción Innertube**: bloqueada por YouTube sin
   token PO (`UNPLAYABLE` en WEB/TVHTML5, 400 en ANDROID, 403 en ANDROID_TV).
4. **`youtube.com/tv` en navegador/WebView**: ~20 s hasta pintar y ~196 MB.
   Descartado.
5. **Delegar en la oficial** (intent VIEW): funciona y arranca rápido, pero el
   usuario exigió reproducción directa al clic → quedó como botón secundario
   («Abrir en la app oficial») y respaldo.
6. **Player embebido (la vía actual de reproducción directa)**:
   - Navegación directa a `youtube-nocookie.com/embed/...` → **Error 153**
     (también con User-Agent de escritorio).
   - **Arreglo que funciona**: página envolvente HTML con iframe, cargada con
     `loadDataWithBaseURL("https://www.youtube-nocookie.com/", …)`, `origin=`
     coincidente y UA de Chrome de escritorio. El vídeo **suena dentro de la app**
     (capturas en el teléfono: `/root/tv/capturas/yt-ligera-*.png` de sesiones previas).
   - Tiempo hasta primer frame: `pageFinished` ≈ 5,6–7,1 s tras el clic.
   - RAM reproduciendo: ~172 MB TOTAL (WebView) frente a ~50 MB explorando.
7. **Historial**: `HistoryStore` (SQLite local). OJO: el SQLite de Android 9 de
   esta TV es anterior a 3.24 → la sintaxis upsert `ON CONFLICT … DO UPDATE` da
   `near "ON": syntax error` (error visto en logcat). Ya sustituido por
   UPDATE+INSERT. **Pendiente de verificar de punta a punta** tras ese arreglo
   (reproducir → volver → debe aparecer fila «Seguir viendo» y marca «✓ Visto»).
8. **Posición de reproducción**: el guardado periódico por postMessage
   (`info.currentTime` con `enablejsapi=1`) **no llegó a confirmarse**
   (nunca saltó el log `player suena/visto`). Sin verificar, probablemente no funciona.

## A medias / pendiente (en este orden)

1. **Calidad recordada, sin límite** (petición expresa del usuario, sustituye
   al «720p máximo» anterior):
   - Hecho en UI: botón «Calidad: …» en la cabecera (`MainActivity.pickQuality`),
     guarda la elección en SharedPreferences (`auto|highres|hd1080|hd720|large|medium`)
     y `playDirect` pasa el extra `prefQ` a `EmbedActivity`.
   - **No hecho**: `EmbedActivity` ignora `prefQ` y todavía fuerza 720p
     (`&vq=hd720` en la URL + `setPlaybackQuality('hd720')` cada 3 s).
   - Plan: reescribir el player con la **API oficial de iframe**
     (`youtube.com/iframe_api` + `YT.Player`), aplicar `prefQ` en `onReady` y
     `onStateChange(playing)`, quitar el tope si es `auto`, y leer
     `getCurrentTime()/getPlaybackQuality()` por polling fiable (esto también
     arregla el punto 2).
2. **Verificar historial/sugerencias de punta a punta** tras el arreglo de
   `record()`: reproducir algo, volver, comprobar filas «Seguir viendo»,
   «Porque has visto…», «Más de {canal}» y el distintivo «✓ Visto».
   Probar también que al reabrir un vídeo continúa desde `last_pos_ms`.
3. **Vídeo trabado** (reporte del usuario, sin diagnosticar): el embebido en
   WebView se entrecorta en esta TV. Hipótesis a probar en la TV:
   códec VP9 decodificado por software (CPU débil), calidad adaptativa alta,
   y peso del WebView. Probar: misma prueba con calidad forzada 480p/360p
   para aislar CPU vs red; mirar `dumpsys media.codec` en reproducción.
   Si el embebido no da para más, la salida sería reproductor nativo
   (ExoPlayer) resolviendo streams estilo SmartTube (fork/recorte de
   `yuliskov/SmartTube`), asumiendo su arranque más lento.
4. Paginación de resultados de búsqueda (hoy solo primera página, ~20).
5. Página de canal completa («Más del canal» hoy es buscar el canal).

## Limitaciones honestas (decididas, no olvidos)

- Sin cuenta dentro de la app: no hay suscripciones/historial de la cuenta
  Google (el inicio anónimo ya no existe); las sugerencias salen del historial
  **local**. La cuenta solo entra si se usa el botón «Abrir en la app oficial».
- Algunos vídeos no permiten embedding (errores 101/150 del player): para esos,
  salir y usarlos desde la ficha (l pulsación larga / botón oficial).
- Sin SponsorBlock ni bloqueo de anuncios.
- Interacción: **clic (OK) = reproducir**; **mantener OK = ficha** con detalles
  y relacionados.

## Compilar

En el teléfono (ARM) hizo falta forzar el aapt2 ARM64 pre-parcheado del SDK:
en `gradle.properties` está
`android.aapt2FromMavenOverride=/root/Android/Sdk/build-tools/35.0.0/aapt2`
y `buildToolsVersion "35.0.0"` en `app/build.gradle`.
**En un PC x86 esa ruta no existirá: quitar la línea del override** (y el
`buildToolsVersion` si molesta) y usar un SDK normal.

```bash
./gradlew :app:assembleRelease   # firmada con clave debug (uso personal)
adb install -r app/build/outputs/apk/release/app-release.apk
```

Requisitos: JDK 17, Gradle 8.11.1 (wrapper incluido), AGP 8.7.3,
`compileSdk/targetSdk 34`, `minSdk 24`. Sin dependencias Maven más allá de AGP.

## Archivos en el teléfono (no están en GitHub)

- `/root/tv/yt-ligera-1.1.apk` y `/sdcard/Download/yt-ligera-1.1.apk`:
  **ojo, son la v1.1 antigua** (reproducción delegada, sin historial).
  La v1.2 actual solo está en `app/build/outputs/apk/release/app-release.apk`
  y en la TV; recompilar en el PC antes de distribuir.
- `/root/tv/registro-2026-12-10.md`: registro de la TV (OmarchyTV, ADB, fixes).
- Este `ESTADO.md` es el continuación-de-trabajo para el PC.
