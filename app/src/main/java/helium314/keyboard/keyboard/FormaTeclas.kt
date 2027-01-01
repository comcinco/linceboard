// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import androidx.core.graphics.ColorUtils
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs

/**
 * Formas de tecla de LinceBoard.
 * - estándar: la de HeliBoard según el estilo y los bordes elegidos.
 * - cápsula: teclas de esquinas muy redondeadas, con un degradado suave y una sombra inferior.
 * - cristal: teclas translúcidas con un filo de luz; con el tema Lince, sobre un fondo con brillo ámbar.
 */
object FormaTeclas {
    const val ESTANDAR = "estandar"
    const val CAPSULA = "capsula"
    const val CRISTAL = "cristal"
    val FORMAS = listOf(ESTANDAR, CAPSULA, CRISTAL)

    private const val RADIO_DP = 12f
    private const val RADIO_TECLADO_DP = 20f

    @JvmStatic
    fun forma(context: Context): String =
        context.prefs().getString(Settings.PREF_KEY_SHAPE, Defaults.PREF_KEY_SHAPE)
            ?.takeIf { it in FORMAS } ?: ESTANDAR

    /** Desplazamiento hacia dentro de las pistas de las esquinas: lo que ocupa la curva de la esquina, más un poco. */
    @JvmStatic
    fun margenEsquinaPx(context: Context): Float =
        if (forma(context) == ESTANDAR) 0f else RADIO_DP * 0.38f * context.resources.displayMetrics.density

    /**
     * Fondo del panel de teclas emergentes (al mantener pulsada una tecla), o null para dejar el de HeliBoard.
     * Con [actual] transparente (panel de la tecla intro) también se deja.
     */
    @JvmStatic
    fun panelEmergente(context: Context, colors: Colors, actual: Drawable?): Drawable? {
        val forma = forma(context)
        if (forma == ESTANDAR) return null
        if (actual is android.graphics.drawable.ColorDrawable && actual.alpha == 0) return null
        val d = context.resources.displayMetrics.density
        val base = colors.get(ColorType.POPUP_KEYS_BACKGROUND)
        return GradientDrawable().apply {
            cornerRadius = 16 * d
            if (forma == CAPSULA) {
                setColors(intArrayOf(realce(base, 0.06f), base))
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                setStroke(d.toInt().coerceAtLeast(1), ColorUtils.blendARGB(base, Color.BLACK, 0.3f))
            } else {
                setColor(ColorUtils.setAlphaComponent(realce(base, 0.04f), 0xEE))
                setStroke(d.toInt().coerceAtLeast(1), Color.argb(60, 255, 255, 255))
            }
        }
    }

