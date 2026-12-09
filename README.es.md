# Audia by DSK

**Herramientas de música con IA que se ejecutan en tu Android: separar pistas, karaoke, tempo y tonalidad, y audio a MIDI. No se sube nada.**

[English](README.md)

## Funciones
- **Abrir audio**: selector de archivos, **Compartir → Audia**, **Abrir con**, o grabar con el micrófono (el permiso solo se pide entonces). MP3, M4A/AAC, WAV, FLAC y OGG (lo que decodifique el móvil).
- **Reproductor con forma de onda**: tocar o arrastrar para ir a un punto, repetir una región, velocidad 0,5×–1,5× sin cambiar el tono.
- **Separar pistas**
  - *Completa*: voz, batería, bajo y otros (HTDemucs). La más completa y la más pesada.
  - *Karaoke*: voz + instrumental con modelos MDX-Net más ligeros (cuatro opciones, desde 28 MB), incluido uno que conserva los coros.
  - Forma de onda con un color por pista (una pista silenciada desaparece de ella), mezclador con volumen / silencio / solo, y exportación de la mezcla o de cada pista.
- **Tempo y tonalidad**: BPM y tonalidad con análisis de señal clásico (sin modelo).
- **Generar loops (experimental)**: describe un sonido y Stable Audio 3 crea un loop o sample de 5–30 s en tu dispositivo (etiquetado como generado con IA). Úsalo en las otras herramientas o guárdalo.
- **Generar efectos / SFX (experimental)**: describe un efecto de sonido (impactos, pasos, puertas, clima, máquinas, animales, ambientes…) y Stable Audio 3 SFX crea un clip de 2–30 s en tu dispositivo. El **loop continuo** opcional funde el final con el principio para que los sonidos constantes (un motor, la lluvia) se repitan sin corte. Los archivos guardados llevan tu descripción en el nombre. Si escribes la descripción en español, un modelo pequeño en el dispositivo (Opus-MT, 115 MB, opcional en Ajustes) la traduce antes al inglés para obtener mejores resultados.
- **Audio a MIDI (experimental)**: dos motores — Basic Pitch (rápido) y Dettato (multi-instrumento, lento, Apache-2.0) — con piano roll editable, transporte (reproducir, parar, bucle, mover), reproducción con sintetizador y ajustes de detección (modo melodía, sensibilidad, nota más corta, filtro de notas fantasma, detectar a partir de una pista separada). Exporta `.mid`.
- **Guardar** en `Music/Audia` como WAV o M4A (AAC) con diálogo de nombre y tasa de bits, o compartir. Español / inglés, temas claro / oscuro / OLED, color de acento a elegir.

## Capturas
<p align="center">
<img src=".github/images/es/01.jpg" width="180" />
<img src=".github/images/es/02.jpg" width="180" />
<img src=".github/images/es/03.jpg" width="180" />
<img src=".github/images/es/04.jpg" width="180" />
</p>

## Privacidad
Todo el procesamiento ocurre **en el dispositivo**. Tu audio nunca se sube. La app solo usa internet para descargar modelos de IA (bajo demanda, con SHA-256 verificado, solo con Wi-Fi por defecto). Sin anuncios, analítica ni telemetría (el inicializador de telemetría de ONNX Runtime se elimina del manifiesto).

## Modelos de IA
Los modelos **no** van en el APK ni en este repositorio. El catálogo es un dato (`app/src/main/assets/models.json`):

| Función | Modelo | Tamaño |
|---|---|---|
| Audio a MIDI | Basic Pitch / Dettato | 0,2 / 72 MB |
| Generar loops | Stable Audio 3 Small (q8) | 1,6 GB |
| Generar efectos (SFX) | Stable Audio 3 Small SFX (q8) | 1,6 GB |
| Traducción de la descripción (es → en) | Opus-MT es-en (int8) | 115 MB |
| Separar pistas (completa) | HTDemucs | 290 MB |
| Karaoke | MDX-Net 9482 / KARA / Inst Main / Inst HQ 3 | 28 / 28 / 50 / 63 MB |

Consulta [NOTICE](NOTICE) para las licencias. Motores: ONNX Runtime para Android (CPU por defecto; la aceleración XNNPACK es experimental y está desactivada) para Basic Pitch, HTDemucs y MDX-Net; y [audio.cpp](https://github.com/0xShug0/audio.cpp) (ggml, CPU) para Dettato y Stable Audio, ejecutado como proceso aparte (`libaudiocpp_cli.so`, solo arm64; se reconstruye con `scripts/build_audiocpp_android.sh`).

## Limitaciones
- Separar una canción tarda en un móvil (unos 1,25 s de proceso por cada segundo de audio con el modelo completo en un Dimensity 9300).
- Audio a MIDI funciona mejor con una melodía clara; las mezclas densas son menos precisas. Para canciones, separa antes las pistas y detecta a partir de la voz o del bajo.
- Dettato tarda unas 7 veces la duración del audio y ~2,5 GB de RAM; Stable Audio tarda unas 3 veces lo generado y ~1,3 GB (medido en un Dimensity 9300). El motor nativo necesita un móvil ARM de 64 bits.
- El audio está limitado a 10 minutos. Aún no hay exportación a FLAC ni eliminación de ruido.

## Compilar
Abre la carpeta en Android Studio y pulsa ▶, o ejecuta `./gradlew assembleDebug`. `local.properties` lo genera el IDE (`sdk.dir`).

## Publicar una versión
GitHub → Actions → **Build release APK** → Run workflow. Compila un APK y un AAB firmados (secretos `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) y los publica como `Audia.apk` y `Audia.aab`.

## Arquitectura
Kotlin + Jetpack Compose (Material 3), MVVM. `ui` pantallas y view model · `audio` decodificación, reproducción, grabación, exportación y análisis de señal · `ai` envoltorios de ONNX Runtime, pre/post-procesado y catálogo de modelos · `midi` notas, escritor de `.mid`, sintetizador y limpieza de notas · `models` descargas y almacenamiento · `settings` preferencias.

## Licencia
Apache 2.0 — ver [LICENSE](LICENSE) y [NOTICE](NOTICE). Hecho con ❤️ por [DSK](https://www.dskmusic.com/dsk_dev_redirect.php) · dskmusicapps@gmail.com
