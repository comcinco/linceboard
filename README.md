<p align="center">
  <img src="docs/imagenes/icono.png" alt="Icono de LinceBoard" width="160">
</p>

<h1 align="center">LinceBoard</h1>

<p align="center">
  Teclado para Android en <b>español de España</b> que adivina la palabra que estás escribiendo y la siguiente.<br>
  Sin cuentas y sin enviar nada de lo que escribes: todo pasa dentro del teléfono.
</p>

<p align="center">
  <a href="https://github.com/comcinco/linceboard/releases/latest"><b>Descargar la última versión (APK)</b></a>
</p>

---

## Qué es

LinceBoard es un teclado que intenta predecir tan bien como los mejores teclados comerciales, pero **sin mandar lo que escribes a ningún servidor**. Para eso lleva dentro un pequeño modelo de lenguaje, una inteligencia artificial de unos 23 MB, entrenada solo con español de España, que funciona en el propio móvil.

Mientras escribes, el teclado hace estas cosas:

- **Completa la palabra** que estás escribiendo teniendo en cuenta toda la frase, no solo las dos últimas palabras.
- **Propone la siguiente palabra** antes de que empieces a teclearla.
- **Corrige erratas**, incluso cuando se te olvida el espacio entre dos palabras y además te equivocas en la segunda. Por ejemplo, «buenosdisa» pasa a «buenos días».
- **Agranda las teclas que probablemente vas a pulsar.** No se ve: las teclas parecen iguales, pero la zona que responde al dedo crece un poco en las letras que el modelo espera y se reduce en las improbables. Así se fallan menos pulsaciones.

## Privacidad: lo que escribes no sale del teléfono

- Lo que escribes, el modelo y la predicción nunca usan internet.
- La única conexión es para **buscar actualizaciones en GitHub**. Se hace solo desde los ajustes, como mucho una vez al día, y se puede desactivar en *Acerca de*. Solo pide a GitHub la última versión publicada y, si tú quieres, descarga su APK. Antes de instalarla comprueba que está firmada con la misma clave que la app instalada.
- El modelo, el diccionario y todo lo que aprende de ti se guardan y se calculan en el móvil.
- No hay anuncios, ni cuentas, ni estadísticas de uso.

## Aspecto

Tiene un tema propio, **Lince**, en grises oscuros con un acento ámbar. Al pulsar una tecla sube una burbuja redonda con una animación suave. Hay tres formas de tecla para elegir: **Estándar**, **Cápsula** y **Cristal**.

<p align="center">
  <img src="docs/imagenes/estilos.png" alt="Estilos de tecla: Estándar, Cápsula y Cristal" width="100%">
</p>

También puedes elegir la tipografía de las teclas entre la del sistema y cinco fuentes libres: Nunito, Quicksand, Poppins, Inter y Lexend.

<p align="center">
  <img src="docs/imagenes/tipografias.png" alt="Tipografías disponibles para las teclas" width="100%">
</p>

## Cómo lo hemos hecho

Lo explicamos sin tecnicismos:

1. **Medir antes de empezar.** Preparamos una prueba con frases reales para comprobar cuántas veces acierta un teclado la palabra siguiente. Así cada cambio se podía medir y no había que fiarse de la impresión.
2. **Reunir cómo se habla en España.** Queríamos que el teclado hablara como se habla aquí, no como se escribe en un periódico ni como se habla en otros países. Por eso usamos **subtítulos de películas y series en español de España**. Quitamos las producciones mexicanas y argentinas y descartamos los textos formales.
3. **Un primer modelo sencillo.** Empezamos con un modelo estadístico clásico, que cuenta qué palabras suelen ir detrás de otras. Nos sirvió como referencia para comparar.
4. **Entrenar la inteligencia artificial.** Entrenamos un modelo de lenguaje pequeño, del mismo tipo que los grandes asistentes pero muchísimo más reducido, para que quepa y vaya rápido en un móvil. Lo entrenamos en una tarjeta gráfica alquilada por horas en la nube. Después lo comprimimos para que ocupe unos 23 MB.
5. **Meterlo en un teclado libre.** En lugar de hacer un teclado desde cero, partimos de un teclado de código abierto ya muy maduro. Le añadimos el modelo para que reordene y complete las sugerencias, y escribimos el código que lo ejecuta en el teléfono. Ese código recuerda lo ya calculado de la frase, para no repetir trabajo con cada letra.
6. **Teclas que se adaptan.** Con las predicciones del modelo, el teclado ajusta de forma invisible el tamaño de la zona que responde a cada tecla.
7. **Corregir palabras pegadas.** Cuando lo tecleado no es una palabra, el teclado comprueba si se explica mejor como dos palabras sin espacio, aunque la segunda tenga una errata. Lo probamos con miles de casos sacados de frases que el modelo no había visto: acierta unas 8 de cada 10 palabras pegadas. Casi nunca parte una palabra que está bien escrita o que aún no has terminado.
8. **Darle su propio aspecto.** Añadimos el tema Lince, la burbuja animada, las formas de tecla, las tipografías, el icono y el nombre.

El proyecto de entrenamiento completo, con el código, los resultados de las pruebas y las instrucciones para repetirlo, está en la carpeta [`entrenamiento/`](entrenamiento/). Los subtítulos no se incluyen por su licencia, pero se explica de dónde descargarlos.

## Software libre

LinceBoard es **software libre** con licencia [GPL-3.0](LICENSE). Puedes usarlo, estudiar cómo funciona, modificarlo y compartirlo, siempre que lo que compartas siga siendo libre.

LinceBoard es un *fork* de [HeliBoard](https://github.com/HeliBorg/HeliBoard): parte de su código y le añade todo lo descrito arriba.

## Hecho con Claude

Este proyecto se ha realizado usando **Claude**, el asistente de inteligencia artificial de Anthropic, para buscar los datos, entrenar y medir el modelo, programar el teclado, diseñar su aspecto y escribir esta página.
