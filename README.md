# YT Ligera — YouTube súper liviano para la tele

App Android TV (Java, **sin dependencias**: solo framework) para la TCL UnionTV
(Android 9, armeabi-v7a, 1,4 GB/RAM, `low_ram`). APK release: **23 KB**.

## Por qué es rápida donde SmartTube se demoraba

SmartTube tarda en empezar un vídeo porque resuelve el stream por su cuenta
(peticiones Innertube + token PO + SABR + manifiesto) antes de reproducir.
YouTube ya no entrega formatos directos sin token PO (verificado 2026-12-14:
`UNPLAYABLE`/`403`), así que YT Ligera separa el trabajo:

- **Explorar/buscar** lo hace esta app: nativa, en menos de ~50 MB de RAM.
  - Inicio: filas de búsqueda (Tendencias, Noticias, Música, Deportes, Tecnología).
  - Buscador con el teclado de la TV (EditText + IME del sistema).
  - Ficha de vídeo con portada grande, canal, vistas y fila de relacionados
    (endpoint `youtubei/v1/next`, incluye el formato nuevo `lockupViewModel`).
  - Datos por la API pública interna de YouTube (`youtubei/v1/search|next`), sin clave.
- **Reproducir** delega con un intent `VIEW` en la app oficial de YouTube TV
  (motor Cobalt de Google): arranca al instante, con la cuenta del usuario
  (suscripciones, historial, anuncios de la oficial).
  Si la oficial no estuviera instalada, usa `EmbedActivity` (WebView con el
  reproductor embebido `youtube-nocookie`).

Descartado tras medir en la TV: `youtube.com/tv` en WebView/navegador tardó
~20 s en pintar y consumió ~196 MB.

## Medido en la TV (2026-12-14)

- Inicio cargado: 1–2 s (antes 7 s con todas las filas a la vez; ahora progresivo).
- Búsqueda: 20 resultados en 755 ms.
- RAM de la app explorando: ~50 MB TOTAL (meminfo), frente a ~196 MB del navegador web.
- Reproducción delegada: la oficial abre el vídeo exacto y lo reproduce.

## Límites honestos de la v1

- Sin cuenta propia: no hay suscripciones/historial *dentro* de YT Ligera
  (el inicio anónimo de YouTube ya no devuelve vídeos); al reproducir manda
  la oficial, que sí va con tu cuenta.
- Resultados de búsqueda: primera página (~20); sin paginación todavía.
- "Más del canal" = buscar el canal (sin página de canal completa).
- Sin SponsorBlock ni bloqueo de anuncios (eso lo pone la oficial o nada).

## Compilar

Necesita el SDK de este entorno, donde el build-tools 35 viene parcheado en
ARM64 (aapt2/zipalign x86 no ejecutan en este Linux ARM):

```bash
./gradlew :app:assembleRelease   # sale firmada con clave debug (uso personal)
adb install -r app/build/outputs/apk/release/app-release.apk
```

`gradle.properties` fuerza `android.aapt2FromMavenOverride=/root/Android/Sdk/build-tools/35.0.0/aapt2`
y `app/build.gradle` fija `buildToolsVersion "35.0.0"` + `compileSdk 34`.

Paquete: `es.ligera.yt` · nombre en la TV: **YT Ligera** · uso personal.