    /** Tecla dentro del panel emergente: sin fondo, y la elegida resaltada con el color de acento y esquinas redondeadas. */
    @JvmStatic
    fun teclaEmergente(context: Context, colors: Colors, original: Drawable): Drawable {
        val forma = forma(context)
        if (forma == ESTANDAR) return original
        val d = context.resources.displayMetrics.density
        val acento = colors.get(ColorType.ACTION_KEY_BACKGROUND)
        val elegida = rect(if (forma == CAPSULA) acento else ColorUtils.setAlphaComponent(acento, 0xCC), d).apply {
            cornerRadius = 10 * d
            if (forma == CRISTAL) setStroke(d.toInt().coerceAtLeast(1), Color.argb(80, 255, 255, 255))
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), elegida)
            addState(intArrayOf(), GradientDrawable().apply { setColor(Color.TRANSPARENT); setSize((44 * d).toInt(), (44 * d).toInt()) })
        }
    }

    @JvmStatic
    fun radioTecladoPx(context: Context): Float = RADIO_TECLADO_DP * context.resources.displayMetrics.density

    /**
     * Fondo de tecla para [tipo] según la forma elegida, o [original] si la forma es la estándar.
     * Los estados que usa el teclado son «pulsada» y el resto; las demás variantes se dibujan igual.
     */
    @JvmStatic
    fun fondo(context: Context, colors: Colors, tipo: ColorType, original: Drawable): Drawable {
        val forma = forma(context)
        if (forma == ESTANDAR) return original
        val d = context.resources.displayMetrics.density
        val base = colors.get(tipo)
        val (normal, pulsada) = if (forma == CAPSULA) capsula(base, tipo, d) else cristal(base, tipo, d)
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pulsada)
            addState(intArrayOf(android.R.attr.state_empty), GradientDrawable().apply { setColor(Color.TRANSPARENT) })
            addState(intArrayOf(), normal)
        }
    }

    private fun esOscuro(c: Int) = ColorUtils.calculateLuminance(c) < 0.5

    /** Aclara (en colores oscuros) u oscurece (en claros) el color [c] en la proporción [p]. */
    private fun realce(c: Int, p: Float): Int =
        ColorUtils.blendARGB(c, if (esOscuro(c)) Color.WHITE else Color.BLACK, p)

    private fun rect(color: Int, d: Float, tamano: Boolean = true) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = RADIO_DP * d
        setColor(color)
        if (tamano) setSize((44 * d).toInt(), (44 * d).toInt())
    }

    private fun capsula(base: Int, tipo: ColorType, d: Float): Pair<Drawable, Drawable> {
        val sombra = ColorUtils.blendARGB(base, Color.BLACK, 0.35f)
        fun cara(arriba: Int, abajo: Int) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(arriba, abajo))
            .apply { cornerRadius = RADIO_DP * d }
        fun capa(cara: Drawable, elevacion: Float) = LayerDrawable(arrayOf(rect(sombra, d), cara)).apply {
            setLayerInset(1, 0, 0, 0, (elevacion * d).toInt())
        }
        val claro = if (tipo == ColorType.ACTION_KEY_BACKGROUND) realce(base, 0.12f) else realce(base, 0.05f)
        val normal = capa(cara(claro, base), 2f)
        val pulsada = capa(cara(realce(base, 0.16f), realce(base, 0.10f)), 0.5f)
        return normal to pulsada
    }

    private fun cristal(base: Int, tipo: ColorType, d: Float): Pair<Drawable, Drawable> {
        fun vidrio(relleno: Float, filo: Float) = rect(Color.argb((relleno * 255).toInt(), 255, 255, 255), d).apply {
            setStroke(d.toInt().coerceAtLeast(1), Color.argb((filo * 255).toInt(), 255, 255, 255))
        }
        return when (tipo) {
            ColorType.ACTION_KEY_BACKGROUND -> {
                fun acento(p: Float) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(realce(base, 0.18f + p), base)).apply {
                    cornerRadius = RADIO_DP * d
                    setStroke(d.toInt().coerceAtLeast(1), Color.argb(70, 255, 255, 255))
                    setSize((44 * d).toInt(), (44 * d).toInt())
                }
                acento(0f) to acento(0.15f)
            }
            ColorType.FUNCTIONAL_KEY_BACKGROUND -> vidrio(0.05f, 0.12f) to vidrio(0.18f, 0.24f)
            ColorType.SPACE_BAR_BACKGROUND -> vidrio(0.10f, 0.14f) to vidrio(0.20f, 0.26f)
            else -> vidrio(0.09f, 0.14f) to vidrio(0.20f, 0.28f)
        }
    }

    /** Fondo del teclado para la forma cristal con el tema Lince: grafito con un brillo ámbar arriba a la izquierda. */
    @JvmStatic
    fun fondoCristalLince(context: Context): Drawable {
        val d = context.resources.displayMetrics.density
        val base = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(0x1E, 0x20, 0x28), Color.rgb(0x12, 0x14, 0x1A)))
        val brillo = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = 360 * d
            setGradientCenter(0.15f, 0f)
            colors = intArrayOf(Color.argb(0x70, 0x8A, 0x5A, 0x22), Color.TRANSPARENT)
        }
        return LayerDrawable(arrayOf(base, brillo))
    }
}
