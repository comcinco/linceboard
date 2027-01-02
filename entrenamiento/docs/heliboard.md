# Integrar el transformador en HeliBoard

Análisis del código de HeliBoard (commit `1063863`, 15-11-2026) para meter el
modelo `transformador_base` como modelo de lenguaje del teclado.

## Cómo sugiere palabras HeliBoard

```
InputLogic  (hilo de fondo: InputLogicHandler, HandlerThread propio)
  └─ Suggest.getSuggestedWords()                         suggestions/Suggest.kt
       ├─ sin letras tecleadas → getNextWordSuggestions()   (predicción; con caché por contexto)
       └─ con letras           → DictionaryFacilitatorImpl.getSuggestionResults()
                                   └─ por cada diccionario (main, history, user, contacts, emoji…)
                                        Dictionary.getSuggestions(composedData, ngramContext, …)
                                          └─ main: BinaryDictionary → código nativo C++ (JNI)
                                   └─ junta todo en SuggestionResults (ordenado por score entero)
```

- **El motor nativo** (heredado del teclado AOSP, en `app/src/main/jni`) hace dos
  cosas a la vez: el **modelo espacial** (qué teclas estaban cerca de tu dedo,
  incluido el deslizamiento) y un **modelo de lenguaje sencillo** (frecuencias y
  bigramas del diccionario `main_es.dict`).
- **El contexto** llega en `NgramContext`, limitado a **3 palabras anteriores**
  (`MAX_PREV_WORD_COUNT_FOR_N_GRAM = 3`).
- **Los candidatos** son `SuggestedWordInfo` con un `score` entero. Las sugerencias
  de todos los diccionarios se mezclan ordenando por ese número.
- Ya viene con diccionario español (`assets/dicts/main_es.dict`).

## Dónde encaja el transformador

Recomiendo **no sustituir** el motor nativo, sino **combinarlo**:

1. **Predicción de la siguiente palabra (sin letras tecleadas).** Aquí el motor
   nativo solo tiene bigramas. El transformador propone sus mejores palabras
   directamente. Punto de entrada: `getNextWordSuggestions()` en `Suggest.kt`.
2. **Mientras se escribe una palabra.** El motor nativo sigue generando
   candidatos, porque es el que sabe de teclas cercanas y de deslizamiento, algo
   que nuestro modelo no ve. El transformador **reordena** esos candidatos según
   el contexto y añade completados que falten. Punto de entrada: el final de
   `DictionaryFacilitatorImpl.getSuggestionResults()`, antes de devolver
   `SuggestionResults`.
3. **Puntuación combinada.** Algo como
   `score_final = score_nativo + peso · log P_transformador(palabra | contexto)`.
   El `peso` hay que calibrarlo en el móvil, porque el `score` nativo no tiene
   escala documentada. Se deja como ajuste en la configuración del teclado.

Detalles que hay que respetar:

- **Minúsculas y signos.** El modelo trabaja en minúsculas y sin puntuación. Hay
  que pasar el contexto a minúsculas y dejar que HeliBoard aplique las mayúsculas
  después, como ya hace (`capitalizeAndAddTrailingSingleQuotes`).
- **Una inferencia por palabra, no por letra.** La distribución depende solo del
  contexto, que no cambia mientras se teclea la palabra: se calcula una vez y se
  guarda en caché por `NgramContext`, igual que hace HeliBoard con
  `nextWordSuggestionsCache`. Al teclear letras solo se filtra por prefijo.
- **Solo para español.** Se activa cuando el idioma principal es `es`.
- **Más contexto, más adelante.** El modelo admite hasta 48 palabras, pero
  `NgramContext` solo da 3. Para empezar basta; luego se puede leer más texto
  con `RichInputConnection.getTextBeforeCursor()`.

## Cómo ejecutar el modelo en el móvil

| Opción | Tamaño añadido al APK | Requisitos | Trabajo | Velocidad esperada |
|---|---|---|---|---|
| **A. ONNX Runtime** (`onnxruntime-android` 1.32.0) | ~36 MB de librería por arquitectura (arm64) + 35 MB de modelo | Sube `minSdk` de 21 a 24 (Android 7). Binario precompilado: no apto para F-Droid | Poco | Rápida |
| **B. Inferencia propia en Kotlin** | Solo el modelo (35 MB) | Ninguno | Medio (~200 líneas) | Estimada en 50-100 ms por palabra; hay que medirla |
| **C. Inferencia propia en C++** dentro de la librería nativa de HeliBoard | Solo el modelo | Ninguno; HeliBoard ya compila C++ con el NDK | Más | Estimada en ~10 ms por palabra |

