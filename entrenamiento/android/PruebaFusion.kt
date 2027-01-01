import helium314.keyboard.latin.neural.FusionNeuronal
import helium314.keyboard.latin.neural.ModeloNeuronal
import java.io.File
import java.nio.ByteBuffer

lateinit var m: ModeloNeuronal
var fallos = 0
fun check(nombre: String, ok: Boolean, detalle: String) { if (!ok) fallos++; println((if (ok) "OK   " else "FALLO ") + nombre + " · " + detalle) }

fun escribir(ctx: String, tecleado: String, nativos: List<Pair<String, Int>>, peso: Float = 1f): List<Pair<String, Int>> {
    val lp = m.logProbs(ModeloNeuronal.tokenizar(ctx))
    val cands = nativos.toMutableList()
    val vistos = cands.map { it.first }.toMutableSet()
    val minima = cands.minOf { it.second }
    val nuevos = mutableListOf<Boolean>().apply { repeat(cands.size) { add(false) } }
    for ((w, l) in m.sugerir(lp, tecleado, 3)) if (l >= FusionNeuronal.LP_MINIMA_COMPLETADO && w != tecleado && vistos.add(w)) { cands.add(w to minima); nuevos.add(true) }
    val lps = Array(cands.size) { FusionNeuronal.logProb(m, lp, cands[it].first) }
    val orden = FusionNeuronal.ordenarEscritura(cands.map { it.second }.toIntArray(), lps, peso, nuevos.toBooleanArray())
    val p = FusionNeuronal.reasignar(cands.map { it.second }.toIntArray(), orden.size)
    return orden.mapIndexed { k, i -> cands[i].first to p[k] }
}

fun predecir(ctx: String, nativos: List<Pair<String, Boolean>>): List<String> {
    val lp = m.logProbs(ModeloNeuronal.tokenizar(ctx))
    val ws = nativos.map { it.first }.toMutableList()
    val bonos = nativos.map { if (it.second) FusionNeuronal.BONO_PERSONAL else FusionNeuronal.BONO_NATIVO }.toMutableList()
    for ((w, _) in m.sugerir(lp, "", 18)) if (w !in ws) { ws.add(w); bonos.add(0f) }
    val orden = FusionNeuronal.ordenarPrediccion(Array(ws.size) { FusionNeuronal.logProb(m, lp, ws[it]) }, bonos.toFloatArray(), 1f, nativos.indexOfFirst { it.second })
    return orden.map { ws[it] }
}

fun main(args: Array<String>) {
    m = ModeloNeuronal(ByteBuffer.wrap(File(args[0]).readBytes()), File(args[1]).readLines().dropLastWhile { it.isEmpty() })

    val sinNativos = predecir("no sé lo que", emptyList())
    val lp = m.logProbs(listOf("no", "sé", "lo", "que"))
    check("predicción sin nativas = modelo", sinNativos.take(3) == m.sugerir(lp, "", 3).map { it.first }, sinNativos.take(5).toString())
    val conHistorial = predecir("no sé lo que", listOf("pasa" to false, "zanahoria" to true))
    check("el historial del usuario sube, pero no se impone a todo", conHistorial.indexOf("zanahoria") == 2, conHistorial.take(6).toString())

    val r1 = escribir("tal", "ve", listOf("ves" to 1_000_000, "vez" to 1_000_000, "ver" to 1_000_000))
    check("contexto 'tal ve' -> vez", r1[0].first == "vez", r1.toString())
    val r2 = escribir("no lo", "ve", listOf("vez" to 1_000_000, "ves" to 1_000_000, "ver" to 1_000_000))
    check("contexto 'no lo ve' -> ves", r2[0].first == "ves", r2.toString())
    val r3 = escribir("voy a", "casa", listOf("casa" to 2_100_000, "cada" to 900_000, "casas" to 950_000))
    check("palabra exacta tecleada se mantiene", r3[0].first == "casa", r3.toString())
    val r4 = escribir("no me", "gus", listOf("gusto" to 800_000, "gustan" to 790_000, "gusta" to 780_000))
    check("'no me gus' -> gusta", r4[0].first == "gusta", r4.toString())
    val r5 = escribir("muchas", "gra", listOf("grande" to 800_000))
    check("completado del modelo no queda el primero", r5[0].first == "grande" && r5.any { it.first == "gracias" }, r5.toString())
    check("puntuaciones estrictamente decrecientes", r5.zipWithNext().all { (a, b) -> a.second > b.second }, r5.map { it.second }.toString())
    val r6 = escribir("tal", "ve", listOf("ves" to 1_000_000, "vez" to 1_000_000, "🙂" to 990_000))
    check("el modelo no sube el emoji", r6.last().first == "🙂" || r6.indexOfFirst { it.first == "🙂" } >= 2, r6.toString())
    println(if (fallos == 0) "TODO BIEN" else "$fallos FALLOS")
}
