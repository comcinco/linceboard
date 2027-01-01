# Publicar una versión

1. **Sube la versión**: en `app/build.gradle.kts`, aumenta `versionName` y
   `versionCode`.
2. **Escribe las notas**: créalas en `publicar/notas-<versionName>.md`. Si no
   existe ese archivo, se publican unas notas genéricas.
3. **Lanza el flujo**: en GitHub, abre *Actions → Publicar versión → Run
   workflow*.

El flujo compila el APK, crea la etiqueta `v<versionName>` en el commit
publicado y sube el APK a la versión.

**Firma**: el secreto del repositorio `FIRMA_LINCEBOARD` guarda la clave con la
que se firman los APK de LinceBoard desde la 0.9.8, en una sola línea:
`contraseña:almacén en base64`. Con ella, cada versión se instala encima de la
anterior sin perder los ajustes. Si se pierde, los APK nuevos no se podrán
instalar encima de los antiguos. La huella pública está en el flujo
(`FIRMA_ESPERADA`).
