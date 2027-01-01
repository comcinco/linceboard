// Prueba de las zonas de pulsación con un QWERTY español simulado (teclas de 100 × 150).
import helium314.keyboard.latin.neural.*
import java.io.File
import java.nio.ByteBuffer

val W = 100f; val H = 150f
val filas = listOf("qwertyuiop" to 0f, "asdfghjklñ" to 0f, "zxcvbnm" to 150f)
val teclas = filas.flatMapIndexed { f, (letras, desp) -> letras.mapIndexed { i, c -> TeclaZona(c.code, desp + i * W, f * H, W, H) } } +
    TeclaZona(32, 250f, 3 * H, 500f, H)   // espacio
fun tecla(c: Char) = teclas.indexOfFirst { it.codigo == c.code }
fun tocada(x: Float, y: Float) = teclas.indexOfFirst { x >= it.izquierda && x < it.izquierda + it.ancho && y >= it.arriba && y < it.arriba + it.alto }
var fallos = 0
fun check(n: String, ok: Boolean, d: String) { if (!ok) fallos++; println((if (ok) "OK    " else "FALLO ") + "$n · $d") }

fun main(args: Array<String>) {
    val m = ModeloNeuronal(ByteBuffer.wrap(File(args[0]).readBytes()), File(args[1]).readLines().dropLastWhile { it.isEmpty() })
    fun probar(nombre: String, contexto: String, tecleado: String, x: Float, y: Float, esperada: Char) {
        val lp = m.logProbs(TextoNeuronal.tokens(contexto, true).drop(1))
        ZonasNeuronales.publicar(contexto, true, lp, m)
        val d = ZonasNeuronales.distribucion(contexto + tecleado)
        val t = tocada(x, y)
        val r = if (d == null) t else ZonasNeuronales.elegir(teclas, t, x, y, d)
        val top = d?.withIndex()?.sortedByDescending { it.value }?.take(3)?.joinToString { "${ZonasNeuronales.LETRAS[it.index]} ${"%.0f".format(100 * Math.exp(it.value.toDouble()))}%" }
        check(nombre, r >= 0 && teclas[r].codigo == esperada.code, "tocada «${teclas[t].codigo.toChar()}», elegida «${teclas[r].codigo.toChar()}» · siguiente letra: $top")
    }
    val fila2 = 1.5f * H
    // "muchas gr": a (gracias) frente a s, tocando dentro de la s
    probar("'muchas gr', 10 % dentro de la s → a", "muchas ", "gr", tecla('s').let { teclas[it].izquierda } + 10, fila2, 'a')
    probar("'muchas gr', 40 % dentro de la s → s", "muchas ", "gr", teclas[tecla('s')].izquierda + 40, fila2, 's')
    probar("'muchas gr', centro de la s → s", "muchas ", "gr", teclas[tecla('s')].izquierda + 50, fila2, 's')
    // "no sé lo qu": e (que) frente a w, tocando dentro de la w
    probar("'no sé lo qu', 15 % dentro de la w → e", "no sé lo ", "qu", teclas[tecla('e')].izquierda - 15, 0.5f * H, 'e')
    // vertical: "tengo hamb" → r (hambre) frente a f, debajo
    probar("'tengo hamb', 10 % dentro de la f → r", "tengo ", "hamb", teclas[tecla('r')].izquierda + 50, H + 15, 'r')
    // sin información (prefijo imposible): no cambia nada
    probar("prefijo imposible 'xq' → la tecla tocada", "hola ", "xq", teclas[tecla('s')].izquierda + 5, fila2, 's')
    // texto que no coincide con lo publicado: sin ayuda
    ZonasNeuronales.publicar("muchas ", true, m.logProbs(listOf("muchas")), m)
    check("contexto distinto → sin ayuda", ZonasNeuronales.distribucion("pocas gr") == null, "")
    check("mismo contexto → con ayuda", ZonasNeuronales.distribucion("muchas gr") != null, "")
    // la barra espaciadora nunca cambia
    val d = ZonasNeuronales.distribucion("muchas gr")!!
    val esp = teclas.indexOfFirst { it.codigo == 32 }
    check("espacio no cambia", ZonasNeuronales.elegir(teclas, esp, 300f, 3 * H + 5, d) == esp, "")
    // tiempo
    val t0 = System.nanoTime(); repeat(1000) { ZonasNeuronales.distribucionLetras(m, FloatArray(m.tamVocab) { 1e-5f }, "") }
    println("distribución con prefijo vacío (peor caso): ${"%.2f".format((System.nanoTime() - t0) / 1e9)} ms por cálculo")
    println(if (fallos == 0) "TODO BIEN" else "$fallos FALLOS")
}
