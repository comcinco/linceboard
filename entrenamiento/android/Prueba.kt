// Prueba en JVM: lee contextos (una línea = palabras separadas por espacios),
// escribe por línea las 5 mejores palabras con su log-probabilidad, y mide el tiempo.
import helium314.keyboard.latin.neural.ModeloNeuronal
import java.io.File
import java.nio.ByteBuffer

fun main(args: Array<String>) {
    val t0 = System.nanoTime()
    val modelo = ModeloNeuronal(ByteBuffer.wrap(File(args[0]).readBytes()), File(args[1]).readLines().dropLastWhile { it.isEmpty() })
    System.err.println("carga: ${(System.nanoTime() - t0) / 1_000_000} ms · vocab ${modelo.tamVocab} · d ${modelo.d} · capas ${modelo.capas}")
    val lineas = File(args[2]).readLines()
    repeat(20) { modelo.logProbs(listOf("qué", "te")) } // calentar el JIT
    val tiempos = ArrayList<Long>()
    File(args[3]).printWriter().use { out ->
        for (l in lineas) {
            val ctx = l.split(" ").filter { it.isNotEmpty() }
            val t = System.nanoTime()
            val lp = modelo.logProbs(ctx)
            tiempos.add(System.nanoTime() - t)
            out.println(modelo.sugerir(lp, "", 5).joinToString("\t") { "${it.first}:${it.second}" })
        }
    }
    tiempos.sort()
    System.err.println("inferencia: mediana ${tiempos[tiempos.size / 2] / 1_000_000.0} ms · p95 ${tiempos[tiempos.size * 95 / 100] / 1_000_000.0} ms (${lineas.size} contextos, 1 hilo)")
}
