# Subida a GitHub

Repo destino: `totalavance-gif/Musicline`, rama `main`.

Archivos que van a `main` (todo el contenido de esta carpeta, solo texto):

- `version.json` en la raíz — obligatorio, ahí lo busca la app.
- `releases/musicline-2.4.1.apk.b64`
- `README.md`, `CHANGELOG.md`, `SUBIDA.md`
- `AndroidManifest.xml`, `build.sh`, `src/`, `res/`, `test/`

No subir llaves de firma, contraseñas, jars, APK binario ni datos personales.

Verificación tras subir:

1. `https://raw.githubusercontent.com/totalavance-gif/Musicline/main/version.json` responde 200.
2. La misma URL con `musicline` en minúsculas responde 200 igual, porque la v2.2.0 instalada consulta esa forma. Si da 404, la app no detectará la actualización.
3. Descargar el `.apk.b64`, decodificarlo y comparar su SHA-256 con el de `version.json`.
