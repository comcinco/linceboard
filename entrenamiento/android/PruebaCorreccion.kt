// Mide cuánto peso debe tener el modelo de erratas (CanalErratas) frente al contexto (el modelo
// neuronal) al elegir la corrección de una palabra mal escrita.
//  Candidatas: todas las palabras del vocabulario a poca distancia de lo tecleado (como hace el
//  motor nativo). Puntuación: log P(palabra | contexto) − λ · coste de la errata.
//  También se prueba una señal de frecuencia (log P sin contexto), parecida a la del diccionario nativo.
import helium314.keyboard.latin.neural.*
import java.io.File
import java.nio.ByteBuffer
import kotlin.random.Random

val FILAS = arrayOf("qwertyuiop", "asdfghjklñ", "zxcvbnm")
fun vecina(c: Char, r: Random): Char {
    for ((f, fila) in FILAS.withIndex()) { val i = fila.indexOf(c); if (i >= 0) {
        val op = ArrayList<Char>()
        for (g in f - 1..f + 1) if (g in FILAS.indices) for (d in i - 1..i + 1) if (d in FILAS[g].indices && FILAS[g][d] != c) op.add(FILAS[g][d])
        return op[r.nextInt(op.size)] } }
    return c
}
val TILDE = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u')
fun errata(w: String, r: Random): String {
    repeat(20) {
        val i = r.nextInt(w.length)
        // En el móvil, casi todas las erratas son teclas vecinas.
        val s = when (r.nextInt(10)) {
            in 0..5 -> w.substring(0, i) + vecina(w[i], r) + w.substring(i + 1)
            6 -> if (w.length > 3) w.removeRange(i, i + 1) else w
            7 -> w.substring(0, i) + vecina(w[i], r) + w.substring(i)
            8 -> if (i < w.length - 1) w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2) else w
            else -> if (w.any { it in TILDE }) w.map { TILDE[it] ?: it }.joinToString("") else w
        }
        if (s != w) return s
    }
    return w
}

class Cand(val id: Int, val coste: Float)

fun main(args: Array<String>) {
    val m = ModeloNeuronal(ByteBuffer.wrap(File(args[0]).readBytes()), File(args[1]).readLines().dropLastWhile { it.isEmpty() }, 4)
    val toks = TextoNeuronal.tokens(File(args[2]).readLines().take(args[3].toInt()).joinToString("\n"), completo = true)
    val ids = toks.map { m.codigo(it) }.toIntArray()
    val n = args[4].toInt()
    val r = Random(11)
    val formas = Array(m.vocab.size) { CanalErratas.sinTildes(m.vocab[it]) }
    val letras = "abcdefghijklmnopqrstuvwxyzáéíóúüñ"
    fun candidatas(tec: String): List<Cand> {
        val t = CanalErratas.sinTildes(tec)
        val res = ArrayList<Cand>()
        for (id in 2 until formas.size) {
            val f = formas[id]
            if (f.isEmpty() || f.length < t.length - 2 || f.length > t.length + 2 || f[0] !in letras) continue
            val c = CanalErratas.coste(t, f, -9f)
            if (c <= 9f) res.add(Cand(id, c + CanalErratas.costeTildes(tec, m.vocab[id])))
        }
        return res
    }
    // Frecuencia sin contexto: log P de la palabra tras el inicio de frase, promedio sobre varios contextos.
    val uni = run {
        val acc = DoubleArray(m.vocab.size); var k = 0
        for (t in (50 until ids.size step maxOf(1, ids.size / 60)).take(60)) {
            val lp = m.avanzar(m.nuevoEstado(), ids.copyOfRange(maxOf(0, t - m.ctx + 1), t + 1))
            for (i in lp.indices) acc[i] += kotlin.math.exp(lp[i].toDouble()); k++
        }
        FloatArray(acc.size) { kotlin.math.ln(acc[it] / k + 1e-12).toFloat() }
    }

    val lambdas = floatArrayOf(0f, 0.5f, 1f, 1.5f, 2f, 2.5f, 3f, 3.5f, 4f, 5f)
    val pesosUni = floatArrayOf(0f, 0.3f)
    val aciertos = Array(pesosUni.size) { IntArray(lambdas.size) }
    var casos = 0; var sinCandidata = 0
    val pos = (20 until ids.size - 1).shuffled(r)
    var p = 0
    while (casos < n && p < pos.size) {
        val t = pos[p++]
        val w = m.vocab[ids[t]]
        if (ids[t] <= 1 || w.length < 4 || w.any { it !in letras }) continue
        val tec = errata(w, r)
        if (m.codigo(tec) != ModeloNeuronal.UNK) continue // erratas que dan otra palabra: otro problema
        val cs = candidatas(tec)
        if (cs.none { it.id == ids[t] }) { sinCandidata++; continue }
        val lp = m.avanzar(m.nuevoEstado(), ids.copyOfRange(maxOf(0, t - m.ctx + 1), t))
        casos++
        for ((u, pu) in pesosUni.withIndex()) for ((k, l) in lambdas.withIndex()) {
            val mejor = cs.maxBy { (1 - pu) * lp[it.id] + pu * uni[it.id] - l * it.coste }
            if (mejor.id == ids[t]) aciertos[u][k]++
        }
    }
    println("casos $casos (sin la palabra buena entre las candidatas: $sinCandidata)")
    for ((u, pu) in pesosUni.withIndex()) {
        println("peso de la frecuencia sin contexto $pu:")
        for ((k, l) in lambdas.withIndex()) println("  λ %.2f  aciertos %.1f %%".format(l, 100.0 * aciertos[u][k] / casos))
    }

    // Los casos de las capturas.
    fun ejemplo(contexto: String, tec: String) {
        val cid = (listOf(TextoNeuronal.FRASE) + TextoNeuronal.tokens(contexto, completo = true)).map { m.codigo(it) }.toIntArray()
        val lp = m.avanzar(m.nuevoEstado(), cid.takeLast(m.ctx - 1).toIntArray())
        println("«$contexto» + «$tec»:")
        for (l in floatArrayOf(1f, 2f, 3f)) {
            val top = candidatas(tec).sortedByDescending { lp[it.id] - l * it.coste }.take(4)
            println("  λ $l: " + top.joinToString { "%s (lp %.1f, coste %.1f)".format(m.vocab[it.id], lp[it.id], it.coste) })
        }
    }
    ejemplo("se supone que la del centro es la", "sigerrncia")
    ejemplo("la palabra que coloca en el centro de las sugerencias , se supone que", "landel")
}
