/*
 * Zonas de pulsación invisibles: si tocas cerca del borde entre dos letras, se
 * elige la que el modelo espera (tras "gr", la "a" de "gracias" antes que la "s").
 * Las teclas no cambian a la vista. Cada tecla puede quitarle a su vecina como
 * mucho MARGEN de su tamaño, así que tocando bien dentro de una tecla siempre
 * sale esa, y se puede escribir cualquier palabra.
 *
 * Este archivo no depende de Android, para poder probarlo en la JVM.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package helium314.keyboard.latin.neural

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/** Lo que ve el detector de teclas: texto antes del cursor, sin pedírselo a la app. */
fun interface ProveedorTexto {
    fun texto(): CharSequence?
}

/** Una tecla en coordenadas del teclado. */
class TeclaZona(val codigo: Int, val izquierda: Float, val arriba: Float, val ancho: Float, val alto: Float)

object ZonasNeuronales {
    /** Cuánto puede crecer una tecla sobre su vecina, en fracción de su ancho o alto. */
    const val MARGEN = 0.2f
    /** Dispersión de los toques alrededor del centro, en fracción del tamaño de la tecla. */
    const val SIGMA = 0.4f
    /** Parte de probabilidad repartida por igual, para no descartar ninguna letra. */
    const val MEZCLA_UNIFORME = 0.1f
    /** Caracteres de texto anterior que tienen que coincidir para fiarse del cálculo. */
    private const val CLAVE = 100

    const val LETRAS = "abcdefghijklmnñopqrstuvwxyz"

    fun letra(codigo: Int): Int {
        if (codigo <= 0 || codigo > 0xFFFF) return -1
        return LETRAS.indexOf(base(Character.toLowerCase(codigo.toChar())))
    }

    /** Las vocales con tilde o diéresis salen de la misma tecla que la vocal sin ella. */
    fun base(c: Char): Char = when (c) {
        'á', 'à', 'â' -> 'a'
        'é', 'è', 'ê' -> 'e'
        'í', 'ì', 'ï' -> 'i'
        'ó', 'ò', 'ö' -> 'o'
        'ú', 'ù', 'ü' -> 'u'
        else -> c
    }

    // ---------- lo que publica el predictor y lee el detector ----------

    private class Publicado(
        val clave: String, val exacta: Boolean, val probs: FloatArray, val modelo: ModeloNeuronal, val version: Int,
    )

    @Volatile var proveedorTexto: ProveedorTexto? = null
    @Volatile private var publicado: Publicado? = null
    private var version = 0
    // Caché de la última distribución calculada (el detector se llama en cada movimiento del dedo).
    private var cacheVersion = -1
    private var cachePrefijo: String? = null
    private var cacheLogP: FloatArray? = null

    /**
     * Llamado por el predictor tras calcular las probabilidades de la palabra
     * siguiente a `textoSinPalabra` (el texto antes de la palabra que se escribe).
     * `completo`: el texto empieza al principio del campo.
     */
    @Synchronized
    fun publicar(textoSinPalabra: String, completo: Boolean, lp: FloatArray, modelo: ModeloNeuronal) {
        val p = publicado
        if (p != null && p.clave == textoSinPalabra.takeLast(CLAVE) && p.modelo === modelo) return // mismo contexto
        val probs = FloatArray(lp.size) { exp(lp[it]) }
        val exacta = completo && textoSinPalabra.length <= CLAVE
        publicado = Publicado(textoSinPalabra.takeLast(CLAVE), exacta, probs, modelo, ++version)
    }

    @Synchronized
    fun olvidar() { publicado = null }

    /**
     * Log-probabilidad de cada letra de LETRAS como siguiente letra, para el
     * texto `actual` (antes del cursor), o null si el cálculo publicado no es de
     * este contexto o lo que se escribe no es el principio de ninguna palabra conocida.
     */
    @Synchronized
    fun distribucion(actual: CharSequence): FloatArray? {
        val p = publicado ?: return null
        var i = actual.length
        while (i > 0 && letra(actual[i - 1].code) >= 0) i--
        val base = actual.subSequence(0, i)
        val coincide = if (p.exacta) base.length == p.clave.length && base.toString() == p.clave
            else base.length >= p.clave.length && base.endsWith(p.clave)
        if (!coincide) return null
        val prefijo = actual.subSequence(i, actual.length).toString().lowercase()
        if (cacheVersion == p.version && cachePrefijo == prefijo) return cacheLogP
        val r = distribucionLetras(p.modelo, p.probs, prefijo)
        cacheVersion = p.version; cachePrefijo = prefijo; cacheLogP = r
        return r
    }

    /** P(siguiente letra | prefijo) sumando las palabras del vocabulario que empiezan por el prefijo. */
    fun distribucionLetras(m: ModeloNeuronal, probs: FloatArray, prefijo: String): FloatArray? {
        val masa = DoubleArray(LETRAS.length)
        var total = 0.0
        for (i in m.rangoPrefijo(prefijo)) {
            val w = m.vocab[i]
            if (w.length <= prefijo.length) continue
            val l = LETRAS.indexOf(base(w[prefijo.length]))
            if (l < 0) continue
            masa[l] += probs[i].toDouble()
            total += probs[i]
        }
        if (total <= 0.0) return null
        val u = MEZCLA_UNIFORME / LETRAS.length
        return FloatArray(LETRAS.length) { ln((1 - MEZCLA_UNIFORME) * masa[it] / total + u).toFloat() }
    }

    /**
     * Entre las teclas cercanas, la de mayor log P(letra) − distancia²/(2σ²)
     * (distancia al centro, en tamaños de tecla). Solo compiten teclas de letra
     * que estén a menos de MARGEN de su borde, y solo si la tecla tocada es una
     * letra. Devuelve el índice elegido en `teclas` (o `tocada`).
     */
    fun elegir(teclas: List<TeclaZona>, tocada: Int, x: Float, y: Float, logP: FloatArray): Int {
        if (tocada < 0 || letra(teclas[tocada].codigo) < 0) return tocada
        var mejor = tocada
        var mejorPuntos = Float.NEGATIVE_INFINITY
        for ((k, t) in teclas.withIndex()) {
            val l = letra(t.codigo)
            if (l < 0) continue
            val derecha = t.izquierda + t.ancho
            val abajo = t.arriba + t.alto
            val fueraX = max(0f, max(t.izquierda - x, x - derecha)) / t.ancho
            val fueraY = max(0f, max(t.arriba - y, y - abajo)) / t.alto
            if (k != tocada && (fueraX > MARGEN || fueraY > MARGEN)) continue
            val dx = (x - (t.izquierda + t.ancho / 2)) / t.ancho
            val dy = (y - (t.arriba + t.alto / 2)) / t.alto
            val puntos = logP[l] - (dx * dx + dy * dy) / (2 * SIGMA * SIGMA)
            if (puntos > mejorPuntos) { mejorPuntos = puntos; mejor = k }
        }
        return mejor
    }
}
