# ProAudioRack Studio

Rack de audio para Android 10+ (probado solo el motor DSP en PC; ver "Estado").

## Compilar en GitHub
1. Crea un repositorio y sube el CONTENIDO de esta carpeta a la raíz
   (incluida la carpeta oculta `.github`).
2. Pestaña **Actions** → **Build APK** (si no arranca sola: **Run workflow**).
3. Al terminar, descarga el artefacto **ProAudioRack-Studio-APK** e instala el `.apk`.

Si `.github` no se sube desde el teléfono: **Add file → Create new file**, escribe
`.github/workflows/build-apk.yml` como nombre y pega el contenido del archivo.

## Cadena de audio
AI Auto-EQ → Subgraves → EQ 31 → Enhancer → Crystalizer → Crossover → AGC → Limitador

El AGC va antes del limitador (en pantalla aparece como módulo 8) para que no pase de -0.3 dBFS.
Los interruptores 1-8 siguen la numeración de pantalla; el 9 es el maestro.

## Controles
Perillas: arrastra arriba/abajo; doble toque restablece. EQ: desliza el dedo para dibujar la curva.

## Límites conocidos
- Captura global: Android no silencia la app original. Usa SALIDA ALARMA y baja el volumen multimedia.
  Algunas apps bloquean la captura.
- Exporta WAV y M4A (AAC). Android no trae codificador MP3.
- La salida "TV" se reconoce por HDMI o por el nombre del dispositivo Bluetooth; no usa la nube ThinQ.
- Sin controles en la pantalla de bloqueo.
- El anti-feedback puede confundir una nota sostenida con un acople: déjalo apagado para música.

## Estado
- Motor DSP: compilado y medido en PC.
- Código Android (UI, reproductor, captura, convertidor): sin compilar; la primera
  compilación real es la de GitHub Actions.