**Recomendación: empezar por B.** No añade dependencias, mantiene Android 5+ y
se puede comprobar aquí mismo, comparando sus resultados con los de PyTorch.
Si en el móvil resulta lenta, se pasa el mismo algoritmo a C (opción C).

## Licencias y publicación

- HeliBoard es **GPL-3.0**. Los cambios tienen que ser GPL-3.0, lo que ya encaja
  con el proyecto.
- **ACTIV-ES es GPL-2.0** y **OpenSubtitles** (OPUS) pide citar la fuente. Antes
  de publicar el modelo hay que revisar si un modelo entrenado con esos datos
  puede distribuirse con el teclado.
- **`AI_USAGE.md` de HeliBoard prohíbe los pull requests generados por IA.** Esto
  se hace en un **fork propio**. Si algún día quieres proponerlo a HeliBoard, lo
  tendrías que presentar tú, entendiendo el código y avisando de que hubo ayuda
  de IA.

## Plan de trabajo

1. ✅ **Inferencia en Kotlin (opción B)**, hecha y comprobada:
   - `android/ModeloNeuronal.kt`: Kotlin puro, sin dependencias de Android,
     paquete `helium314.keyboard.latin.neural`. Lee el formato `.tecl`, que se
     genera con `src/transformador.py exportar-movil`:
     `modelos/transformador_base.tecl`, 23,3 MB (int8 con una escala por fila)
     más `modelos/transformador_base_vocab.txt`.
   - `android/Prueba.kt` y `android/comparar_con_pytorch.py`: prueba con 1000
     contextos reales del conjunto de prueba, de como mucho 3 palabras (lo que
     da HeliBoard).
     - Frente a PyTorch con los mismos pesos int8: 100 % de sugerencias iguales,
       diferencia máxima de log-probabilidad de 0,00002.
     - Frente al modelo sin cuantizar: la misma 1ª sugerencia en el 99,0 % de
       los casos y las mismas 3 en el 97,3 %.
   - Velocidad en la JVM de este servidor, con 1 hilo: 73 ms por contexto
     (mediana). En un móvil puede ser 1,5-3 veces más lento. Se calcula una vez
     por palabra en el hilo de fondo de HeliBoard. Si hace falta, se puede
     repartir la multiplicación entre varios núcleos o pasar a C (opción C).
2. ✅ **Entorno de Android y compilación de HeliBoard sin cambios**: hecho.
   - SDK en `/home/user/herramientas/android-sdk` (2,9 GB con el NDK). Se
     instala así:
     ```bash
     # command-line tools de dl.google.com, luego:
     android --no-metrics --sdk=$ANDROID_HOME sdk install \
       "ndk;28.0.13004108" "platforms;android-37.0" "build-tools;37.0.0" "platform-tools"
     echo "sdk.dir=$ANDROID_HOME" > local.properties
     ./gradlew assembleDebug
     ```
     Con la nueva "Android CLI", `sdkmanager --licenses` ya no registra las
     licencias; hay que instalar los paquetes con `android sdk install`.
   - Compila en 2 min 45 s. Resultado: `HeliBoard_4.3-beta2-debug.apk`
     (27 MB, las 4 arquitecturas), copiado en
     `apk/HeliBoard_4.3-beta2-sin-cambios-debug.apk`. Su paquete es
     `helium314.keyboard.debug`, así que se instala junto a un HeliBoard normal
     sin sustituirlo.
