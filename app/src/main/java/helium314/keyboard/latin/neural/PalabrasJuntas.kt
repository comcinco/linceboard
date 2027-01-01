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
                val v = lp[id] - costeTildes(t.substring(0, corte), m.vocab[id])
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
                    else coste(tb, f, mejor - base)
            val v = base - c - costeTildes(original, m.vocab[id])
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
            val v = base - coste(tb, f, mejor - base) - costeTildes(original, m.vocab[id])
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

    /**
     * Coste de convertir [a] en [b] (ambas sin tildes): distancia de edición con pesos, con
     * transposiciones y teclas vecinas más baratas. Deja de calcular si pasa de [tope].
     */
    private fun coste(a: String, b: String, tope: Float): Float {
        val n = a.length; val k = b.length
        if (n == 0) return k * C_INSERCION
        var ant2 = FloatArray(k + 1); var ant = FloatArray(k + 1) { it * C_INSERCION }; var cur = FloatArray(k + 1)
        val limite = if (tope.isFinite()) -tope else Float.MAX_VALUE
        for (i in 1..n) {
            cur[0] = i * C_INSERCION
            var minFila = cur[0]
            for (j in 1..k) {
                val ca = a[i - 1]; val cb = b[j - 1]
                var v = ant[j - 1] + if (ca == cb) 0f else if (vecinas(ca, cb)) C_VECINA else C_SUSTITUCION
                v = minOf(v, ant[j] + C_INSERCION, cur[j - 1] + C_INSERCION)
                if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) v = minOf(v, ant2[j - 2] + C_TRANSPOSICION)
                cur[j] = v
                if (v < minFila) minFila = v
            }
            if (minFila > limite) return Float.MAX_VALUE
            val t = ant2; ant2 = ant; ant = cur; cur = t
        }
        return ant[k]
    }

    /** Cada tilde de [palabra] que no se tecleó cuesta poco (se omiten a menudo); la que sobra, más. */
    private fun costeTildes(tecleado: String, palabra: String): Float {
        var c = 0f
        for (ch in palabra) if (ch in TILDES && ch !in tecleado) c += C_TILDE
        for (ch in tecleado) if (ch in TILDES && ch !in palabra) c += C_SUSTITUCION
        return c
    }

    companion object {
        // Costes en log-probabilidad (nats). Ajustados con android/PruebaJuntas.kt.
        var C_VECINA = 2.0f
        var C_SUSTITUCION = 3.5f
        var C_INSERCION = 3.0f
        var C_TRANSPOSICION = 2.5f
        var C_TILDE = 0.4f
        var COSTE_ESPACIO = 2.5f
        var COSTE_COMPLETAR = 0.5f
        var MARGEN = -1.0f
        var C_DESCONOCIDA = -10f
        var C_DESCONOCIDA_LETRA = 1.0f
        private const val MIN_LETRAS = 4
        private const val MIN_SEGUNDA = 2
        private const val MAX_PRIMERAS = 3
        private const val LETRAS = "abcdefghijklmnopqrstuvwxyzáéíóúüñ"
        private const val TILDES = "áéíóúü"
        private val UNA_LETRA = setOf("a", "y", "o", "e", "u")
        private val CLITICOS = setOf("me", "te", "se", "lo", "la", "le", "los", "las", "les", "nos", "os", "melo", "mela", "telo", "tela", "selo", "sela")

        fun sinTildes(s: String): String {
            val sb = StringBuilder(s.length)
            for (c in s) sb.append(when (c) { 'á' -> 'a'; 'é' -> 'e'; 'í' -> 'i'; 'ó' -> 'o'; 'ú', 'ü' -> 'u'; else -> c })
            return sb.toString()
        }

        private val FILAS = arrayOf("qwertyuiop", "asdfghjklñ", "zxcvbnm")
        private val VECINAS: Map<Char, Set<Char>> = HashMap<Char, MutableSet<Char>>().also { mapa ->
            // Vecinas en el QWERTY español: a los lados en la fila y las que se solapan arriba y abajo.
            // Aproximación: en las filas de arriba y abajo, las de la misma posición y las de al lado.
            for ((f, fila) in FILAS.withIndex()) for ((i, c) in fila.withIndex()) {
                val s = mapa.getOrPut(c) { HashSet() }
                for (g in f - 1..f + 1) {
                    if (g !in FILAS.indices) continue
                    for (d in i - 1..i + 1) if (d in FILAS[g].indices && FILAS[g][d] != c) s.add(FILAS[g][d])
                }
            }
        }
        private fun vecinas(a: Char, b: Char) = VECINAS[a]?.contains(b) == true
    }
}
