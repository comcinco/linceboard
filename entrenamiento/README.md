# Banco de pruebas: predicción de teclado en español

Mide lo bien que un motor de predicción acierta la palabra que se escribe,
la siguiente y las correcciones, con la barra de 3 sugerencias de un teclado móvil.
El objetivo es comparar cualquier motor (diccionario, n-gramas, transformador)
con las mismas reglas.

## Uso

```bash
python3 src/preparar.py          # genera datos/train_*.txt y datos/test.txt
python3 src/evaluar.py --n 5000  # evalúa y escribe resultados.json
```

Solo usa Python estándar, sin dependencias ni GPU. Necesita unos 5 GB de RAM
y tarda unos minutos.

## Qué se mide

| Métrica | Qué significa |
|---|---|
| Siguiente palabra | Antes de teclear nada, ¿está la palabra correcta entre las sugerencias? |
| Tras 1 o 2 letras | Lo mismo tras teclear las primeras letras |
| Ahorro de pulsaciones | El usuario teclea y toca la sugerencia en cuanto aparece. Porcentaje de pulsaciones ahorradas |
| Corrección | Se mete una errata realista y se comprueba si el motor recupera la palabra. Tipos de errata: tecla vecina en QWERTY español, tilde olvidada, letra de menos, letra de más, letras cambiadas |

## Resultados (5000 palabras de prueba)

La prueba usa subtítulos de 18 películas españolas que no se usan para entrenar.
Resultados completos en `resultados.md` y `resultados.json`.

| | Solo frecuencia (14 M) | Trigramas, ACTIV-ES (0,9 M) | Bigramas (14 M) | Trigramas (14 M) | 4-gramas (14 M) |
|---|---|---|---|---|---|
| Siguiente palabra (en las 3) | 10 % | 25 % | 22 % | 27 % | 28 % |
| Tras 1 letra (en las 3) | 42 % | 60 % | 58 % | 62 % | 62 % |
| Ahorro de pulsaciones | 36 % | 46 % | 47 % | 49 % | 49 % |
| Corrección (acierta la 1ª) | 83 % | 87 % | 87 % | 87 % | 87 % |
| Palabras desconocidas | 2 % | 5 % | 2 % | 2 % | 2 % |

- Multiplicar por 15 los datos mejora poco (de 25 % a 28 % en la siguiente palabra).
  Los n-gramas llegan pronto a su techo: es el punto de partida que un
  transformador tendría que superar.
- Con más datos, el 4-grama ya supera ligeramente al trigrama.
- Con más vocabulario, el modelo conoce más palabras, pero también hay más
  palabras parecidas con las que confundir una errata, sobre todo con las tildes.

## Fuentes de datos

Solo subtítulos en español de España:

- **ACTIV-ES** (Francom, Hulden y Ussishkin, 2014; GPL-2): subtítulos de 183
  películas españolas, procedentes de OpenSubtitles.org. 18 de ellas son la prueba.
- **OpenSubtitles v2024, variante es_ES** (OPUS, Lison y Tiedemann, 2016): 3540
  títulos, la mayoría películas y series extranjeras subtituladas en español de
  España. Unos 13 millones de palabras. Se descarga de
  `https://object.pouta.csc.fi/OPUS-OpenSubtitles/v2024/raw/es_ES.zip` y se
  descomprime en `datos/crudo/opensubtitles/`.

Ningún título de la prueba está en el entrenamiento: se comprueba por código IMDb
y, además, se quitan las frases largas idénticas a alguna de la prueba.

## Limitaciones

- **Las películas no son chats.** Faltan abreviaturas ("q", "xq"), emojis y el
  vocabulario de mensajería.
- **La corrección es más fácil que en la realidad.** Se descartan las erratas que
  forman otra palabra válida (por ejemplo "casa" → "cada").
- **Las erratas son sintéticas.** Se aplica una por palabra.

## Transformador

`src/transformador.py` es un transformador pequeño a nivel de palabra, como los
modelos de lenguaje de los teclados móviles. Con una sola pasada calcula la
probabilidad de cada palabra del vocabulario como siguiente palabra. De esa
distribución salen las tres tareas: las más probables (siguiente palabra), las
más probables que empiezan por lo tecleado (completado) y la probabilidad que
usa el corrector.

| Configuración | Parámetros | Vocabulario | Contexto | Para qué |
|---|---|---|---|---|
| `mini` | 3 M | 20 000 palabras | 32 palabras | Comprobar en CPU que todo funciona |
| `base` | ~25 M | 32 000 palabras | 48 palabras | Tamaño propuesto para el móvil (unos 25 MB en int8) |