3. ✅ **Modelo neuronal dentro de HeliBoard**: hecho, en la rama
   `teclado-neuronal-es` del clon `/home/user/helium314/heliboard`. Los cambios
   no están confirmados con commit; el parche completo (sin el modelo) está en
   `android/heliboard-neuronal-es.patch`.
   - **Archivos nuevos** en `latin/neural/`:
     - `ModeloNeuronal.kt`: la inferencia.
     - `FusionNeuronal.kt`: cómo se mezclan las sugerencias. Es Kotlin puro y se
       prueba en la JVM con `android/PruebaFusion.kt`.
     - `PredictorNeuronal.kt`: carga, caché y unión con HeliBoard.
     - El modelo va en `assets/neural/`.
   - **Cambios en HeliBoard**: `Suggest.kt` (2 puntos de entrada),
     `LatinIME.onCreate`, los ajustes y los textos (inglés y español).
   - **Siguiente palabra**. Se mezclan las palabras del modelo y las del motor
     nativo con clave = peso · log P + bonificación:
     - +2 nats para las del historial, el diccionario personal o los contactos;
     - +0,5 para las del diccionario principal.
     - La mejor predicción del historial del usuario queda siempre entre las 3
       primeras.
     - La caché de `getNextWordSuggestions` conserva las predicciones nativas,
       porque el autocorrector compara sus puntuaciones.
   - **Mientras se escribe**. Clave = puntuación nativa / 10⁶ + peso · log P / 15:
     una unidad nativa equivale a unos 15 nats.
     - Se añaden hasta 3 completados del modelo con p ≥ 0,1 %, que nunca quedan
       los primeros: así no se autocorrige a algo que el motor nativo no propuso.
     - Después se reparten las puntuaciones originales en el nuevo orden, así
       que los umbrales del autocorrector ven la misma escala de siempre.
     - Emojis, atajos y números no se juzgan y el modelo no los sube.
   - **Ajustes** (Corrección de texto):
     - "Predicción neuronal (español)", activada por defecto.
     - "Influencia del modelo neuronal", del 10 al 200 %.
     - Solo actúa si el idioma principal es `es`. El modelo se carga en segundo
       plano la primera vez; hasta entonces, o si falla, el teclado funciona
       como siempre.
   - **Comprobaciones**:
     - Compila sin errores.
     - `PruebaFusion.kt` pasa 9 de 9 casos:
       - "tal ve…" → *vez*; "no lo ve…" → *ves*; "no me gus…" → *gusta*;
       - una palabra exacta tecleada no se cambia;
       - un completado del modelo nunca queda primero;
       - el historial del usuario se ve.
     - Los tests de HeliBoard (Robolectric) no se han podido ejecutar: Maven
       Central respondía 429 (demasiadas peticiones) al descargar Robolectric.
       Además, `InputTest.kt` ya no compila en el HeliBoard original (commit
       `1063863`), sin relación con estos cambios.
   - **APK**: `apk/HeliBoard_4.3-beta2-neuronal-es-debug.apk` (54 MB; el modelo
     va sin comprimir).
4. ✅ **Probado en el móvil**: funciona bien. Pasar la influencia del 100 % al
   200 % apenas se nota. Es lo esperado: en la predicción el orden ya lo decide
   casi todo el modelo, y mientras se escribe solo cambia el orden de
   candidatos muy igualados.
5. ✅ **Contexto completo con caché K/V**.
   - **Medida previa** (Python, 6000 casos, acierto entre las 3 primeras):

     | Contexto | Acierto |
     |---|---|
     | 3 palabras | 27,9 % |
     | La frase entera | 29,4 % |
     | Frase y anteriores, hasta 47 posiciones | 31,6 % |

     El modelo se entrenó con frases seguidas de los subtítulos (ventanas de 48
     posiciones con `<s>` entre frases), así que aprovecha lo dicho antes.
   - **Texto**: `InputLogic.getSuggestedWords` lee 600 caracteres antes del
     cursor. Salen de la caché de 1024 de `RichInputConnection`, sin pedírselos
     a la app, y se pasan a `PredictorNeuronal.ponerTextoAntes`. Solo se guardan
     en memoria.
     - `TextoNeuronal.tokens` pasa el texto a minúsculas, se queda con las
       palabras y pone `<s>` en cada `. ! ? …` o salto de línea.
     - Se quita la palabra que se está escribiendo. Si la última palabra no
       coincide con la del `NgramContext`, se vuelve al contexto de antes.
   - **Caché K/V** (`ModeloNeuronal.avanzar` y `EstadoNeuronal`): solo se
     calculan las posiciones nuevas. Las multiplicaciones se reparten entre
     hasta 4 núcleos y cada fila de pesos se lee una vez para todas las
     posiciones.
   - **Dos ventanas desfasadas** (`InferenciaIncremental`): avanzan a la vez.
     - Cuando una se llena (48 posiciones), vuelve a empezar desde la última
       palabra y se usa la otra, que tiene al menos 24. Así no hay parones.
     - La primera versión, con una sola ventana, tenía picos de 400 ms cada 16
       palabras al recalcular.
     - Si el cursor salta, se recalculan las últimas 16 posiciones.
   - **Resultados** de `android/PruebaIncremental.kt`, que simula escribir 600
     frases de prueba seguidas (4307 palabras):
     - **Acierto** entre las 3 primeras: **29,6 %**, frente al **25,9 %** con 3
       palabras sobre las mismas palabras.
     - La caché da exactamente lo mismo que calcular desde cero (diferencia 0).
     - Las ventanas largas (de 13 a 48 posiciones) dan las mismas 3 sugerencias
       que PyTorch en el 100 % de los casos (`android/verificar_ventanas.py`).
     - **Tiempo por palabra en este servidor**:

       | Hilos | Mediana | p95 | Máximo |
       |---|---|---|---|
       | 4 | 15,9 ms | 22,5 ms | 74 ms |
       | 1 | 51,6 ms | 84 ms | 294 ms |

       Con la versión anterior, que recalculaba todo en cada palabra, eran
       73 ms de mediana con 1 hilo.
   - `android/PruebaTexto.kt`: 4 de 4 casos de separación en frases correctos.
   - APK: `apk/HeliBoard_4.3-beta2-neuronal-es-contexto-debug.apk`.
