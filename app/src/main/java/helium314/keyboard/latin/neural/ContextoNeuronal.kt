/*
 * Qué texto ve el modelo y cómo se reutiliza el cálculo entre palabras.
 * Sin dependencias de Android, para poder probarlo en la JVM.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package helium314.keyboard.latin.neural

import kotlin.math.abs

object TextoNeuronal {
    const val FRASE = "<s>"
    private val TOKEN = Regex("[a-záéíóúüñ]+(?:'[a-záéíóúüñ]+)?|[.!?…\n]+")

    /**
     * Palabras del texto en minúsculas, con <s> en cada fin de frase (. ! ? …
     * o salto de línea), como en el entrenamiento: una frase tras otra.
     * `completo`: el texto empieza al principio del campo (se antepone <s>).
     * Si no, la primera palabra puede estar cortada y se descarta.
     */
    fun tokens(texto: CharSequence, completo: Boolean): List<String> {
        val res = ArrayList<String>()
        if (completo) res.add(FRASE)
        for (m in TOKEN.findAll(texto.toString().lowercase())) {
            val v = m.value
            if (v[0].isLetter()) {
                if (!completo && m.range.first == 0) continue
                res.add(v)
            } else if (res.isNotEmpty() && res.last() != FRASE) {
                res.add(FRASE)
            }
        }
        return res
    }
}

/**
 * Dos ventanas de como mucho ctx posiciones, cada una con su caché K/V, que
 * avanzan a la vez y van desfasadas media ventana. Al escribir solo se
 * calculan las palabras nuevas. Cuando una se llena, vuelve a empezar desde la
 * última palabra, sin recalcular nada; mientras tanto se usa la otra, que ya
 * tiene al menos media ventana de contexto. Así no hay parones.
 * Solo si el texto cambia por completo (el cursor salta a otro sitio) se
 * recalculan las últimas `alSaltar` palabras.
 */
class InferenciaIncremental(private val m: ModeloNeuronal, private val alSaltar: Int = 16) {
    private val estados = arrayOf(m.nuevoEstado(), m.nuevoEstado())
    private var ultimos: IntArray? = null
    private var ultimoLp: FloatArray? = null
    private val mitad = m.ctx / 2

    /** Posiciones calculadas en la última llamada, sumando las dos ventanas (para medir). */
    var calculadas = 0
        private set

    /** Las posiciones que ve ahora el modelo: la ventana usada en la última llamada (para probar). */
    var ventanaUsada = IntArray(0)
        private set

    /** Inicio (en `ids`) de la ventana de `e` que más posiciones comparte con su caché, y cuántas; o (-1, 0). */
    private fun alinear(e: EstadoNeuronal, ids: IntArray): Pair<Int, Int> {
        var mejorInicio = -1
        var mejorComun = 0
        for (j in maxOf(0, ids.size - m.ctx) until ids.size) {
            val limite = minOf(e.n, ids.size - j)
            var comun = 0
            while (comun < limite && e.ids[comun] == ids[j + comun]) comun++
            if (comun > mejorComun) { mejorComun = comun; mejorInicio = j }
        }
        return mejorInicio to mejorComun
    }

    /** Log-probabilidades de la palabra que sigue a `ids` (el texto entero, lo más reciente al final). */
    @Synchronized
    fun logProbs(ids: IntArray): FloatArray {
        require(ids.isNotEmpty())
        if (ids.contentEquals(ultimos)) { calculadas = 0; return ultimoLp!! }
        val total = ids.size
        val inicios = IntArray(2)
        val comunes = IntArray(2)
        for (k in 0..1) {
            val (j, c) = alinear(estados[k], ids)
            // Sin alineación, o con más trabajo que empezar de nuevo desde la última palabra: se reinicia.
            if (j < 0 || (total - j) - c > alSaltar) { inicios[k] = -1; comunes[k] = 0 }
            else { inicios[k] = j; comunes[k] = c }
        }
        when {
            inicios[0] < 0 && inicios[1] < 0 -> {      // texto nuevo o salto del cursor
                inicios[0] = maxOf(0, total - alSaltar)
                inicios[1] = total - 1
            }
            inicios[0] < 0 -> inicios[0] = total - 1   // ventana llena: vuelve a empezar
            inicios[1] < 0 -> inicios[1] = total - 1
            // Las dos empiezan casi en el mismo sitio: desfasar una.
            abs(inicios[0] - inicios[1]) < mitad / 2 && total - minOf(inicios[0], inicios[1]) >= mitad -> {
                val k = if (inicios[0] > inicios[1]) 0 else 1
                inicios[k] = total - 1; comunes[k] = 0
            }
        }
        // Se usa la ventana más larga (la que empieza antes).
        val usada = if (inicios[0] <= inicios[1]) 0 else 1
        var lp = FloatArray(0)
        calculadas = 0
        for (k in 0..1) {
            val e = estados[k]
            val comun = minOf(comunes[k], total - inicios[k] - 1) // al menos una posición nueva
            e.truncar(comun)
            val pendientes = ids.copyOfRange(inicios[k] + comun, total)
            val r = m.avanzar(e, pendientes, salida = k == usada)
            calculadas += pendientes.size
            if (k == usada) lp = r
        }
        ventanaUsada = ids.copyOfRange(inicios[usada], total)
        ultimos = ids.copyOf()
        ultimoLp = lp
        return lp
    }
}