```bash
python3 -m venv .venv && .venv/bin/pip install numpy torch onnx onnxruntime onnxscript

# CPU, prueba rápida (40 min)
.venv/bin/python src/transformador.py entrenar --config mini --minutos 40

# GPU (una RTX 4090 o A100 alquilada; se detecta sola y usa bf16)
.venv/bin/python src/transformador.py entrenar --config base --epocas 3 --lote 256 --lr 1e-3

# Comparar con el 4-grama en el mismo banco de pruebas
.venv/bin/python src/evaluar.py --n 5000 --ngramas 4 \
    --transformador modelos/transformador_base.pt --salida resultados_transformador

# Exportar para el móvil: ONNX y ONNX cuantizado a int8, más el vocabulario
.venv/bin/python src/transformador.py exportar modelos/transformador_base.pt
```

El ONNX se puede ejecutar en Android con ONNX Runtime. La idea es integrarlo
en HeliBoard, que es la base elegida para el teclado.
Entrada: los códigos de las palabras del contexto, empezando por `<s>` (código 1).
Salida: una puntuación para cada palabra del vocabulario.

### Resultado de la versión mini (CPU, 40 minutos, 2 pasadas por los datos)

Resultados completos en `resultados_transformador.md`.

| | 4-gramas (14 M) | Transformador mini |
|---|---|---|
| Siguiente palabra (en las 3) | 28,1 % | 26,6 % |
| Tras 1 letra (en las 3) | 62,0 % | 61,0 % |
| Ahorro de pulsaciones | 49,4 % | 47,8 % |
| Corrección (acierta la 1ª) | 87,3 % | 87,1 % |
| Tamaño | 4,4 GB de RAM en este prototipo | 5,6 MB (ONNX int8) |

Con 3 M de parámetros y 40 minutos de CPU se queda a 1-2 puntos del 4-grama,
ocupando cientos de veces menos. Es un modelo muy pequeño y solo ha visto los
datos dos veces. La configuración `base`, entrenada en GPU, es la que
debería superar al 4-grama.

### Resultado de la versión base (Runpod, RTX 4090, 2,8 minutos)

Entrenada con `runpod/ejecutar_en_pod.sh`, que descarga los datos en el Pod,
comprueba que son idénticos a los locales (`runpod/md5_datos.txt`), entrena,
evalúa y exporta. Coste total en Runpod: 0,31 $. Resultados en
`resultados_transformador_base.md` y registros en `registros/`.

| | 4-gramas (14 M) | Transformador mini | Transformador base |
|---|---|---|---|
| Siguiente palabra (en las 3) | 28,1 % | 26,6 % | **29,4 %** |
| Tras 1 letra (en las 3) | 62,0 % | 61,0 % | **63,9 %** |
| Ahorro de pulsaciones | 49,4 % | 47,8 % | **50,7 %** |
| Corrección (acierta la 1ª) | 87,3 % | 87,1 % | **88,7 %** |
| Tamaño | 4,4 GB de RAM | 5,6 MB | 35 MB (ONNX int8) |

El modelo base supera al 4-grama en todas las métricas. El ONNX int8 da las
mismas sugerencias que el modelo de PyTorch en las frases de ejemplo probadas.
En `modelos/` están `transformador_base_int8.onnx` (para el móvil),
`transformador_base_vocab.txt` y `transformador_base_fp16.pt` (para seguir
entrenando o evaluar en local).

Lo que aún no hace:

- **No ve las letras tecleadas.** El modelo de FUTO recibe también las
  pulsaciones con sus errores; aquí la corrección la hace un modelo de erratas
  aparte, igual que con los n-gramas. Es la siguiente mejora natural.
- **Vocabulario cerrado.** Las palabras que no están entre las 20 000 o 32 000
  reciben la probabilidad de `<unk>` repartida según su frecuencia.

## Siguientes pasos

1. Medir el diccionario de HeliBoard en español con este mismo banco como
   referencia real.
2. Entrenar el transformador pequeño y comprobar si supera al 4-grama.
   Esa es la pregunta clave.

## Archivos

- `src/preparar.py`: limpia y separa el corpus en entrenamiento y prueba, sin
  mezclar documentos entre los dos.
- `src/modelo.py`: n-gramas con suavizado Kneser-Ney y sugerencias por prefijo.
- `src/evaluar.py`: generador de erratas, corrector (SymSpell más distancia de
  edición con costes de teclado) y métricas.
