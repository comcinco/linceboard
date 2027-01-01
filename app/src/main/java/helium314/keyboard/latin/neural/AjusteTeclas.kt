/*
 * Une las zonas de pulsación (ZonasNeuronales) con el detector de teclas de
 * HeliBoard. Se llama desde KeyDetector.detectHitKey, en el hilo de la interfaz.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package helium314.keyboard.latin.neural

import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.latin.settings.Settings

object AjusteTeclas {
    /** La tecla a usar para un toque en (x, y): la tocada o, cerca del borde, la letra más probable. */
    @JvmStatic
    fun ajustar(tocada: Key?, x: Int, y: Int, teclado: Keyboard?): Key? {
        if (tocada == null || teclado == null) return tocada
        if (ZonasNeuronales.letra(tocada.code) < 0) return tocada
        val ajustes = Settings.getValues()
        if (!ajustes.mNeuralPrediction || !ajustes.mNeuralKeyTargets) return tocada
        if (teclado.mId.locale.language != "es") return tocada
        val texto = ZonasNeuronales.proveedorTexto?.texto() ?: return tocada
        val logP = ZonasNeuronales.distribucion(texto) ?: return tocada

        val cercanas = teclado.getNearestKeys(x, y)
        val teclas = ArrayList<TeclaZona>(cercanas.size + 1)
        val claves = ArrayList<Key>(cercanas.size + 1)
        for (k in cercanas) {
            teclas.add(TeclaZona(k.code, k.x.toFloat(), k.y.toFloat(), k.width.toFloat(), k.height.toFloat()))
            claves.add(k)
        }
        var i = claves.indexOf(tocada)
        if (i < 0) {
            claves.add(tocada)
            teclas.add(TeclaZona(tocada.code, tocada.x.toFloat(), tocada.y.toFloat(), tocada.width.toFloat(), tocada.height.toFloat()))
            i = claves.size - 1
        }
        return claves[ZonasNeuronales.elegir(teclas, i, x.toFloat(), y.toFloat(), logP)]
    }
}