6. ✅ **Zonas de pulsación invisibles** (`latin/neural/ZonasNeuronales.kt` y
   `AjusteTeclas.kt`, llamado al final de `KeyDetector.detectHitKey`).
   - **Probabilidad de cada letra siguiente**: se suman las probabilidades de
     las palabras del vocabulario que empiezan por lo tecleado. Las vocales con
     tilde cuentan para su tecla. Se mezcla un 10 % uniforme para no descartar
     ninguna letra.
   - **Elección**: entre las teclas de letra cercanas, la de mayor
     log P(letra) − d²/(2σ²), con σ = 0,4 tamaños de tecla y d la distancia al
     centro. Una tecla solo puede quitarle a su vecina un 20 % de su ancho o
     alto, así que tocando bien dentro siempre sale esa tecla.
   - **Qué no cambia nunca**: el espacio, el borrado, las mayúsculas y los
     símbolos. Tampoco actúa fuera del español ni con el ajuste desactivado.
   - **Datos al día**: el predictor publica las probabilidades junto con el
     texto anterior a la palabra. Al tocar, se comparan los últimos 100
     caracteres con el texto en caché de `RichInputConnection`
     (`getCachedTextBeforeCursor`, sin pedirlo a la app). Si no coinciden,
     porque se escribe más rápido de lo que calcula el modelo, ese toque no
     recibe ayuda.
   - **Ajuste**: "Zonas de pulsación adaptativas", activado por defecto.
   - **Prueba** `android/PruebaZonas.kt` (QWERTY español simulado): 9 de 9
     casos correctos.
     - "muchas gr" con el toque al 10 % dentro de la *s* da *a*; al 40 % o en
       el centro da *s*.
     - "no sé lo qu" con el toque al 15 % dentro de la *w* da *e*.
     - "tengo hamb" con el toque al 10 % dentro de la *f*, fila de abajo, da *r*.
     - Sin información, con otro contexto o en la barra espaciadora no cambia
       nada.
     - Calcular la distribución cuesta 0,5 ms en el peor caso.
   - **APK**: `apk/HeliBoard_4.3-beta2-neuronal-es-zonas-debug.apk`.
7. ✅ **Burbuja de pulsación fluida** (como en el vídeo de referencia de Gboard,
   analizado a 60 fotogramas por segundo).
   - **Forma**: burbuja redonda (`res/drawable/keyboard_key_feedback_burbuja.xml`)
     de 1,45 anchos de tecla, centrada una fila por encima de la tecla. Sustituye
     al rectángulo de los estilos Material y Rounded.
   - **Entrada** (`KeyPreviewChoreographer`): sale de la tecla subiendo 0,35 altos
     de tecla, crece del 70 al 100 % y pasa de 40 a 100 % de opacidad en 110 ms,
     con la curva de desaceleración de Material.
   - **Salida**: se desvanece y encoge al 85 % en 80 ms.
   - **Tecla pulsada**: mientras se ve la burbuja, su letra se atenúa al 35 %
     (`KeyboardView.isKeyLabelDimmed`, activado en `MainKeyboardView`).
   - **Sin comprobar a la vista**: aquí no hay virtualización y no puede
     ejecutarse un emulador de Android; solo se ha comprobado que compila.
   - **APK**: `apk/HeliBoard_4.3-beta2-neuronal-es-burbuja-debug.apk`.
8. **Propuestas de estilo** (`docs/maquetas/estilos.png`): Brisa (sin bordes),
   Cápsula (teclas redondeadas con relieve) y Cristal (translúcido con
   degradado). Pendiente de que el usuario elija.
