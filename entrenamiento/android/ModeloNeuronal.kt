/*
 * Modelo de lenguaje neuronal (transformador pequeño a nivel de palabra) para
 * predicción de teclado. Inferencia en Kotlin puro, sin dependencias, para
 * integrarlo en HeliBoard.
 *
 * Lee el formato .tecl de `src/transformador.py exportar-movil`: pesos en int8
 * con una escala por fila y el resto en float32, little-endian.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package helium314.keyboard.latin.neural

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** Matriz int8 con una escala por fila: fila r = q[r, :] * escala[r]. */
private class MatrizInt8(val filas: Int, val columnas: Int, val escala: FloatArray, val q: ByteArray) {
    /** salidas[p][r] = sum_j W[r, j] * xs[p][j] (+ sesgo[r]) para las filas [r0, r1); cada fila se lee una vez para todas las entradas. */
    fun multiplicarLote(xs: Array<FloatArray>, salidas: Array<FloatArray>, sesgo: FloatArray?, r0: Int, r1: Int) {
        for (r in r0 until r1) {
            val base = r * columnas
            val s = escala[r]
            val b = sesgo?.get(r) ?: 0f
            for (p in xs.indices) {
                val x = xs[p]
                var suma = 0f
                var j = 0
                while (j + 3 < columnas) {
                    suma += q[base + j] * x[j] + q[base + j + 1] * x[j + 1] +
                        q[base + j + 2] * x[j + 2] + q[base + j + 3] * x[j + 3]
                    j += 4
                }
                while (j < columnas) { suma += q[base + j] * x[j]; j++ }
                salidas[p][r] = suma * s + b
            }
        }
    }

    fun fila(r: Int, destino: FloatArray) {
        val s = escala[r]
        val base = r * columnas
        for (j in 0 until columnas) destino[j] = q[base + j] * s
    }
}

private class Capa(
    val ln1w: FloatArray, val ln1b: FloatArray,
    val qkv: MatrizInt8, val qkvb: FloatArray,
    val proy: MatrizInt8, val proyb: FloatArray,
    val ln2w: FloatArray, val ln2b: FloatArray,
    val fc1: MatrizInt8, val fc1b: FloatArray,
    val fc2: MatrizInt8, val fc2b: FloatArray,
)

/**
 * Caché de claves y valores de las posiciones ya calculadas de una ventana:
 * al añadir palabras solo se calculan las nuevas.
 */
class EstadoNeuronal internal constructor(capas: Int, val ctx: Int, d: Int) {
    val ids = IntArray(ctx)
    var n = 0
        internal set
    internal val k = Array(capas) { Array(ctx) { FloatArray(d) } }
    internal val v = Array(capas) { Array(ctx) { FloatArray(d) } }

    /** Olvida las posiciones desde `m` en adelante. */
    fun truncar(m: Int) { n = minOf(n, maxOf(0, m)) }
}

/** `hilos` > 1 reparte las multiplicaciones entre varios núcleos. */
class ModeloNeuronal(datos: ByteBuffer, val vocab: List<String>, hilos: Int = 1) {
    val tamVocab: Int
    val d: Int
    val capas: Int
    val cabezas: Int
    val ctx: Int
    private val emb: MatrizInt8
    private val pos: FloatArray
    private val bloques: List<Capa>
    private val lnw: FloatArray
    private val lnb: FloatArray
    private val indice: Map<String, Int>

    init {
        val b = datos.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val magia = ByteArray(4).also { b.get(it) }
        require(String(magia, Charsets.US_ASCII) == "TECL") { "No es un modelo .tecl" }
        require(b.int == 1) { "Versión de .tecl no soportada" }
        tamVocab = b.int; d = b.int; capas = b.int; cabezas = b.int; ctx = b.int
        require(vocab.size == tamVocab) { "El vocabulario tiene ${vocab.size} palabras y el modelo $tamVocab" }

        fun f32(n: Int) = FloatArray(n).also { b.asFloatBuffer().get(it); b.position(b.position() + 4 * n) }
        fun i8(filas: Int, cols: Int): MatrizInt8 {
            val escala = f32(filas)
            val q = ByteArray(filas * cols).also { b.get(it) }
            return MatrizInt8(filas, cols, escala, q)
        }
        emb = i8(tamVocab, d)
        pos = f32(ctx * d)
        bloques = List(capas) {
            Capa(f32(d), f32(d), i8(3 * d, d), f32(3 * d), i8(d, d), f32(d),
                f32(d), f32(d), i8(4 * d, d), f32(4 * d), i8(d, 4 * d), f32(d))
        }
        lnw = f32(d); lnb = f32(d)
        require(!b.hasRemaining()) { "Sobran ${b.remaining()} bytes en el .tecl" }
        indice = vocab.withIndex().associate { (i, w) -> w to i }
    }

