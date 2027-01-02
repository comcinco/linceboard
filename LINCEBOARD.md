# LinceBoard 0.9.12

Teclado para Android en español de España que predice en local, sin conexión,
la palabra que se escribe y la siguiente.

Se basa en [HeliBoard](https://github.com/Helium314/HeliBoard) 4.3-beta2
(GPL-3.0), y LinceBoard mantiene la misma licencia. Añade lo siguiente:

- **Transformador de palabras**:
  - Entrenado solo con subtítulos de películas de España.
  - Pesos int8 en `app/src/main/assets/neural`, ejecutados en Kotlin sin
    dependencias externas y con caché KV.
  - Reordena las sugerencias y predice la palabra siguiente usando el contexto
    de las frases anteriores.
- **Zonas de pulsación invisibles**: una pulsación dudosa entre dos teclas se
  asigna a la letra más probable. El margen máximo es el 20 % de la tecla vecina.
- **Burbuja redonda animada** al pulsar una tecla, y atenuación de la letra de
  la tecla pulsada.
- **Tema de color «Lince»** (grafito y ámbar), predeterminado de día y de noche.
  La barra de sugerencias lleva el mismo color que el teclado.
- **Forma de las teclas** (Apariencia): estándar, cápsula (esquinas redondeadas,
  degradado y sombra) o cristal (translúcidas con filo de luz y, con el tema
  Lince, fondo con brillo ámbar).
- **Esquinas superiores del teclado redondeadas**.
- **Icono del lince**, adaptable y también en versión monocroma.
- **Selector de tipografía de las teclas**: Nunito, Quicksand, Poppins, Inter y
  Lexend, todas con licencia OFL (`app/src/main/assets/fonts/LICENCIAS_OFL.txt`).
- **Nombre e identificador propios**: LinceBoard, `es.linceboard`.

Los cambios están en `app/src/main/java/helium314/keyboard/latin/neural/` y en
los puntos de enganche de `Suggest.kt`, `InputLogic.java`, `KeyDetector.java`,
`KeyPreviewChoreographer.java` y la pantalla de ajustes.

Compilar:

    ANDROID_HOME=/ruta/al/android-sdk ./gradlew assembleRelease

El APK sale sin firmar en `app/build/outputs/apk/release/`. Se firma con
`zipalign` y `apksigner`, como en `.github/workflows/publicar-version.yml`.

## Entrenamiento del modelo

La carpeta `entrenamiento/` contiene el proyecto con el que se entrenó y evaluó
el modelo:

- **`src/preparar.py`**: prepara el corpus.
- **`src/evaluar.py`**: banco de pruebas y modelo de n-gramas.
- **`src/transformador.py`**: entrena el transformador y lo exporta al formato
  `.tecl` de la app (`exportar-movil`).
- **`runpod/ejecutar_en_pod.sh`**: todo el proceso en una GPU de Runpod.
- **`android/`**: pruebas de la inferencia en Kotlin frente a PyTorch.
- **`docs/heliboard.md`**: plan y resultados de cada paso.
- **`registros/`**: registros del entrenamiento.

Los datos no se incluyen. Son los subtítulos de películas de España de ACTIV-ES
y OpenSubtitles v2024 `es_ES`, y `preparar.py` y `ejecutar_en_pod.sh` indican de
dónde descargarlos. Los modelos intermedios tampoco van: el modelo final está en
`app/src/main/assets/neural`.