9. ✅ **LinceBoard 0.9**.
   - **Nombre**: LinceBoard en el icono, los ajustes y el corrector. Los textos
     sobre el proyecto de datos de gestos siguen diciendo HeliBoard, porque ese
     proyecto es de HeliBoard.
   - **Identificador**: `es.linceboard` (la compilación de depuración es
     `es.linceboard.debug`). Se instala junto a HeliBoard, no encima.
   - **Versión**: versionName 0.9. Se mantiene versionCode 4301 porque las
     migraciones de ajustes de HeliBoard comparan con él.
   - **Tema de color «Lince»**: grafito #1F2227 con acento ámbar #F0A23B. Es el
     tema predeterminado de día y de noche.
   - **Tipografía de las teclas** (Apariencia): del sistema, Nunito, Quicksand,
     Poppins, Inter o Lexend. Son OFL y están en `assets/fonts` con
     `LICENCIAS_OFL.txt`; las variables se fijaron a un grosor legible. Una
     fuente cargada desde archivo tiene prioridad.
   - **Muestra**: `docs/maquetas/tipografias.png`.
   - **Parche completo**: `android/linceboard.patch` (sin assets).
   - **APK**: `apk/LinceBoard_0.9-debug.apk`.
10. ✅ **Formas de tecla, esquinas e icono**.
    - **Opción «Forma de las teclas»** (`keyboard/FormaTeclas.kt`):
      - estándar;
      - cápsula: radio de 12 dp, degradado suave y sombra inferior de 2 dp;
      - cristal: blanco translúcido al 9 % con un filo del 14 %.
    - **Teclas afectadas**: normales, de función, barra espaciadora e intro. Las
      ventanas emergentes de teclas mantienen su forma.
    - **Bordes**: al elegir cápsula o cristal se activan los bordes, porque hace
      falta su separación entre teclas.
    - **Fondo con cristal y el tema Lince**: grafito con brillo ámbar arriba a la
      izquierda. Se aplica por la misma vía que una imagen de fondo.
    - **Esquinas superiores del teclado** redondeadas a 20 dp, con un
      `ViewOutlineProvider` sobre `main_keyboard_frame`.
    - **Tema Lince**: la barra de sugerencias va en el color del fondo
      (`stripIgualFondo`).
    - **Icono adaptable** del lince sobre #1D1A39. Los iconos clásicos se generan
      a partir de él. Muestra: `docs/maquetas/icono.png`.
    - **Sin comprobar a la vista**: solo se ha comprobado que compila, porque no
      hay emulador.
    - **APK**: `apk/LinceBoard_0.9-formas-debug.apk`.
11. ✅ **0.9.1**.
    - **Símbolos de las esquinas**: con cápsula o cristal, la pista de la esquina
      superior derecha y los puntos suspensivos de la inferior se desplazan
      hacia dentro 0,38 veces el radio (unos 4,6 dp), para que no queden fuera
      de la curva.
    - **Teclas emergentes** (al mantener pulsada una tecla) con la forma elegida:
      - panel de esquinas de 16 dp: degradado con filo oscuro en cápsula,
        translúcido con filo de luz en cristal;
      - la tecla elegida se resalta con el color de acento y esquinas de 10 dp;
      - el panel de la tecla intro se deja como estaba.
    - **Versión**: versionName 0.9.1, versionCode 4302. Las migraciones de
      HeliBoard llegan hasta 4201, así que no se ejecuta ninguna.
    - **APK**: `apk/LinceBoard_0.9.1-debug.apk`.
12. ✅ **LinceBoard 0.9.3: palabras pegadas, barra espaciadora y burbuja.**
    - **Palabras pegadas** (`latin/neural/PalabrasJuntas.kt`): cuando lo tecleado
      no está en el vocabulario, se compara, como en un canal ruidoso, con:
      - una sola palabra: la mejor corrección, la mejor palabra a medio escribir,
        o una palabra desconocida (−10 − 1 por letra);
      - dos palabras sin espacio: hasta 3 primeras partes por log P en contexto y,
        para cada una, la mejor segunda palabra según log P(· | contexto +
        primera) menos el coste de las erratas.
      - Costes de errata, en nats: tecla vecina 2, otra letra 3,5, letra de más o
        de menos 3, letras cambiadas 2,5, tilde que falta 0,4. El espacio olvidado
        cuesta 2,5.
      - Se divide si gana por ≥ −1. No se dividen las formas verbo + pronombre
        («abandonarlas») ni los adverbios en -mente.
      - En `PredictorNeuronal` se añade la división: primera si la ventaja es
        ≥ 3 (se autocorrige), segunda si es menor (solo sugerencia).
    - **Medida** (`android/PruebaJuntas.kt`, 1000 casos de cada tipo con frases
      de prueba, `registros/prueba_juntas.log`):
      - dos palabras pegadas, la segunda con errata en 3 de cada 4 casos: acierta
        el 78 %;
      - palabra con errata: no se divide en el 100 %;
      - palabra a medio escribir: no se divide en el 99,6 %;
      - palabra bien escrita que el modelo no conoce: no se divide en el 96,9 %.
      - Con ventaja ≥ 3 (las que se autocorrigen) hay 518 aciertos y 31 errores.
      - Tarda unos 6 ms más, con una o dos pasadas del modelo de una palabra.
    - **Barra espaciadora** (estilo Estándar): en Android 8 o superior se usa
      `drawable-v26/btn_keyboard_spacebar_base.xml`, con un margen del 25 % arriba
      y abajo, así que la barra medía la mitad de la tecla. Ahora el margen es del
      4 % y el radio 14 dp, así que mide un 92 % de la tecla, casi el doble. En la
      versión para Android anterior, el margen baja de 9,5 dp a 1 dp.
    - **Burbuja**: `ALTURA_BURBUJA` pasa de 1,0 a 1,3 alturas de tecla.
    - **README** nuevo para la página del proyecto.
    - **Versión**: 0.9.2 no se publicó, porque la barra no cambiaba en Android 8 o
      superior. Sale como versionName 0.9.3, versionCode 4304. **APK**:
      `apk/LinceBoard_0.9.3-debug.apk`.
