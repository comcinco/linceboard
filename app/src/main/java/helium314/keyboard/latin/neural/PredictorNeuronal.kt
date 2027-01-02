/*
 * Une el modelo neuronal con el motor de sugerencias de HeliBoard.
 *
 * - Predicción de la siguiente palabra: el modelo propone sus mejores palabras
 *   y se mezclan con las del motor nativo (que conoce el historial del usuario).
 * - Mientras se escribe: el modelo reordena los candidatos del motor nativo
 *   (que conoce las teclas cercanas) según el contexto, y añade completados.
 *
 * El contexto es el texto anterior al cursor (hasta ~48 palabras, con las
 * frases anteriores), y se reutiliza el cálculo de las palabras ya vistas.
 *
 * El modelo se carga en segundo plano la primera vez que se escribe en español.
 * Mientras no está cargado, o si está desactivado en los ajustes, no cambia nada.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package helium314.keyboard.latin.neural

import android.content.Context
import helium314.keyboard.latin.NgramContext
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.suggestions.SuggestionResults
import helium314.keyboard.latin.utils.Log
import java.nio.ByteBuffer
import java.util.Locale

object PredictorNeuronal {
    private const val TAG = "PredictorNeuronal"
    private const val MODELO = "neural/transformador_base.tecl"
    private const val VOCAB = "neural/transformador_base_vocab.txt"
    private const val IDIOMA = "es"
    private const val MAX_CACHE = 8
    private const val COMPLETADOS = 3
    /** Ventaja (en log-probabilidad) a partir de la que las palabras juntas se autocorrigen; medido en PruebaJuntas. */
    private const val VENTAJA_AUTOCORREGIR = 3f
    private val juntas = HashMap<ModeloNeuronal, PalabrasJuntas>()

    @Volatile private var contextoApp: Context? = null
    @Volatile private var modelo: ModeloNeuronal? = null
    @Volatile private var inferencia: InferenciaIncremental? = null

    /** Caracteres que se leen antes del cursor (HeliBoard guarda 1024 en memoria). */
    const val CARACTERES_CONTEXTO = 600
    @Volatile private var textoAntes: CharSequence? = null
    @Volatile private var textoCompleto = false
    /** El texto antes de la palabra que se escribe, si el último contexto salió de él (para las zonas de pulsación). */
    private var textoSinPalabra: String? = null

    /** Da a las zonas de pulsación las probabilidades recién calculadas, con el texto al que corresponden. */
    private fun publicarZonas(m: ModeloNeuronal, lp: FloatArray) {
        val t = textoSinPalabra ?: return
        ZonasNeuronales.publicar(t, textoCompleto, lp, m)
    }
    @Volatile private var cargando = false
    @Volatile private var fallo = false

    private val cache = object : LinkedHashMap<List<Int>, FloatArray>(MAX_CACHE * 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Int>, FloatArray>?) = size > MAX_CACHE
    }

    /** Llamar al crear el servicio del teclado. No carga nada todavía. */
    fun preparar(context: Context) {
        contextoApp = context.applicationContext
        CorreccionesUsuario.preparar(context.applicationContext)
    }

    private fun cargarEnSegundoPlano() {
        val ctx = contextoApp ?: return
        synchronized(this) {
            if (modelo != null || cargando || fallo) return
            cargando = true
        }
        Thread({
            try {
                val t0 = System.currentTimeMillis()
                val datos = ctx.assets.open(MODELO).use { it.readBytes() }
                val vocab = ctx.assets.open(VOCAB).bufferedReader(Charsets.UTF_8).use { it.readLines() }
                    .dropLastWhile { it.isEmpty() }
                val hilos = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
                val m = ModeloNeuronal(ByteBuffer.wrap(datos), vocab, hilos)
                inferencia = InferenciaIncremental(m)
                modelo = m
                Log.i(TAG, "modelo cargado en ${System.currentTimeMillis() - t0} ms")
            } catch (e: Throwable) { // incluye OutOfMemoryError: el teclado sigue sin el modelo
                fallo = true
                Log.e(TAG, "no se pudo cargar el modelo neuronal", e)
            } finally {
                cargando = false
            }
        }, "carga-modelo-neuronal").apply { priority = Thread.MIN_PRIORITY }.start()
    }

    /** El modelo listo para usarse con este idioma, o null (y lo empieza a cargar si hace falta). */
    private fun modeloPara(locale: Locale): ModeloNeuronal? {
        if (locale.language != IDIOMA || !Settings.getValues().mNeuralPrediction) return null
        return modelo ?: run { cargarEnSegundoPlano(); null }
    }

    private val peso: Float get() = Settings.getValues().mNeuralWeight

    /** Si hace falta leer el texto anterior al cursor antes de pedir sugerencias. */
    fun quiereTexto(): Boolean = modelo != null && Settings.getValues().mNeuralPrediction

    /**
     * El texto anterior al cursor (incluida la palabra que se está escribiendo),
     * tal como lo da RichInputConnection. Se llama justo antes de pedir las
     * sugerencias, en el mismo hilo. Solo se guarda en memoria.
     */
    fun ponerTextoAntes(texto: CharSequence?) {
        textoAntes = texto?.toString()
        textoCompleto = texto != null && texto.length < CARACTERES_CONTEXTO
    }

    /**
     * Códigos del contexto: el texto anterior al cursor, sin la palabra que se
     * está escribiendo. Si no cuadra con el NgramContext de HeliBoard (texto
     * desfasado), se usan solo sus palabras, como antes.
     */
    fun idsContexto(m: ModeloNeuronal, tecleado: String, ngramContext: NgramContext): IntArray {
        textoSinPalabra = null
        val reserva = { (listOf(TextoNeuronal.FRASE) + contexto(ngramContext)).map { m.codigo(it) }.toIntArray() }
        var texto = textoAntes ?: return reserva()
        if (tecleado.isNotEmpty()) {
            if (!texto.endsWith(tecleado)) return reserva()
            texto = texto.substring(0, texto.length - tecleado.length)
        }
        val tokens = TextoNeuronal.tokens(texto, textoCompleto)
        if (tokens.isEmpty()) return reserva()
        // Comprobación: la última palabra tiene que ser la de NgramContext.
        val previa = ngramContext.getNthPrevWord(1)
        val esperada = when {
            ngramContext.isBeginningOfSentenceContext || ngramContext.prevWordCount == 0 -> null
            previa == null -> null
            else -> ModeloNeuronal.tokenizar(previa).lastOrNull()
        }
        val ultimaPalabra = tokens.lastOrNull { it != TextoNeuronal.FRASE }
        if (esperada != null && (tokens.last() == TextoNeuronal.FRASE || ultimaPalabra != esperada)) return reserva()
        textoSinPalabra = texto.toString()
        return tokens.map { m.codigo(it) }.toIntArray()
    }

    /** Palabras desde el inicio de la frase (como mucho las que da NgramContext), la más reciente al final. */
    fun contexto(ngramContext: NgramContext): List<String> {
        val palabras = ArrayList<String>()
        for (n in 1..ngramContext.prevWordCount) {
            if (ngramContext.isNthPrevWordBeginningOfSentence(n)) break
            val w = ngramContext.getNthPrevWord(n) ?: break
            val tokens = ModeloNeuronal.tokenizar(w)
            if (tokens.isEmpty()) break
            palabras.addAll(0, tokens)
        }
        return palabras
    }

    /** Una inferencia por contexto; al teclear letras se reutiliza, y entre palabras se reutiliza la caché K/V. */
    private fun logProbs(m: ModeloNeuronal, ids: IntArray): FloatArray {
        val clave = ids.toList()
        synchronized(cache) { cache[clave] }?.let { return it }
        val inf = inferencia ?: return m.avanzar(m.nuevoEstado(), ids.takeLast(m.ctx).toIntArray())
        val t0 = System.nanoTime()
        val lp = inf.logProbs(ids)
        Log.d(TAG, "${inf.calculadas} posiciones nuevas en ${(System.nanoTime() - t0) / 1_000_000} ms")
        synchronized(cache) { cache[clave] = lp }
        return lp
    }

    fun limpiarCache() = synchronized(cache) { cache.clear() }

    /**
     * Predicción de la siguiente palabra (sin letras tecleadas). Devuelve null
     * si el modelo no se usa, y entonces se quedan las sugerencias nativas.
     */
    fun predecir(nativas: SuggestionResults, ngramContext: NgramContext, locale: Locale): SuggestionResults? {
        val m = modeloPara(locale) ?: return null
        val lp = logProbs(m, idsContexto(m, "", ngramContext))
        publicarZonas(m, lp)
        val fuente = DiccionarioNeuronal.para(locale)

        val infos = ArrayList<SuggestedWordInfo>(nativas)
        val vistas = infos.mapTo(HashSet()) { it.word.lowercase() }
        val bonos = ArrayList<Float>()
        for (info in infos) bonos.add(if (esPersonal(info)) FusionNeuronal.BONO_PERSONAL else FusionNeuronal.BONO_NATIVO)
        for ((w, _) in m.sugerir(lp, "", nativas.capacity)) {
            if (!vistas.add(w)) continue
            infos.add(SuggestedWordInfo(w, "", 0, SuggestedWordInfo.KIND_PREDICTION, fuente,
                SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE))
            bonos.add(0f)
        }
        val lps = Array(infos.size) { FusionNeuronal.logProb(m, lp, infos[it].word) }
        val personal = nativas.indexOfFirst { esPersonal(it) } // nativas ya vienen ordenadas
        val orden = FusionNeuronal.ordenarPrediccion(lps, bonos.toFloatArray(), peso, personal)
        val puntuaciones = FusionNeuronal.reasignar(nativas.map { it.score }.toIntArray(), orden.size)
        val resultado = SuggestionResults(nativas.capacity, ngramContext, nativas.firstSuggestionExceedsConfidenceThreshold)
        orden.forEachIndexed { k, i -> resultado.add(infos[i].copy(score = puntuaciones[k])) }
        return resultado
    }

    /**
     * Mientras se escribe `tecleado`: reordena `candidatos` según el contexto y
     * añade completados del modelo. Devuelve null si el modelo no se usa.
     */
    fun reordenar(candidatos: List<SuggestedWordInfo>, tecleado: String, ngramContext: NgramContext,
                  locale: Locale): List<SuggestedWordInfo>? {
        if (candidatos.isEmpty()) return null
        val m = modeloPara(locale) ?: return null
        val ids = idsContexto(m, tecleado, ngramContext)
        val lp = logProbs(m, ids)
        publicarZonas(m, lp)

        val infos = ArrayList(candidatos)
        val prefijo = tecleado.lowercase()
        val vistas = infos.mapTo(HashSet()) { it.word.lowercase() }
        val minima = infos.minOf { it.score }
        val fuente = DiccionarioNeuronal.para(locale)
        if (ModeloNeuronal.tokenizar(prefijo) == listOf(prefijo)) {
            for ((w, l) in m.sugerir(lp, prefijo, COMPLETADOS)) {
                if (l < FusionNeuronal.LP_MINIMA_COMPLETADO || w == prefijo || !vistas.add(w)) continue
                infos.add(SuggestedWordInfo(w, "", minima, SuggestedWordInfo.KIND_COMPLETION, fuente,
                    SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE))
            }
        }
        val lps = Array(infos.size) { FusionNeuronal.logProb(m, lp, infos[it].word) }
        val nuevo = BooleanArray(infos.size) { it >= candidatos.size }
        val bonos = FloatArray(infos.size) { if (esPersonal(infos[it])) FusionNeuronal.BONO_PERSONAL_ESCRITURA else 0f }
        val costes = Array(infos.size) { i ->
            if (lps[i] == null) null else CanalErratas.costeEscribiendo(tecleado, infos[i].word, FusionNeuronal.COSTE_COMPLETAR)
        }
        val orden = FusionNeuronal.ordenarEscritura(infos.map { it.score }.toIntArray(), lps, peso, nuevo, bonos, costes)
        val puntuaciones = FusionNeuronal.reasignar(infos.map { it.score }.toIntArray(), orden.size)
        val resultado = orden.mapIndexedTo(ArrayList(orden.size + 1)) { k, i ->
            val original = infos[i]
            original.copy(score = puntuaciones[k]).also { it.wordToReplace = original.wordToReplace }
        }
        anadirPalabrasJuntas(m, ids, lp, tecleado, resultado, fuente)
        aplicarCorrecciones(locale, tecleado, resultado, fuente)
        return resultado
    }

    /**
     * Si lo tecleado son dos palabras sin espacio (la segunda quizá mal escrita), añade la división.
     * Con ventaja clara va la primera y se autocorrige al pulsar espacio; si no, va segunda, como sugerencia.
     */
    private fun anadirPalabrasJuntas(m: ModeloNeuronal, ids: IntArray, lp: FloatArray, tecleado: String,
                                     resultado: ArrayList<SuggestedWordInfo>, fuente: Dictionary) {
        val pj = synchronized(juntas) { juntas.getOrPut(m) { PalabrasJuntas(m) } }
        val d = try { pj.dividir(tecleado, lp) { id -> logProbs(m, ids + id) } } catch (e: Exception) { Log.w(TAG, "palabras juntas", e); null }
            ?: return
        resultado.removeAll { it.word.equals(d.texto, ignoreCase = true) }
        // Si explica lo tecleado mejor que cualquier palabra sola, va en el centro. Solo se autocorrige
        // con ventaja clara; si no, se queda como sugerencia (ver esDivisionDudosa).
        val segura = d.ventaja >= VENTAJA_AUTOCORREGIR
        val pos = if (d.ventaja > 0f || resultado.isEmpty()) 0 else 1
        val puntuacion = when {
            resultado.isEmpty() -> SuggestedWordInfo.MAX_SCORE / 2
            pos == 0 -> resultado[0].score + 1
            else -> resultado[0].score
        }
        val tipo = if (segura) SuggestedWordInfo.KIND_WHITELIST else SuggestedWordInfo.KIND_CORRECTION
        resultado.add(pos, SuggestedWordInfo(d.texto, "", puntuacion, tipo, fuente,
            SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE))
        Log.d(TAG, "palabras juntas: «$tecleado» → «${d.texto}» (ventaja ${"%.1f".format(d.ventaja)})")
    }

    /**
     * Lo que el usuario eligió otras veces para lo mismo tecleado va primero. Elegido al menos
     * dos veces más de las que lo deshizo, se autocorrige al pulsar espacio. Lo que deshizo baja.
     */
    private fun aplicarCorrecciones(locale: Locale, tecleado: String, resultado: ArrayList<SuggestedWordInfo>, fuente: Dictionary) {
        val preferida = CorreccionesUsuario.preferidas(locale, tecleado).firstOrNull()
        if (preferida != null) {
            resultado.removeAll { it.word.equals(preferida.palabra, ignoreCase = true) }
            val segura = preferida.neto >= 2
            val puntuacion = if (resultado.isEmpty()) SuggestedWordInfo.MAX_SCORE / 2 else resultado[0].score + 1
            resultado.add(0, SuggestedWordInfo(preferida.palabra, "", puntuacion,
                if (segura) SuggestedWordInfo.KIND_WHITELIST else SuggestedWordInfo.KIND_CORRECTION, fuente,
                SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE))
            return
        }
        val primera = resultado.firstOrNull() ?: return
        if (resultado.size > 1 && CorreccionesUsuario.esRechazada(locale, tecleado, primera.word)) {
            resultado.removeAt(0)
            resultado.add(1, primera.copy(score = resultado[0].score - 1).also { it.wordToReplace = primera.wordToReplace })
        }
    }

    /** Una división en dos palabras que va primera pero no es lo bastante segura para autocorregir. */
    fun esDivisionDudosa(info: SuggestedWordInfo?) = info != null && info.sourceDict is DiccionarioNeuronal
        && ' ' in info.word && !info.isKindOf(SuggestedWordInfo.KIND_WHITELIST)

    private fun esPersonal(info: SuggestedWordInfo) = when (info.sourceDict.mDictType) {
        Dictionary.TYPE_USER_HISTORY, Dictionary.TYPE_USER, Dictionary.TYPE_CONTACTS -> true
        else -> false
    }
}

/** Origen de las palabras que añade el modelo. No busca nada por sí mismo. */
class DiccionarioNeuronal private constructor(locale: Locale) : Dictionary(TYPE_NEURAL, locale) {
    override fun getSuggestions(
        composedData: ComposedData, ngramContext: NgramContext, proximityInfoHandle: Long,
        settingsValuesForSuggestion: SettingsValuesForSuggestion, sessionId: Int, weightForLocale: Float,
        inOutWeightOfLangModelVsSpatialModel: FloatArray
    ): ArrayList<SuggestedWordInfo>? = null

    override fun isInDictionary(word: String) = false

    companion object {
        const val TYPE_NEURAL = "neural"
        private val porIdioma = HashMap<Locale, DiccionarioNeuronal>()
        fun para(locale: Locale) = synchronized(porIdioma) { porIdioma.getOrPut(locale) { DiccionarioNeuronal(locale) } }
    }
}
