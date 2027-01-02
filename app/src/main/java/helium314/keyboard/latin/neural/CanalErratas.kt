// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.neural

/**
 * Modelo de erratas del teclado («canal ruidoso»): cuánto cuesta, en log-probabilidad (nats),
 * que quien quería escribir una palabra haya tecleado otra cosa. Tecla vecina, letra de más o de
 * menos, letras cambiadas de orden y tildes. Sin dependencias de Android.
 */
object CanalErratas {
    // Ajustados con android/PruebaJuntas.kt y android/PruebaCorreccion.kt.
    var C_VECINA = 2.0f
    var C_SUSTITUCION = 3.5f
    var C_INSERCION = 3.0f
    var C_TRANSPOSICION = 2.5f
    var C_TILDE = 0.4f
    private const val TILDES = "áéíóúü"

    /**
     * Coste de convertir [a] en [b] (ambas sin tildes): distancia de edición con pesos, con
     * transposiciones y teclas vecinas más baratas. Deja de calcular si pasa de [tope].
     */
    fun coste(a: String, b: String, tope: Float): Float {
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
    fun costeTildes(tecleado: String, palabra: String): Float {
        var c = 0f
        for (ch in palabra) if (ch in TILDES && ch !in tecleado) c += C_TILDE
        for (ch in tecleado) if (ch in TILDES && ch !in palabra) c += C_SUSTITUCION
        return c
    }

    fun sinTildes(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) sb.append(when (c) { 'á' -> 'a'; 'é' -> 'e'; 'í' -> 'i'; 'ó' -> 'o'; 'ú', 'ü' -> 'u'; else -> c })
        return sb.toString()
    }

    /**
     * Coste de que [candidata] explique lo [tecleado] mientras se escribe: si empieza por lo tecleado
     * (una palabra a medio escribir), solo [completar]; si no, la distancia con erratas, contando
     * como gratis lo que le falta por escribir tras la parte tecleada.
     */
    fun costeEscribiendo(tecleado: String, candidata: String, completar: Float): Float {
        val t = sinTildes(tecleado.lowercase()); val c = sinTildes(candidata.lowercase())
        if (c == t) return 0f
        if (c.startsWith(t)) return completar
        var mejor = coste(t, c, Float.NEGATIVE_INFINITY)
        // Errata en la parte tecleada de una palabra más larga: se compara con su principio.
        for (l in maxOf(1, t.length - 1)..minOf(c.length - 1, t.length + 1))
            mejor = minOf(mejor, coste(t, c.substring(0, l), Float.NEGATIVE_INFINITY) + completar)
        return mejor + costeTildes(tecleado.lowercase(), candidata.lowercase())
    }

    private val FILAS = arrayOf("qwertyuiop", "asdfghjklñ", "zxcvbnm")
    private val VECINAS: Map<Char, Set<Char>> = HashMap<Char, MutableSet<Char>>().also { mapa ->
        // Vecinas en el QWERTY español: a los lados en la fila y las que se solapan arriba y abajo.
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