13. ✅ **LinceBoard 0.9.4: lupa del cursor.**
    - `keyboard/LupaCursor.kt`: al mover el cursor con la barra espaciadora
      (`onHorizontalSpaceSwipe` → MOVE_CURSOR) se muestra una burbuja en forma de
      píldora con las 12 letras de cada lado del cursor, sin pasar de línea. El
      cursor va en el color de la tecla de acción. Se oculta al levantar el dedo
      (`onEndSpaceSwipe`) y al cerrar el teclado.
    - Un teclado no puede leer los píxeles de la app, así que dibuja el texto que
      le da `getTextBeforeCursor`/`getTextAfterCursor`, con la tipografía del
      teclado.
    - La posición sale de `CursorAnchorInfo`: el teclado ya pedía las
      actualizaciones con CURSOR_UPDATE_MONITOR y ahora LatinIME implementa
      `onUpdateCursorAnchorInfo`. La burbuja va encima del cursor, sin bajar de la
      parte de arriba del teclado. Si la app no informa, va centrada sobre el
      teclado.
    - La vista se añade a `android.R.id.content` de la ventana del teclado, como
      las burbujas de las teclas. No recibe toques.
    - Versión 0.9.4, versionCode 4305.
14. ✅ **LinceBoard 0.9.5: lupa suave, teclas emergentes y alturas.**
    - **Lupa**:
      - Al llegar texto nuevo se calcula cuántas letras se ha movido el cursor.
        El texto empieza desplazado el ancho de esas letras y se anima hasta 0
        (140 ms, desaceleración). Si llega otro paso a media animación, se suma
        al desplazamiento que queda.
      - La posición se anima igual.
      - El texto se desvanece en los bordes con un `LinearGradient`.
    - **Panel de tecla mantenida** (`FormaTeclas.panelEmergente`):
      - Usa siempre el color de la burbuja (`KEY_PREVIEW_BACKGROUND`, opaco),
        esquinas de 24 dp y una elevación de 6 dp.
      - La tecla elegida lleva el color de acento con las mismas esquinas.
    - **Alturas** (`Settings.PREF_ALTURA_BURBUJA` = 1,3 y
      `PREF_ALTURA_EMERGENTE` = 0,4, en alturas de tecla, con deslizadores en
      Apariencia):
      - `KeyPreviewChoreographer` coloca la burbuja a esa altura;
      - `MainKeyboardView.showPopupKeysKeyboard` sube el panel esa fracción de la
        altura de la tecla.
    - El APK se llama `LinceBoard_<versión>.apk`, sin «-debug».
    - Versión 0.9.5, versionCode 4306.