    private val nHilos = hilos.coerceIn(1, 8)
    private val pool: ExecutorService? = if (nHilos > 1) Executors.newFixedThreadPool(nHilos) { r ->
        Thread(r, "modelo-neuronal").apply { isDaemon = true }
    } else null

    /** salidas[p] = W · xs[p] + sesgo, repartiendo las filas entre los hilos. */
    private fun mult(w: MatrizInt8, xs: Array<FloatArray>, salidas: Array<FloatArray>, sesgo: FloatArray?) {
        val pool = pool
        // Solo merece la pena repartir si hay trabajo suficiente.
        if (pool == null || w.filas.toLong() * w.columnas * xs.size < 200_000) {
            w.multiplicarLote(xs, salidas, sesgo, 0, w.filas); return
        }
        val trozos = nHilos * 2
        val tareas = (0 until trozos).map { t ->
            val r0 = w.filas * t / trozos
            val r1 = w.filas * (t + 1) / trozos
            Callable { w.multiplicarLote(xs, salidas, sesgo, r0, r1) }
        }
        pool.invokeAll(tareas).forEach { it.get() }
    }

    fun nuevoEstado() = EstadoNeuronal(capas, ctx, d)

    fun cerrar() { pool?.shutdown() }

    /** Índices del vocabulario en orden alfabético, para buscar por prefijo. */
    private val ordenAlfabetico: IntArray by lazy { (0 until tamVocab).sortedBy { vocab[it] }.toIntArray() }

