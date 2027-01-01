/*
 * Memoria de las correcciones del usuario: qué palabra eligió cuando tecleó algo y qué
 * autocorrecciones deshizo. Se guarda en el teléfono (un archivo por idioma) y no sale de él.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package helium314.keyboard.latin.neural

import android.content.Context
import helium314.keyboard.latin.utils.Log
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

object CorreccionesUsuario {
    private const val TAG = "CorreccionesUsuario"
    private const val MAXIMO = 3000

    /** Lo tecleado (en minúsculas) → palabra elegida → recuento. */
    class Par(val palabra: String, var elegida: Int = 0, var rechazada: Int = 0) {
        /** Una vez deshecha, cuenta el doble: quitar una autocorrección molesta más que no tenerla. */
        val neto get() = elegida - 2 * rechazada
    }

    private var dir: File? = null
    private val porIdioma = HashMap<String, LinkedHashMap<String, MutableList<Par>>>()
    private val escritor = Executors.newSingleThreadExecutor { Thread(it, TAG).apply { isDaemon = true } }

    fun preparar(context: Context) {
        if (dir == null) dir = File(context.filesDir, "correcciones")
    }

    /** El usuario tocó `elegida` en la barra mientras tenía `tecleado`. */
    fun elegida(locale: Locale, tecleado: String, elegida: String) {
        if (!valida(tecleado, elegida)) return
        cambiar(locale, tecleado, elegida) { it.elegida++; if (it.rechazada > 0) it.rechazada-- }
    }

    /** El usuario deshizo la autocorrección `tecleado` → `corregida` (o se quedó con lo tecleado). */
    fun rechazada(locale: Locale, tecleado: String, corregida: String) {
        if (!valida(tecleado, corregida)) return
        cambiar(locale, tecleado, corregida) { it.rechazada++; if (it.elegida > 0) it.elegida-- }
    }

    /** Pares con balance positivo para lo tecleado, de mayor a menor. */
    fun preferidas(locale: Locale, tecleado: String): List<Par> = synchronized(this) {
        tabla(locale)[tecleado.lowercase()]?.filter { it.neto > 0 }?.sortedByDescending { it.neto } ?: emptyList()
    }

    /** Si el usuario ha deshecho más veces de las que ha elegido la corrección `tecleado` → `palabra`. */
    fun esRechazada(locale: Locale, tecleado: String, palabra: String?): Boolean {
        if (palabra == null) return false
        return synchronized(this) {
            tabla(locale)[tecleado.lowercase()]?.any { it.palabra.equals(palabra, ignoreCase = true) && it.neto < 0 } == true
        }
    }

    private fun valida(tecleado: String, palabra: String) =
        tecleado.isNotBlank() && palabra.isNotBlank() && !tecleado.equals(palabra, ignoreCase = true)
            && tecleado.length <= 30 && palabra.length <= 40 && '\t' !in palabra && '\n' !in palabra

    private fun cambiar(locale: Locale, tecleado: String, palabra: String, accion: (Par) -> Unit) {
        synchronized(this) {
            val t = tabla(locale)
            val clave = tecleado.lowercase()
            val lista = t.remove(clave) ?: mutableListOf()
            t[clave] = lista // al final: la más reciente
            val par = lista.firstOrNull { it.palabra.equals(palabra, ignoreCase = true) } ?: Par(palabra).also { lista.add(it) }
            accion(par)
            lista.removeAll { it.elegida == 0 && it.rechazada == 0 }
            if (lista.isEmpty()) t.remove(clave)
            while (t.size > MAXIMO) t.remove(t.keys.first())
            guardar(locale, t)
        }
    }

    private fun archivo(locale: Locale) = dir?.let { File(it, locale.toLanguageTag() + ".tsv") }

    private fun tabla(locale: Locale) = porIdioma.getOrPut(locale.toLanguageTag()) {
        LinkedHashMap<String, MutableList<Par>>().also { t ->
            try {
                archivo(locale)?.takeIf { it.isFile }?.forEachLine { linea ->
                    val c = linea.split('\t')
                    if (c.size == 4) t.getOrPut(c[0]) { mutableListOf() }
                        .add(Par(c[1], c[2].toIntOrNull() ?: 0, c[3].toIntOrNull() ?: 0))
                }
            } catch (e: Exception) { Log.w(TAG, "no se pueden leer las correcciones", e) }
        }
    }

    private fun guardar(locale: Locale, t: Map<String, List<Par>>) {
        val f = archivo(locale) ?: return
        val texto = buildString {
            for ((k, lista) in t) for (p in lista) append(k).append('\t').append(p.palabra).append('\t')
                .append(p.elegida).append('\t').append(p.rechazada).append('\n')
        }
        escritor.execute {
            try {
                f.parentFile?.mkdirs()
                val tmp = File(f.path + ".tmp")
                tmp.writeText(texto)
                tmp.renameTo(f)
            } catch (e: Exception) { Log.w(TAG, "no se pueden guardar las correcciones", e) }
        }
    }

    /** Borra todo lo aprendido (al borrar el historial del usuario). */
    fun borrar() = synchronized(this) {
        porIdioma.clear()
        escritor.execute { dir?.deleteRecursively() }
    }
}
