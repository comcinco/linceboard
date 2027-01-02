// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.neural

/**
 * Corrección de dos palabras que se han escrito juntas porque no se pulsó la barra espaciadora,
 * también cuando la segunda está mal escrita («buenosdisa» → «buenos días»).
 *
 * Compara dos explicaciones de lo tecleado con el modelo en su contexto (canal ruidoso):
 *  - una sola palabra, quizá mal escrita o a medio escribir;
 *  - dos palabras sin el espacio entre ellas, la segunda quizá mal escrita.
 * Cada explicación vale log P(palabras | contexto) menos el coste de las erratas necesarias
 * (tecla vecina, letra de más o de menos, letras cambiadas, tilde). Se propone la división
 * solo si gana con margen.
 *
 * Sin dependencias de Android, para poder medirlo fuera del teclado.
 */
class PalabrasJuntas(private val m: ModeloNeuronal) {

    data class Division(val primera: String, val segunda: String, val ventaja: Float) {
        val texto get() = "$primera $segunda"
    }

    /**
     * La mejor división de [tecleado], o null si una sola palabra lo explica mejor.
     * [lp] son las log-probabilidades de la palabra que sigue al contexto; [lpTras] da las de la
     * palabra que sigue al contexto más la palabra indicada.
     */
    fun dividir(tecleado: String, lp: FloatArray, lpTras: (Int) -> FloatArray): Division? {
        val t = tecleado.lowercase()
        if (t.length < MIN_LETRAS || t.any { it !in LETRAS }) return null
        if (m.codigo(t) != ModeloNeuronal.UNK) return null   // ya es una palabra conocida
        val tb = sinTildes(t)

        // Dos palabras: primeras partes posibles, por lo probables que son en el contexto.
        val primeras = ArrayList<Pair<Int, Float>>()   // (código, puntuación con su coste de tilde) por cada corte
        val cortes = ArrayList<Int>()
        for (corte in 1..t.length - MIN_SEGUNDA) {
            val parte = tb.substring(0, corte)
            if (corte == 1 && parte !in UNA_LETRA) continue
            val ids = porForma[parte] ?: continue
            var mejor = -1; var mejorLp = Float.NEGATIVE_INFINITY
            for (id in ids) {
                val v = lp[id] - CanalErratas.costeTildes(t.substring(0, corte), m.vocab[id])
                if (v > mejorLp) { mejorLp = v; mejor = id }
            }
            if (mejor >= 0) { primeras.add(mejor to mejorLp); cortes.add(corte) }
        }
        if (primeras.isEmpty()) return null

        // Una sola palabra: corrección, palabra a medio escribir, o una palabra que el modelo no conoce
        // (un nombre, una palabra rara), cuyo valor baja con cada letra.
        val desconocida = C_DESCONOCIDA - C_DESCONOCIDA_LETRA * t.length
        val unaSola = maxOf(mejorCorreccion(tb, t, lp), desconocida)
        val elegidas = primeras.indices.sortedByDescending { primeras[it].second }.take(MAX_PRIMERAS)

        var mejor: Division? = null
        var mejorValor = Float.NEGATIVE_INFINITY
        for (k in elegidas) {
            val (id1, lp1) = primeras[k]
            // Cota: la segunda palabra suma como mucho 0, así que si ni así gana, no hace falta calcular el modelo.
            if (lp1 - COSTE_ESPACIO - unaSola < MARGEN) continue
            val resto = tb.substring(cortes[k])
            val lp2 = lpTras(id1)
            val (id2, v2) = mejorCorreccionId(resto, lp2, t.substring(cortes[k])) ?: continue
            val valor = lp1 + v2 - COSTE_ESPACIO
            if (valor > mejorValor) { mejorValor = valor; mejor = Division(m.vocab[id1], m.vocab[id2], 0f) }
        }
        if (mejor == null) return null
        if (esFormaCompuesta(t, mejor.primera, mejor.segunda)) return null
        val ventaja = mejorValor - unaSola
        return if (ventaja >= MARGEN) mejor.copy(ventaja = ventaja) else null
    }

    /**
     * Palabras que en español se escriben juntas aunque el modelo no las conozca: verbo con pronombre
     * detrás («abandonarlas», «diciéndome») y adverbios en -mente. Solo si se teclearon tal cual.
     */
    private fun esFormaCompuesta(t: String, primera: String, segunda: String): Boolean {
        val tb = sinTildes(t)
        if (tb != sinTildes(primera) + sinTildes(segunda)) return false
        if (segunda == "mente") return true
        val p = sinTildes(primera)
        return segunda in CLITICOS && (p.endsWith("ar") || p.endsWith("er") || p.endsWith("ir") || p.endsWith("ndo"))
    }

    /** Puntuación de la mejor palabra única para [tb] (sin tildes). */
    private fun mejorCorreccion(tb: String, original: String, lp: FloatArray): Float {
        var mejor = Float.NEGATIVE_INFINITY
        for (id in 2 until formas.size) {
            val f = formas[id]
            if (f.length < tb.length - 2) continue
            val base = lp[id]
            if (base < mejor) continue
            val c = if (f.length > tb.length && f.startsWith(tb)) COSTE_COMPLETAR
                    else if (f.length > tb.length + 2) continue
                    else CanalErratas.coste(tb, f, mejor - base)
            val v = base - c - CanalErratas.costeTildes(original, m.vocab[id])
            if (v > mejor) mejor = v
        }
        return mejor
    }

    /** La mejor palabra (código y puntuación) para el resto tecleado, sin completar. */
    private fun mejorCorreccionId(tb: String, lp: FloatArray, original: String): Pair<Int, Float>? {
        var mejor = Float.NEGATIVE_INFINITY; var mejorId = -1
        for (id in 2 until formas.size) {
            val f = formas[id]
            if (f.length < tb.length - 2 || f.length > tb.length + 2) continue
            val base = lp[id]
            if (base < mejor) continue
            val v = base - CanalErratas.coste(tb, f, mejor - base) - CanalErratas.costeTildes(original, m.vocab[id])
            if (v > mejor) { mejor = v; mejorId = id }
        }
        return if (mejorId < 0) null else mejorId to mejor
    }

    // ---- Vocabulario sin tildes ----

    private val formas: Array<String> = Array(m.vocab.size) { sinTildes(m.vocab[it]) }
    private val porForma: Map<String, IntArray> = HashMap<String, MutableList<Int>>().also { mapa ->
        for (id in 2 until formas.size) if (formas[id].isNotEmpty() && formas[id].all { it in LETRAS })
            mapa.getOrPut(formas[id]) { ArrayList(1) }.add(id)
    }.mapValues { it.value.toIntArray() }

    companion object {
        // Costes en log-probabilidad (nats). Ajustados con android/PruebaJuntas.kt.
        var COSTE_ESPACIO = 2.5f
        var COSTE_COMPLETAR = 0.5f
        var MARGEN = -1.0f
        var C_DESCONOCIDA = -10f
        var C_DESCONOCIDA_LETRA = 1.0f
        private const val MIN_LETRAS = 4
        private const val MIN_SEGUNDA = 2
        private const val MAX_PRIMERAS = 3
        private const val LETRAS = "abcdefghijklmnopqrstuvwxyzáéíóúüñ"
        private val UNA_LETRA = setOf("a", "y", "o", "e", "u")
        private val CLITICOS = setOf("me", "te", "se", "lo", "la", "le", "los", "las", "les", "nos", "os", "melo", "mela", "telo", "tela", "selo", "sela")

        fun sinTildes(s: String) = CanalErratas.sinTildes(s)
    }
}
