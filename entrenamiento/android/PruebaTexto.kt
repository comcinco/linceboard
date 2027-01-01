import helium314.keyboard.latin.neural.TextoNeuronal
fun main() {
    val casos = listOf(
        Triple("¡Hola! ¿Qué tal estás? Yo bien,\ngracias. Oye, mañana ", true, "<s> hola <s> qué tal estás <s> yo bien <s> gracias <s> oye mañana"),
        Triple("taba diciendo que no. Vale, pues ", false, "diciendo que no <s> vale pues"),
        Triple("", true, "<s>"),
        Triple("Son las 3:45 😀 y no ha venido...", true, "<s> son las y no ha venido <s>"),
    )
    var fallos = 0
    for ((t, c, esperado) in casos) {
        val r = TextoNeuronal.tokens(t, c).joinToString(" ")
        val ok = r == esperado; if (!ok) fallos++
        println((if (ok) "OK    " else "FALLO ") + "«${t.replace("\n", "⏎")}» → $r")
    }
    println(if (fallos == 0) "TODO BIEN" else "$fallos FALLOS")
}
