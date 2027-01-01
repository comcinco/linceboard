// Mide la corrección de palabras juntas (PalabrasJuntas) con frases de prueba que el modelo no ha visto.
//  - juntas: dos palabras sin espacio, la segunda con una errata (o sin ella): ¿acierta la división?
//  - errata: una palabra con una errata: ¿la divide por error?
//  - a medias: una palabra a medio escribir: ¿la divide por error?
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
        val s = when (r.nextInt(5)) {
            0 -> w.substring(0, i) + vecina(w[i], r) + w.substring(i + 1)
            1 -> if (w.length > 3) w.removeRange(i, i + 1) else w
            2 -> w.substring(0, i) + vecina(w[i], r) + w.substring(i)
            3 -> if (i < w.length - 1) w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2) else w
            else -> if (w.any { it in TILDE }) w.map { TILDE[it] ?: it }.joinToString("") else w
        }
        if (s != w) return s
    }
    return w
}

fun main(args: Array<String>) {
    val m = ModeloNeuronal(ByteBuffer.wrap(File(args[0]).readBytes()), File(args[1]).readLines().dropLastWhile { it.isEmpty() }, 4)
    val toks = TextoNeuronal.tokens(File(args[2]).readLines().take(args[3].toInt()).joinToString("\n"), completo = true)
    val ids = toks.map { m.codigo(it) }.toIntArray()
    val n = args[4].toInt()
    val pj = PalabrasJuntas(m)
    val inc = InferenciaIncremental(m)
    val r = Random(7)
    data class Caso(val tipo: String, val ctx: IntArray, val tecleado: String, val esperado: String?)
    val casos = ArrayList<Caso>()
    val pos = (20 until ids.size - 2).shuffled(r)
    var p = 0
    fun palabra(i: Int) = m.vocab[ids[i]]
    while (casos.count { it.tipo == "juntas" } < n && p < pos.size) { val t = pos[p++]
        if (ids[t] <= 1 || ids[t + 1] <= 1) continue
        val w1 = palabra(t); val w2 = palabra(t + 1); if (w2.length < 3) continue
        val tec = w1 + (if (r.nextInt(4) == 0) w2 else errata(w2, r))
        if (m.codigo(tec) != 0) continue
        casos.add(Caso("juntas", ids.copyOfRange(0, t), tec, "$w1 $w2")) }
    while (casos.count { it.tipo == "errata" } < n && p < pos.size) { val t = pos[p++]
        if (ids[t] <= 1 || palabra(t).length < 4) continue
        val tec = errata(palabra(t), r); if (m.codigo(tec) != 0) continue
        casos.add(Caso("errata", ids.copyOfRange(0, t), tec, null)) }
    while (casos.count { it.tipo == "a medias" } < n && p < pos.size) { val t = pos[p++]
        if (ids[t] <= 1 || palabra(t).length < 6) continue
        val w = palabra(t); val tec = w.substring(0, 4 + r.nextInt(w.length - 4)); if (m.codigo(tec) != 0) continue
        casos.add(Caso("a medias", ids.copyOfRange(0, t), tec, null)) }

    // Palabras bien escritas que el modelo no conoce (nombres, palabras raras): no se deben dividir.
    for (t in pos) { if (casos.count { it.tipo == "rara" } >= n) break
        if (ids[t] != 0 || toks[t].length < 4 || toks[t].any { it !in "abcdefghijklmnopqrstuvwxyzáéíóúüñ" }) continue
        casos.add(Caso("rara", ids.copyOfRange(0, t), toks[t], null)) }

    // Se calculan una vez las log-probabilidades de cada contexto.
    val lps = casos.map { inc.logProbs(it.ctx) }
    val tras = HashMap<Pair<Int, Int>, FloatArray>()
    val ajustes = args.drop(5).map { a -> a.split(",").map { it.toFloat() } }.ifEmpty { listOf(listOf(-1f, -8f, 1f)) }
    for ((margen, base, porLetra) in ajustes) {
        PalabrasJuntas.MARGEN = margen; PalabrasJuntas.C_DESCONOCIDA = base; PalabrasJuntas.C_DESCONOCIDA_LETRA = porLetra
        val ok = HashMap<String, Int>(); val total = HashMap<String, Int>(); var ms = 0L; var maxMs = 0L
        val llamadas = HashMap<String, Int>()
        val ventajasBien = ArrayList<Float>(); val ventajasMal = ArrayList<Float>()
        val fallos = ArrayList<String>()
        for ((k, c) in casos.withIndex()) {
            val t0 = System.nanoTime()
            val d = pj.dividir(c.tecleado, lps[k]) { id -> llamadas.merge(c.tipo, 1, Int::plus); tras.getOrPut(k to id) { inc.logProbs(c.ctx + id) } }
            val dt = (System.nanoTime() - t0) / 1_000_000; ms += dt; maxMs = maxOf(maxMs, dt)
            total.merge(c.tipo, 1, Int::plus)
            val bien = if (c.esperado != null) d?.texto == c.esperado else d == null
            if (d != null) (if (bien) ventajasBien else ventajasMal).add(d.ventaja)
            if (bien) ok.merge(c.tipo, 1, Int::plus) else if (fallos.size < 12 || (c.tipo == "rara" && fallos.size < 20)) fallos.add("${c.tipo}: «${c.tecleado}» → ${d?.texto ?: "—"}" + (c.esperado?.let { " (esperado «$it»)" } ?: ""))
        }
        println("margen $margen · palabra desconocida $base − $porLetra por letra")
        for (tipo in listOf("juntas", "errata", "a medias", "rara")) {
            val o = ok[tipo] ?: 0; val tt = total[tipo] ?: 1
            println("  %-9s %s %.1f %% (%d de %d) · %.2f llamadas al modelo por caso".format(tipo, if (tipo == "juntas") "aciertos" else "sin dividir", 100.0 * o / tt, o, tt, (llamadas[tipo] ?: 0).toDouble() / tt))
        }
        println("  tiempo medio %.1f ms, máximo %d ms (incluye calcular el modelo la primera vez)".format(ms.toDouble() / casos.size, maxMs))
        for (u in listOf(0f, 2f, 3f, 4f, 6f)) println("  ventaja ≥ %.0f: %d divisiones bien, %d mal".format(u, ventajasBien.count { it >= u }, ventajasMal.count { it >= u }))
        fallos.forEach { println("    $it") }
    }
    m.cerrar()
}
