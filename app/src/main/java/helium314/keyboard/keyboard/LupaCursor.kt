// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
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
    private const val DURACION_MS = 140L

    private var vista: VistaLupa? = null
    private var ancla: CursorAnchorInfo? = null
    private var visible = false

    /** La app ha comunicado dónde está el cursor (se llama desde LatinIME). */
    @JvmStatic
    fun alCambiarAncla(info: CursorAnchorInfo?) {
        ancla = info
        if (visible) vista?.let { colocar(it, animar = true) }
    }

    /** El cursor se ha movido con la barra espaciadora: muestra o actualiza la lupa. */
    @JvmStatic
    fun mostrar(teclado: View, antes: CharSequence?, despues: CharSequence?) {
        val contenido = teclado.rootView?.findViewById<ViewGroup>(android.R.id.content) ?: return
        val v = vista?.takeIf { it.parent === contenido && it.colores === Settings.getValues().mColors }
            ?: crear(teclado.context, contenido)
        v.actualizar(antes?.toString()?.substringAfterLast('\n').orEmpty(),
            despues?.toString()?.substringBefore('\n').orEmpty(), animar = visible)
        colocar(v, animar = visible)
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
    private fun colocar(v: VistaLupa, animar: Boolean) {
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
        val nx = (x - ancho / 2).coerceIn(separacion, maxOf(separacion, contenido.width - ancho - separacion))
        val ny = maxOf(0f, y)
        v.moverA(nx, ny, animar)
    }

    @SuppressLint("ViewConstructor")
    private class VistaLupa(context: Context) : View(context) {
        private var antes = ""
        private var despues = ""
        /** Desplazamiento del texto, que se anima hasta 0: el texto se desliza bajo el cursor en vez de saltar. */
        private var desplazamiento = 0f
        private var animTexto: ValueAnimator? = null
        private var animPosicion: ValueAnimator? = null

        /**
         * Nuevo texto a cada lado del cursor. Si el cursor ha avanzado o retrocedido unas letras, el texto
         * empieza donde estaba y se desliza hasta su sitio.
         */
        fun actualizar(nuevoAntes: String, nuevoDespues: String, animar: Boolean) {
            var salto = 0f
            if (animar) {
                val k = letrasMovidas(antes, despues, nuevoAntes, nuevoDespues)
                salto = when {
                    k > 0 -> texto.measureText(despues, 0, minOf(k, despues.length))
                    k < 0 -> -texto.measureText(antes, maxOf(0, antes.length + k), antes.length)
                    else -> 0f
                }
            }
            antes = nuevoAntes
            despues = nuevoDespues
            val desde = desplazamiento + salto
            animTexto?.cancel()
            if (desde == 0f) { desplazamiento = 0f; invalidate(); return }
            animTexto = ValueAnimator.ofFloat(desde, 0f).apply {
                duration = DURACION_MS
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener { desplazamiento = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        /** Letras que ha avanzado (positivo) o retrocedido (negativo) el cursor; 0 si no se sabe. */
        private fun letrasMovidas(a: String, d: String, na: String, nd: String): Int {
            if (a == na && d == nd) return 0
            for (k in 1..d.length) if ((a + d.substring(0, k)).endsWith(na) && d.substring(k).let { nd.startsWith(it) || it.startsWith(nd) }) return k
            for (k in 1..a.length) if ((a.substring(a.length - k) + d).startsWith(nd) && a.substring(0, a.length - k).let { na.endsWith(it) || it.endsWith(na) }) return -k
            return 0
        }

        /** Mueve la lupa; si ya está a la vista, con una animación corta en vez de un salto. */
        fun moverA(nx: Float, ny: Float, animar: Boolean) {
            animPosicion?.cancel()
            if (!animar || (x == nx && y == ny)) { x = nx; y = ny; return }
            val x0 = x; val y0 = y
            animPosicion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = DURACION_MS
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener {
                    val f = it.animatedValue as Float
                    x = x0 + (nx - x0) * f; y = y0 + (ny - y0) * f
                }
                start()
            }
        }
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

        /** El texto se desvanece hacia los bordes de la lupa, así no se corta de golpe. */
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val c = texto.color
            val nada = Color.argb(0, Color.red(c), Color.green(c), Color.blue(c))
            texto.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(nada, c, c, nada),
                floatArrayOf(0.04f, 0.2f, 0.8f, 0.96f), Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, h / 2, h / 2, fondo)
            rect.inset(borde.strokeWidth / 2, borde.strokeWidth / 2)
            canvas.drawRoundRect(rect, h / 2, h / 2, borde)

            val cx = w / 2
            val base = h / 2 - (texto.descent() + texto.ascent()) / 2
            // Todo el texto seguido, con el punto del cursor en el centro (más el desplazamiento animado).
            texto.textAlign = Paint.Align.LEFT
            canvas.drawText(antes + despues, cx - texto.measureText(antes) + desplazamiento, base, texto)
            canvas.drawLine(cx, h * 0.2f, cx, h * 0.8f, cursor)
        }

        private fun opaco(c: Int) = if (Color.alpha(c) < 230) Color.rgb(Color.red(c), Color.green(c), Color.blue(c)) else c
    }

    /** Letras a cada lado del cursor que se piden a la app. */
    const val LETRAS_LADO = 12
}
