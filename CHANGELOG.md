# Changelog

## 2.6.0 — 2026-12-15

- Interfaz en negro con verde en toda la app (fondo negro, tarjetas oscuras, acento verde vivo), sustituyendo el azul/morado/cian.
- Saludo principal solo «Buenos días» (6:00–11:59), «Buenas tardes» (12:00–19:59) o «Buenas noches» según la hora local, sin nombre ni subtítulo.
- Inicio dinámico: «Seguir escuchando» en tarjetas horizontales, «Para ti» y «Sonando ahora», con entrada escalonada ligera.
- Ecualizador animado de 5 barras en la canción que suena y en el mini reproductor; se congela al pausar.
- Mini reproductor píldora con borde verde y gesto de deslizar para anterior/siguiente; barra inferior flotante con píldora verde en la pestaña activa.
- Reproductor en negro/verde con onda animada, progreso verde y Favorito/Cola/Letra alcanzables.
- Letra tipo karaoke: línea actual grande, en blanco sobre verde oscuro, con desplazamiento suave automático.
- Temas verdes en Ajustes (Negro y verde principal, Verde neón, Verde bosque, Menta) y opción «Reducir animaciones».
- Conserva reproducción, offline, playlists, favoritos, historial, widget, Android Auto, respaldo SAF y actualizador; mismo paquete y firma, instalable encima.

## 2.5.0 — 2026-12-13

- Interfaz «Líne» azul/morada con onda animada, mini reproductor píldora y barra flotante.
- Fundido entre canciones configurable, importar/compartir playlists, respaldo automático diario SAF y Android Auto con búsqueda por voz.

## 2.4.1 — 2026-12-10

- Cabecera renovada: se quita el avatar circular D y se muestra el nombre «musicLINE» en morado.
- El acento principal de la interfaz queda morado.
- Tocar el nombre musicLINE abre ajustes y actualizaciones.
- Conserva chips, secciones, mini reproductor, barra inferior sin Premium y todas las funciones anteriores.

## 2.4.0 — 2026-12-10

- Nuevo inicio oscuro: avatar circular D y chips Todas / Música / Podcasts / Audiolibros funcionales.
- Secciones «Escuchar ahora», «Canciones que son tendencia para ti» y tarjetas horizontales «Para entrar en ritmo», con historial, favoritos, descargas y recomendaciones reales.
- Mini reproductor flotante y barra inferior Inicio / Buscar / Tu biblioteca / Crear. Sin Premium.
- Ajustes y actualizaciones accesibles desde el avatar D.
- Conserva offline, playlists, letras, ecualizador, widget, Android Auto, sincronización, diagnóstico, caché/precarga y corrección -38.

## 2.3.0 — 2026-12-09

- Arranque mucho más rápido: caché de streams resueltos con expiración, deduplicación de extracciones y pool con prioridades.
- Precarga de la siguiente canción y de los primeros resultados, con ajuste solo Wi-Fi.
- Búsqueda stale-while-revalidate, debounce y miniaturas en caché memoria/disco.
- Calidad de reproducción en línea: arranque rápido, normal o alta.
- Tiempos de búsqueda, extracción, preparación y primer audio en Diagnóstico.
- Conserva offline completo, actualizador y la corrección del error -38/0.

## 2.2.0 — 2026-12-09

- Actualizador dentro de la app por GitHub (`version.json`, APK o APK en base64, verificación SHA-256/paquete/versión e instalador de Android).
- Widget de pantalla principal con portada y controles.
- Android Auto básico con MediaBrowserService: descargas, favoritos y playlists.
- Recomendaciones «Para ti» según favoritos e historial.
- Sincronización por carpeta elegida con SAF (`musicline-sync.json`), además del respaldo JSON.
- Diagnóstico local de errores sin datos personales.
- Conserva offline completo y la corrección del error -38/0.

## 2.1.0

- Corrección del toast de error -38/0 al reproducir descargas.
- Reanudar donde ibas, cola, solo descargadas, reparar descargas, velocidad e indicador Offline/En línea.

## 2.0.0

- Renombre a musicLINE, offline completo, playlists, letras, ecualizador, temporizador, enlaces compartidos y respaldo JSON.
