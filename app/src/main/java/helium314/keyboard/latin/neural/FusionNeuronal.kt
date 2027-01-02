/*
 * Cómo se combinan las sugerencias del motor nativo de HeliBoard con el modelo
 * neuronal. Sin dependencias de Android, para poder probarlo en la JVM.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package helium314.keyboard.latin.neural

import kotlin.math.max
import kotlin.math.min

object FusionNeuronal {
    /**
     * El motor nativo puntúa en unidades de 1.000.000. Una unidad cubre todo el
     * rango de frecuencias del diccionario, que equivale aproximadamente a
     * 15 nats (log-probabilidad natural). Esta constante pasa de una escala a la otra.
     */
    const val NATS_POR_UNIDAD_NATIVA = 15f
    private const val UNIDAD_NATIVA = 1_000_000f
    private const val LP_MINIMA = -25f
    /** Las palabras fuera del vocabulario se reparten la probabilidad de <unk>. */
    private const val PENALIZACION_DESCONOCIDA = 4f

    /** Bonificaciones (en nats) para la predicción de la siguiente palabra. */
    const val BONO_PERSONAL = 3f   // historial del usuario, diccionario personal, contactos
    const val BONO_NATIVO = 0.5f   // diccionario principal
    /** Mientras se escribe: palabras que el usuario ya ha escrito (historial, diccionario personal). */
    const val BONO_PERSONAL_ESCRITURA = 1.5f
    /**
     * Al corregir: cuánto pesa el coste de la errata (CanalErratas) frente al contexto. Medido con
     * android/PruebaCorreccion.kt (1500 erratas en frases no vistas): λ = 1 acierta el 91,5 %, λ = 3 el 97 %.
     */
    const val LAMBDA_ERRATAS = 3f
    /** Peso de la puntuación del motor nativo al escribir (sabe dónde tocó el dedo, pero sin contexto). */
    const val PESO_NATIVO_ESCRITURA = 0.3f
    /** Coste (en el modelo de erratas) de que la palabra aún no esté terminada. */
    const val COSTE_COMPLETAR = 0.5f
    /** Umbral para añadir completados que el motor nativo no propuso (p ≥ ~0,1 %). */
    const val LP_MINIMA_COMPLETADO = -7f

    /**
     * Log-probabilidad de `palabra` según el modelo, o null si no es una sola
     * palabra (emojis, números, atajos, varias palabras): esas no se juzgan.
     */
    fun logProb(modelo: ModeloNeuronal, lp: FloatArray, palabra: String): Float? {
        val w = palabra.lowercase()
        val tokens = ModeloNeuronal.tokenizar(w)
        if (tokens.size != 1 || tokens[0] != w) return null
        val c = modelo.codigo(w)
        val v = if (c == ModeloNeuronal.UNK) lp[ModeloNeuronal.UNK] - PENALIZACION_DESCONOCIDA else lp[c]
        return max(v, LP_MINIMA)
    }

    /**
     * Mientras se escribe una palabra: clave = puntuación nativa + peso · log P.
     * Las palabras sin log-probabilidad (emojis, atajos…) reciben la menor de
     * las demás: el modelo no las sube. Los índices en `noPrimero` (completados añadidos por el
     * modelo) no pueden quedar en primer lugar, para que no se autocorrija a
     * una palabra que el motor nativo no propuso.
     * Devuelve el nuevo orden (índices).
     */
    fun ordenarEscritura(puntuaciones: IntArray, lps: Array<Float?>, peso: Float, noPrimero: BooleanArray,
                         bonos: FloatArray = FloatArray(puntuaciones.size), costes: Array<Float?>? = null): IntArray {
        if (costes != null) return ordenarCanal(puntuaciones, lps, peso, noPrimero, bonos, costes)
        val minimaConocida = lps.filterNotNull().minOrNull() ?: 0f
        val claves = FloatArray(puntuaciones.size) { i ->
            puntuaciones[i] / UNIDAD_NATIVA + (peso * (lps[i] ?: minimaConocida) + bonos[i]) / NATS_POR_UNIDAD_NATIVA
        }
        return primeroValido(puntuaciones.indices.sortedByDescending { claves[it] }.toMutableList(), noPrimero)
    }

    /**
     * Canal ruidoso (en nats): peso · log P(palabra | contexto) − λ · coste de la errata + bonificación
     * + un poco de la puntuación nativa. Las que no tienen log P ni coste (emojis, atajos, varias
     * palabras) van detrás de las demás, en su orden nativo.
     */
    private fun ordenarCanal(puntuaciones: IntArray, lps: Array<Float?>, peso: Float, noPrimero: BooleanArray,
                             bonos: FloatArray, costes: Array<Float?>): IntArray {
        val juzgable = BooleanArray(lps.size) { lps[it] != null && costes[it] != null }
        val claves = FloatArray(lps.size) { i ->
            val nativo = PESO_NATIVO_ESCRITURA * NATS_POR_UNIDAD_NATIVA * puntuaciones[i] / UNIDAD_NATIVA
            if (juzgable[i]) peso * lps[i]!! - LAMBDA_ERRATAS * costes[i]!! + bonos[i] + nativo else nativo
        }
        val orden = lps.indices.sortedWith(compareByDescending<Int> { juzgable[it] }.thenByDescending { claves[it] }).toMutableList()
        return primeroValido(orden, noPrimero)
    }

    private fun primeroValido(orden: MutableList<Int>, noPrimero: BooleanArray): IntArray {
        if (orden.isNotEmpty() && noPrimero[orden[0]]) {
            val primeroValido = orden.indexOfFirst { !noPrimero[it] }
            if (primeroValido > 0) orden.add(0, orden.removeAt(primeroValido))
        }
        return orden.toIntArray()
    }

    /**
     * Predicción de la siguiente palabra: clave = peso · log P + bonificación
     * por venir del motor nativo (más si es del historial del usuario).
     * `garantizado` (la mejor predicción del historial del usuario, o -1) queda
     * siempre entre las 2 primeras: si ya lo escribiste en este contexto, se ve.
     */
    fun ordenarPrediccion(lps: Array<Float?>, bonos: FloatArray, peso: Float, garantizado: Int = -1): IntArray {
        val claves = FloatArray(lps.size) { i -> peso * (lps[i] ?: LP_MINIMA) + bonos[i] }
        val orden = lps.indices.sortedByDescending { claves[it] }.toMutableList()
        val pos = orden.indexOf(garantizado)
        if (pos > POSICION_GARANTIZADA) orden.add(POSICION_GARANTIZADA, orden.removeAt(pos))
        return orden.toIntArray()
    }

    private const val POSICION_GARANTIZADA = 1

    /**
     * Reparte las puntuaciones originales (de mayor a menor) en el nuevo orden,
     * estrictamente decrecientes. Así los umbrales del autocorrector siguen
     * viendo valores de la misma escala que antes.
     */
    fun reasignar(originales: IntArray, n: Int, siVacio: Int = 1_000_000): IntArray {
        val ordenadas = originales.sortedDescending()
        val resultado = IntArray(n)
        var anterior = Int.MAX_VALUE
        for (k in 0 until n) {
            val base = when {
                k < ordenadas.size -> ordenadas[k]
                ordenadas.isNotEmpty() -> ordenadas.last()
                else -> siVacio
            }
            val v = if (anterior == Int.MAX_VALUE) base else min(base, anterior - 1)
            resultado[k] = v
            anterior = v
        }
        return resultado
    }
}