    /** Índices de las palabras del vocabulario que empiezan por `prefijo`. */
    fun rangoPrefijo(prefijo: String): IntArray {
        val orden = ordenAlfabetico
        var lo = 0
        var hi = orden.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (vocab[orden[mid]] < prefijo) lo = mid + 1 else hi = mid }
        var fin = lo
        while (fin < orden.size && vocab[orden[fin]].startsWith(prefijo)) fin++
        return orden.copyOfRange(lo, fin)
    }

    /** Código de una palabra, o 0 (<unk>) si no está en el vocabulario. */
    fun codigo(palabra: String): Int = indice[palabra] ?: UNK

    /**
     * Log-probabilidades (log-softmax) de la siguiente palabra para todo el
     * vocabulario, dado el contexto (palabras ya en minúsculas, la más reciente
     * al final). Se antepone <s> y se usan las últimas ctx-1 palabras.
     */
    fun logProbs(contexto: List<String>): FloatArray {
        val ids = IntArray(1) { INICIO } + contexto.takeLast(ctx - 1).map { codigo(it) }
        return avanzar(nuevoEstado(), ids)
    }

    /**
     * Añade `nuevos` (códigos) a la ventana de `estado`, reutilizando las
     * posiciones ya calculadas, y devuelve las log-probabilidades de la
     * palabra siguiente. La ventana no puede pasar de ctx posiciones.
     * Con `salida` = false solo actualiza la caché (y devuelve un array vacío).
     */
    fun avanzar(estado: EstadoNeuronal, nuevos: IntArray, salida: Boolean = true): FloatArray {
        val p0 = estado.n
        val t = nuevos.size
        require(t > 0 && p0 + t <= ctx) { "ventana de ${p0 + t} posiciones (máximo $ctx)" }
        val x = Array(t) { i ->
            FloatArray(d).also { emb.fila(nuevos[i], it); for (j in 0 until d) it[j] += pos[(p0 + i) * d + j] }
        }
        val h = Array(t) { FloatArray(d) }
        val qkv = Array(t) { FloatArray(3 * d) }
        val atenc = Array(t) { FloatArray(d) }
        val tmp = Array(t) { FloatArray(d) }
        val oculta = Array(t) { FloatArray(4 * d) }
        val dh = d / cabezas
        val factor = 1f / sqrt(dh.toFloat())
        val pesos = FloatArray(ctx)

        for ((l, c) in bloques.withIndex()) {
            val kc = estado.k[l]
            val vc = estado.v[l]
            for (i in 0 until t) capaNorm(x[i], c.ln1w, c.ln1b, h[i])
            mult(c.qkv, h, qkv, c.qkvb)
            // Disposición de qkv: [3][cabezas][dh], como view(B,T,3,H,dh).
            for (i in 0 until t) {
                System.arraycopy(qkv[i], d, kc[p0 + i], 0, d)
                System.arraycopy(qkv[i], 2 * d, vc[p0 + i], 0, d)
            }
            // Atención causal sobre todas las posiciones anteriores (caché + nuevas).
            for (i in 0 until t) {
                val p = p0 + i
                val q = qkv[i]
                for (cab in 0 until cabezas) {
                    val o = cab * dh
                    var maximo = Float.NEGATIVE_INFINITY
                    for (s in 0..p) {
                        val ks = kc[s]
                        var punto = 0f
                        for (j in 0 until dh) punto += q[o + j] * ks[o + j]
                        pesos[s] = punto * factor
                        if (pesos[s] > maximo) maximo = pesos[s]
                    }
                    var total = 0f
                    for (s in 0..p) { pesos[s] = exp(pesos[s] - maximo); total += pesos[s] }
                    val a = atenc[i]
                    for (j in 0 until dh) a[o + j] = 0f
                    for (s in 0..p) {
                        val vs = vc[s]
                        val w = pesos[s] / total
                        for (j in 0 until dh) a[o + j] += w * vs[o + j]
                    }
                }
            }
            mult(c.proy, atenc, tmp, c.proyb)
            for (i in 0 until t) { for (j in 0 until d) x[i][j] += tmp[i][j]; capaNorm(x[i], c.ln2w, c.ln2b, h[i]) }
            mult(c.fc1, h, oculta, c.fc1b)
            for (i in 0 until t) { val o = oculta[i]; for (j in o.indices) o[j] = gelu(o[j]) }
            mult(c.fc2, oculta, tmp, c.fc2b)
            for (i in 0 until t) for (j in 0 until d) x[i][j] += tmp[i][j]
        }
        System.arraycopy(nuevos, 0, estado.ids, p0, t)
        estado.n = p0 + t
        if (!salida) return FloatArray(0)

        // Solo hace falta la última posición: salida atada a los embeddings.
        val hf = FloatArray(d)
        capaNorm(x[t - 1], lnw, lnb, hf)
        val logits = FloatArray(tamVocab)
        mult(emb, arrayOf(hf), arrayOf(logits), null)
        var maximo = Float.NEGATIVE_INFINITY
        for (v in logits) if (v > maximo) maximo = v
        var total = 0.0
        for (v in logits) total += exp((v - maximo).toDouble())
        val lse = maximo + ln(total).toFloat()
        for (i in logits.indices) logits[i] -= lse
        return logits
    }

    /**
     * Las k palabras más probables que empiezan por `prefijo` (vacío = siguiente
     * palabra), sin <unk> ni <s>. Devuelve pares (palabra, log-probabilidad).
     */
    fun sugerir(logProbs: FloatArray, prefijo: String = "", k: Int = 3): List<Pair<String, Float>> {
        val mejores = ArrayList<Pair<String, Float>>(k + 1)
        for (i in 2 until tamVocab) {
            val lp = logProbs[i]
            if (mejores.size == k && lp <= mejores[k - 1].second) continue
            val w = vocab[i]
            if (prefijo.isNotEmpty() && !w.startsWith(prefijo)) continue
            var pos = mejores.size
            while (pos > 0 && mejores[pos - 1].second < lp) pos--
            mejores.add(pos, w to lp)
            if (mejores.size > k) mejores.removeAt(k)
        }
        return mejores
    }

    companion object {
        const val UNK = 0
        const val INICIO = 1
        private val PALABRA = Regex("[a-záéíóúüñ]+(?:'[a-záéíóúüñ]+)?")

        /** Igual que tokenizar() de preparar.py: minúsculas y solo palabras. */
        fun tokenizar(texto: CharSequence): List<String> =
            PALABRA.findAll(texto.toString().lowercase()).map { it.value }.toList()

        private fun capaNorm(x: FloatArray, w: FloatArray, b: FloatArray, salida: FloatArray) {
            var media = 0f
            for (v in x) media += v
            media /= x.size
            var varianza = 0f
            for (v in x) { val e = v - media; varianza += e * e }
            val inv = 1f / sqrt(varianza / x.size + 1e-5f)
            for (j in x.indices) salida[j] = (x[j] - media) * inv * w[j] + b[j]
        }

        /** GELU exacta (como nn.GELU de PyTorch), con erf aproximada (error < 1,5e-7). */
        private fun gelu(x: Float): Float = 0.5f * x * (1f + erf(x / 1.4142135f))

        private fun erf(x: Float): Float {
            val t = 1f / (1f + 0.3275911f * abs(x))
            val y = 1f - (((((1.0614054f * t - 1.4531521f) * t) + 1.4214138f) * t - 0.28449672f) * t + 0.2548296f) * t *
                exp(-x * x)
            return if (x >= 0) y else -y
        }
    }
}
