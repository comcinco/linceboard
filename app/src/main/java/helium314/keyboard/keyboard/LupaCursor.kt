// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.CursorAnchorInfo
import android.widget.FrameLayout
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings

/**
 * Lupa que aparece al mover el cursor deslizando el dedo por la barra espaciadora: muestra en
 * grande las letras que hay a cada lado del cursor, encima del punto del texto por donde va.
 *
 * Un teclado no puede ver los píxeles de la app, así que la lupa dibuja el texto que la app le da
 * ([android.view.inputmethod.InputConnection.getTextBeforeCursor]) y se coloca con la posición del
 * cursor que la app comunica ([CursorAnchorInfo]). Si la app no la comunica, va sobre el teclado.
 */
object LupaCursor {
    private const val ANCHO_DP = 188f
    private const val ALTO_DP = 60f
    private const val SEPARACION_DP = 10f

    private var vista: VistaLupa? = null
    private var ancla: CursorAnchorInfo? = null
    private var visible = false

    /** La app ha comunicado dónde está el cursor (se llama desde LatinIME). */
    @JvmStatic
    fun alCambiarAncla(info: CursorAnchorInfo?) {
        ancla = info
        if (visible) vista?.let { colocar(it) }
    }

    /** El cursor se ha movido con la barra espaciadora: muestra o actualiza la lupa. */
    @JvmStatic
    fun mostrar(teclado: View, antes: CharSequence?, despues: CharSequence?) {
        val contenido = teclado.rootView?.findViewById<ViewGroup>(android.R.id.content) ?: return
        val v = vista?.takeIf { it.parent === contenido && it.colores === Settings.getValues().mColors }
            ?: crear(teclado.context, contenido)
        v.antes = antes?.toString()?.substringAfterLast('\n').orEmpty()
        v.despues = despues?.toString()?.substringBefore('\n').orEmpty()
        v.invalidate()
        colocar(v)
        if (!visible) {
            visible = true
            v.animate().cancel()
            v.visibility = View.VISIBLE
            v.alpha = 0f; v.scaleX = 0.85f; v.scaleY = 0.85f
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(110).start()
        }
    }

    /** Se ha levantado el dedo, o el teclado se cierra. */
    @JvmStatic
    fun ocultar() {
        if (!visible) return
        visible = false
        val v = vista ?: return
        v.animate().cancel()
        v.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(90)
            .withEndAction { if (!visible) v.visibility = View.GONE }.start()
    }

    private fun crear(context: Context, contenido: ViewGroup): VistaLupa {
        (vista?.parent as? ViewGroup)?.removeView(vista)
        val d = context.resources.displayMetrics.density
        val v = VistaLupa(context)
        v.visibility = View.GONE
        contenido.addView(v, FrameLayout.LayoutParams((ANCHO_DP * d).toInt(), (ALTO_DP * d).toInt()))
        vista = v
        return v
    }

    /** Encima del cursor del texto; si no se sabe dónde está, o quedaría sobre el teclado, justo encima del teclado. */
    private fun colocar(v: VistaLupa) {
        val contenido = v.parent as? View ?: return
        val d = v.resources.displayMetrics.density
        val ancho = ANCHO_DP * d
        val alto = ALTO_DP * d
        val separacion = SEPARACION_DP * d
        val origen = IntArray(2).also { contenido.getLocationOnScreen(it) }
        // Parte de arriba del teclado, barra de sugerencias incluida.
        val marco = contenido.findViewById<View>(R.id.main_keyboard_frame)
        val tecladoArriba = marco?.takeIf { it.isShown }?.let { m ->
            (IntArray(2).also { m.getLocationOnScreen(it) }[1] - origen[1]).toFloat()
        } ?: contenido.height.toFloat()

        var x = contenido.width / 2f
        var y = tecladoArriba - alto - separacion
        val info = ancla
        if (info != null && !info.insertionMarkerHorizontal.isNaN()) {
            val p = floatArrayOf(info.insertionMarkerHorizontal, info.insertionMarkerTop)
            info.matrix.mapPoints(p)
            x = p[0] - origen[0]
            y = minOf(p[1] - origen[1] - alto - separacion, y)
        }
        v.x = (x - ancho / 2).coerceIn(separacion, maxOf(separacion, contenido.width - ancho - separacion))
        v.y = maxOf(0f, y)
    }

    @SuppressLint("ViewConstructor")
    private class VistaLupa(context: Context) : View(context) {
        var antes = ""
        var despues = ""
        private val d = resources.displayMetrics.density
        val colores = Settings.getValues().mColors
        private val fondo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = opaco(colores.get(ColorType.KEY_BACKGROUND)) }
        private val borde = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1f * d; color = Color.argb(40, 255, 255, 255)
        }
        private val texto = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colores.get(ColorType.KEY_TEXT)
            textSize = 30f * resources.displayMetrics.scaledDensity
            typeface = KeyboardTypeface.customTypeface() ?: Typeface.DEFAULT
        }
        private val cursor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colores.get(ColorType.ACTION_KEY_BACKGROUND); strokeWidth = 3f * d; strokeCap = Paint.Cap.ROUND
        }
        private val rect = RectF()

        init {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
            }
            clipToOutline = true
            elevation = 8f * d
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, h / 2, h / 2, fondo)
            rect.inset(borde.strokeWidth / 2, borde.strokeWidth / 2)
            canvas.drawRoundRect(rect, h / 2, h / 2, borde)

            val cx = w / 2
            val hueco = 4f * d
            val base = h / 2 - (texto.descent() + texto.ascent()) / 2
            texto.textAlign = Paint.Align.RIGHT
            canvas.drawText(antes, cx - hueco, base, texto)
            texto.textAlign = Paint.Align.LEFT
            canvas.drawText(despues, cx + hueco, base, texto)
            canvas.drawLine(cx, h * 0.2f, cx, h * 0.8f, cursor)
        }

        private fun opaco(c: Int) = if (Color.alpha(c) < 230) Color.rgb(Color.red(c), Color.green(c), Color.blue(c)) else c
    }

    /** Letras a cada lado del cursor que se piden a la app. */
    const val LETRAS_LADO = 12
}