15. ✅ **LinceBoard 0.9.6: configuración «Lince» (propuesta 1).**
    - **Tema de la configuración** (`latin/utils/Theme.kt`):
      - esquema oscuro fijo con los colores del tema Lince (`ColoresLince`);
      - tipografía Poppins 400/500/600 en `res/font`, con licencia OFL y sin el
        espaciado extra entre letras de Material.
    - **Pantalla principal** (`MainSettingsScreen.kt`):
      - cabecera con el icono, el nombre y la versión, sin flecha de volver (se
        añade el parámetro `cabecera` a `SearchSettingsScreen`);
      - una tarjeta de estado: activo, sin elegir o sin activar. Su botón permite
        probar el teclado con un campo de texto, elegirlo (`showInputMethodPicker`)
        o activarlo (ajustes de idioma de Android). Se vuelve a comprobar en
        `ON_RESUME`;
      - las secciones, en una cuadrícula de dos columnas con su icono en ámbar.
    - **Apariencia** (`AparienciaLince.kt`):
      - `TecladoMuestra` dibuja un teclado con Compose, con los colores del tema
        (`KeyboardTheme.coloresDeTema`), la forma y la tipografía. Queda fijo
        arriba;
      - selectores con miniaturas para el tema (más una opción «Más», que abre el
        selector de siempre con los temas propios), la forma de las teclas y la
        tipografía;
      - debajo, el resto de ajustes de apariencia.
    - **Capturas**: se han comprobado con una prueba de Robolectric en modo de
      gráficos nativo, que no está en el repositorio. Maven Central devolvía 429,
      así que se usó el espejo `maven-central.storage-download.googleapis.com`
      con un script de inicio de Gradle.
    - Se arregla `InputTest.kt`, que no compilaba (`mainKeyboardView!!`).
    - Versión 0.9.6, versionCode 4307.
16. ✅ **LinceBoard 0.9.7: vista previa real y correcciones del usuario.**
    - **Vista previa** (`TecladoReal.kt`): un `MainKeyboardView` de verdad, que no
      responde a los toques. Se construye con `KeyboardLayoutSet` y el tema actual,
      y se reconstruye con cada cambio de ajustes (`SettingsActivity.prefChanged`).
      Antes se vacía la caché de teclados y tipografías y se inicializa
      `AccessibilityUtils`, porque sin el servicio del teclado `setKeyboard` fallaba.
    - **Correcciones del usuario** (`neural/CorreccionesUsuario.kt`):
      - Guarda pares «tecleado → palabra» con dos recuentos: elegida y rechazada.
        Neto = elegida − 2·rechazada. Se guardan en `files/correcciones/<idioma>.tsv`,
        con un máximo de 3000 entradas.
      - Cuándo se aprende (`InputLogic`):
        - **Elegida**: el usuario toca una sugerencia distinta de lo tecleado.
        - **Rechazada**: el usuario deshace una autocorrección (`revertCommit`) o toca
          lo tecleado cuando iba a autocorregirse.
        - No aprende en modo incógnito. Se borra con `clearUserHistoryDictionary`.
      - Cómo se usa:
        - En `reordenar`, si el neto es > 0, la palabra va primera. Con neto ≥ 2 va
          como `KIND_WHITELIST`, así que se autocorrige.
        - Si la primera sugerencia está rechazada, baja a la segunda posición, y
          `Suggest` no autocorrige a ella.
    - **Peso personal** (`FusionNeuronal`):
      - Al escribir se suma `BONO_PERSONAL_ESCRITURA` = 1,5 nats a las palabras
        del historial, del diccionario personal y de los contactos.
      - En la siguiente palabra, `BONO_PERSONAL` pasa de 2 a 3, y la mejor
        palabra personal queda entre las 2 primeras (antes, entre las 3).
    - Versión 0.9.7, versionCode 4308.
17. ✅ **LinceBoard 0.9.8: versión normal, sin «debug».**
    - Se quita el sufijo `.debug` del paquete, que pasa a ser `es.linceboard`, y se
      borra `app/src/debug`, que solo cambiaba los nombres de los proveedores.
    - Se publica la variante `release`:
      - tiene `BuildConfig.DEBUG = false`, así que no aparecen los ajustes de
        depuración;
      - usa las mismas reglas de R8 que antes (`dontoptimize.pro`).
    - Clave nueva `CN=LinceBoard`, alias `linceboard`, RSA 4096, con huella
      `cd8054c4…a496c`. Fuera del repositorio. El secreto `FIRMA_LINCEBOARD` tiene
      el formato `contraseña:almacén en base64`.
    - Al cambiar de paquete, Android la trata como una aplicación nueva: hay que
      desinstalar la anterior. Los ajustes se pasan con la copia de seguridad.
    - Versión 0.9.8, versionCode 4309.
