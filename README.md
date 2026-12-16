# musicLINE

App Android personal para buscar y escuchar música, con interfaz oscura tipo app de música y motor de extracción **NewPipeExtractor** de Team NewPipe. No está afiliada a YouTube ni a Google y no usa marca ni recursos de YouTube Music.

## Versión actual

- **musicLINE 2.6.0** (`versionCode 9`)
- Paquete interno: `com.daniel.musicpipe`
- Android mínimo: 8.0 (`minSdk 26`)
- Tamaño APK: 1578243 bytes
- SHA-256 APK: `3502bdd295d49259c26497b3b6f080fb39830ae2315915abcca39107f1253ac2`

## Actualizaciones dentro de la app

La app consulta `version.json` en la raíz de este repositorio. El campo `apkUrl` apunta a `releases/musicline-2.6.0.apk.b64`, un APK codificado en base64 porque la publicación se hace con herramientas de texto. musicLINE lo descarga, lo decodifica en streaming, verifica SHA-256, paquete y versión, y abre el instalador de Android. Android siempre pide confirmación del usuario; no hay instalación silenciosa.

Nota de nombre de repo: la v2.2.0 instalada consulta `raw.githubusercontent.com/totalavance-gif/musicline/main/version.json` en minúsculas, aunque el repo se llama `Musicline`. Tras subir hay que verificar que la URL en minúsculas responda 200; si no, la app instalada no detectará la actualización.

Para publicar una versión nueva hay que subir el APK/base64, actualizar `version.json` con `versionName`, `versionCode`, `apkUrl`, `sha256`, `sizeBytes`, `changelog`, `mandatory`, `minSupportedVersionCode` y `publishedAt`, conservando el mismo paquete y la misma firma para actualizar encima.

## Novedades 2.6.0 — negro con verde

- Interfaz en negro con verde, saludo «Buenos días / Buenas tardes / Buenas noches» según la hora (solo el saludo).
- Inicio dinámico con Seguir escuchando, Para ti y Sonando ahora; ecualizador animado y entrada escalonada ligera.
- Mini reproductor deslizable para anterior/siguiente, barra inferior con píldora verde, letra tipo karaoke.
- Temas verdes y opción de reducir animaciones en Ajustes.

## Novedades 2.5.0

- Interfaz «Líne» azul/morada, fundido configurable, importar/compartir playlists, respaldo automático SAF y Android Auto con búsqueda por voz.

## Novedades 2.4.1 — cabecera musicLINE

- Fuera el avatar D: la cabecera muestra el nombre «musicLINE» en morado y el acento principal queda morado.
- Tocar el nombre abre ajustes y actualizaciones.

## Novedades 2.4.0 — nuevo inicio

- Inicio oscuro con avatar D, chips Todas / Música / Podcasts / Audiolibros y chip activo verde.
- Secciones «Escuchar ahora», tendencias y tarjetas horizontales «Para entrar en ritmo».
- Barra inferior Inicio / Buscar / Tu biblioteca / Crear, sin Premium.

## Novedades 2.3.0 — velocidad

- Caché de streams resueltos con expiración; repetir canciones no re-extrae.
- Deduplicación de extracciones y pool con prioridades: lo tocado va primero.
- Precarga de la siguiente canción y de los primeros resultados.
- Búsqueda y miniaturas en caché; resultados guardados al instante.
- Calidad de arranque rápido/normal/alta y tiempos en Diagnóstico.

## Funciones

- Búsqueda y reproducción con NewPipeExtractor.
- Offline completo con descargas, pausa/reanudar, calidad y solo Wi-Fi.
- Playlists, favoritos, historial, letras, ecualizador, normalización, aleatorio, repetir y temporizador.
- Widget de pantalla principal y Android Auto básico.
- Recomendaciones «Para ti», sincronización por carpeta SAF y respaldo JSON.
- Actualizador por GitHub y diagnóstico local sin datos personales.

## Código fuente incluido

Este repositorio incluye manifiesto, Java, recursos XML, `build.sh` y una prueba del actualizador. No incluye jars de dependencias, iconos PNG, APK binario, llaves de firma ni datos personales; por eso el fuente publicado está incompleto para compilar tal cual sin descargar dependencias e iconos. Las dependencias usadas son NewPipeExtractor v0.27.1, nanojson, jsoup, jsr305, protobuf-javalite y Rhino.

## Monitor de NewPipeExtractor

La versión del extractor integrada en musicLINE está registrada en `extractor-version.txt` (actualmente `v0.27.1`). El workflow `.github/workflows/check-newpipe-extractor.yml` revisa a diario (14:17 UTC) la última release de TeamNewPipe/NewPipeExtractor y también se puede correr a mano desde la pestaña Actions. Si sale una versión nueva, crea un issue en este repositorio avisando, sin duplicar avisos ya abiertos. El monitor solo avisa: no actualiza el APK ni `version.json` automáticamente; actualizar el extractor requiere compilar y publicar una nueva musicLINE y luego cambiar `extractor-version.txt`.

## Licencia

NewPipeExtractor se distribuye bajo la **GNU General Public License v3.0 o posterior**. musicLINE, al usarlo, también se distribuye bajo GPLv3.
