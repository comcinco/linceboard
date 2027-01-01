// Simula escribir el texto de prueba palabra a palabra con la caché K/V.
import helium314.keyboard.latin.neural.*
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

fun main(args: Array<String>) {
    val hilos = args[3].toInt()
    val m = ModeloNeuronal(ByteBuffer.wrap(File(args[0]).readBytes()), File(args[1]).readLines().dropLastWhile { it.isEmpty() }, hilos)
    val texto = File(args[2]).readLines().take(args[5].toInt()).joinToString("\n")
    val toks = TextoNeuronal.tokens(texto, completo = true)
    val ids = toks.map { m.codigo(it) }.toIntArray()
    check(ids[0] == ModeloNeuronal.INICIO)
    val inc = InferenciaIncremental(m)
    repeat(5) { m.logProbs(listOf("hola", "qué", "tal")) }
    var aciertos = 0; var casos = 0; var maxDif = 0f; var aciertosAntes = 0
    val tiempos = ArrayList<Long>(); val calc = ArrayList<Int>()
    File(args[4]).printWriter().use { out ->
        for (t in 1 until ids.size) {
            if (ids[t] <= 1) continue            // el objetivo tiene que ser una palabra conocida
            val t0 = System.nanoTime()
            val lp = inc.logProbs(ids.copyOfRange(0, t))
            tiempos.add(System.nanoTime() - t0); calc.add(inc.calculadas)
            val top = m.sugerir(lp, "", 3).map { m.codigo(it.first) }
            casos++; if (ids[t] in top) aciertos++
            if (args.size > 6) {   // como antes: <s> + las 3 últimas palabras de la frase
                var i = t; val frase = ArrayList<String>()
                while (i > 0 && ids[i - 1] != ModeloNeuronal.INICIO && frase.size < 3) { i--; frase.add(0, m.vocab[ids[i]]) }
                if (ids[t] in m.sugerir(m.logProbs(frase), "", 3).map { m.codigo(it.first) }) aciertosAntes++
            }
            if (casos % 25 == 0) {                 // comprobar contra el cálculo desde cero
                val v = inc.ventanaUsada
                val ref = m.avanzar(m.nuevoEstado(), v)
                for (i in lp.indices) maxDif = maxOf(maxDif, abs(lp[i] - ref[i]))
                out.println(v.joinToString(" ") + "\t" + top.joinToString(" "))
            }
        }
    }
    val ord = tiempos.sorted()
    println("palabras: $casos · top-3 ${"%.1f".format(100.0 * aciertos / casos)} %" + if (args.size > 6) " · antes (3 palabras): ${"%.1f".format(100.0 * aciertosAntes / casos)} %" else "")
    println("caché frente a cálculo desde cero: |Δ log-prob| máx ${"%.6f".format(maxDif)}")
    println("hilos $hilos · tiempo por palabra: mediana ${"%.1f".format(ord[ord.size / 2] / 1e6)} ms · p95 ${"%.1f".format(ord[ord.size * 95 / 100] / 1e6)} ms · máx ${"%.1f".format(ord.last() / 1e6)} ms")
    println("posiciones calculadas por palabra: media ${"%.2f".format(calc.average())} · máx ${calc.max()} · más de 4: ${calc.count { it > 4 }}")
    m.cerrar()
}