18. ✅ **LinceBoard 0.9.9: actualizaciones desde GitHub** (`settings/Actualizador.kt`).
    - **Búsqueda**:
      - consulta `GET api.github.com/repos/comcinco/linceboard/releases/latest`
        (con `User-Agent: LinceBoard`), y compara `tag_name` con `VERSION_NAME`
        número a número;
      - automática al abrir la pantalla principal de ajustes, como mucho cada 24 h,
        salvo que `actualizar_automatico` esté desactivado. También se puede buscar
        a mano desde *Acerca de*.
    - **Descarga**: a `cache/actualizacion/`, siguiendo a mano las redirecciones
      a `objects.githubusercontent.com`.
    - **Comprobaciones**: el paquete es el mismo, el versionCode es mayor y las
      huellas SHA-256 de los certificados son iguales a las de la app instalada.
    - **Instalación**: con una sesión de `PackageInstaller`. El resultado llega a
      `ReceptorInstalacion`, que no se exporta. Si Android pide confirmación
      (`STATUS_PENDING_USER_ACTION`), se abre su diálogo. En Android 8 y posteriores,
      la primera vez se pide el permiso de instalar aplicaciones desconocidas.
    - **Permisos nuevos**: `INTERNET` y `REQUEST_INSTALL_PACKAGES`. La red solo se
      usa desde los ajustes, nunca desde el servicio del teclado. El README y la
      tarjeta de estado se han corregido para decirlo.
    - Versión 0.9.9, versionCode 4310.
19. ✅ **LinceBoard 0.9.10: corrección por canal ruidoso y teclado flotante.**
    - **Modelo de erratas común** (`neural/CanalErratas.kt`): se extrae de
      `PalabrasJuntas` (sin cambiar los resultados: la prueba da lo mismo con la
      versión anterior). Añade `costeEscribiendo(tecleado, candidata)`, que cuenta
      como gratis lo que falta por escribir.
    - **Orden mientras se escribe** (`FusionNeuronal.ordenarCanal`):
      - clave = peso · log P − λ · coste de la errata + bono personal +
        0,3 · puntuación nativa (en nats). Lo que no tiene log P (emojis, varias
        palabras…) va detrás.
      - **Medida** (`android/PruebaCorreccion.kt`, 1500 erratas en frases de
        `datos/test.txt`; las candidatas son las palabras del vocabulario con coste
        ≤ 9): λ = 0 acierta el 47,3 %, λ = 1 el 91,5 %, λ = 2 el 96,2 % y λ = 3 el
        96,9 % (el máximo, 97,1 %, está en 3,5). Se usa **λ = 3**.
        Registro: `registros/prueba_correccion.log`.
    - **Palabras juntas**:
      - con ventaja > 0 la división va primera (en el centro);
      - solo con ventaja ≥ 3 es `KIND_WHITELIST` y se autocorrige;
      - si no, `Suggest` no autocorrige (`PredictorNeuronal.esDivisionDudosa`).
    - **Teclado flotante** (ya venía de HeliBoard: tecla FLOATING o pulsación larga
      en la coma):
      - al arrastrar el asa a menos de 40 dp del borde de abajo, se ilumina con
        el color de acento;
      - al soltar, se envía `TOGGLE_FLOATING_WINDOW`, y se guarda una posición
        flotante un poco más arriba para la próxima vez.
    - Versión 0.9.10, versionCode 4311.
20. ✅ **LinceBoard 0.9.11: teclado flotante.**
    - El hueco bajo la barra espaciadora era la franja de la barra de navegación, que
      el sistema pasa a `MainKeyboardView` como relleno. Flotando, un
      `OnApplyWindowInsetsListener` lo deja a 0; al volver a su sitio se quita.
    - `InputView`: flotando, el contorno redondea las cuatro esquinas.
    - Asa (`main_keyboard_frame.xml`): una línea de 40 × 4 dp (`asa_flotante.xml`) en
      una franja de 22 dp, en lugar de los dos iconos.
      - Arrastrar mueve el teclado.
      - Un toque muestra u oculta cuatro marcas en L (`MarcaEsquina`, color de acento).
    - Cada marca cambia el tamaño dejando fijo el borde contrario (guarda la posición y
      `setFloatingSize`, luego `reloadKeyboard`).
    - Versión 0.9.11, versionCode 4312.
21. ✅ **LinceBoard 0.9.12: marcas de las esquinas por fuera del teclado flotante.**
    - Flotando, `InputView` es 14 dp más grande por cada lado y `main_keyboard_frame`
      lleva ese margen. La posición guardada sigue siendo la del teclado.
    - Las marcas van en ese margen. `KeyboardSwitcher.updateInsets` solo añade el
      margen a la zona táctil mientras se ven las marcas
      (`FloatingKeyboardUtils.margenTactil`).
    - Al mostrar las marcas, si el teclado toca un borde, se aparta lo justo.
    - Versión 0.9.12, versionCode 4313.
