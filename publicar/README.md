# Publicar una versión

1. **Sube la versión**: en `app/build.gradle.kts`, aumenta `versionName` y
   `versionCode`.
2. **Escribe las notas**: créalas en `publicar/notas-<versionName>.md`. Si no
   existe ese archivo, se publican unas notas genéricas.
3. **Lanza el flujo**: en GitHub, abre *Actions → Publicar versión → Run
   workflow*.

El flujo compila el APK, crea la etiqueta `v<versionName>` en el commit
publicado y sube el APK a la versión.

**Firma**: el secreto del repositorio `FIRMA_DEBUG_KEYSTORE` guarda, en base64,
la clave de desarrollo con la que se firman todos los APK de LinceBoard. Con
ella, cada versión se instala encima de la anterior sin perder los ajustes. Si
se borra, los APK nuevos no se podrán instalar encima de los antiguos.
