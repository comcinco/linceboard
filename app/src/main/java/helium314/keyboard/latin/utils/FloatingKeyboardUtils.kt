package helium314.keyboard.latin.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import android.graphics.Rect
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.KeyboardWrapperView
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.define.DebugFlags
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.setFloatingSize

object FloatingKeyboardUtils {
    private val TAG = this::class.java.simpleName
    private val windowFrame = Rect()
    private var extraHeight = 0f

    @JvmStatic
    fun setFloating(view: View?) {
        val lp = view?.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        view.getWindowVisibleDisplayFrame(windowFrame)
        // On Android 15+ (edge-to-edge) getWindowVisibleDisplayFrame includes the area behind the navbar, so we remove it here
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val navBarBottom = ViewCompat.getRootWindowInsets(view)
                ?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
            windowFrame.bottom -= navBarBottom
        }
        extraHeight = getSuggestionStripHeight(view.resources) + getFloatingHandleHeight(view.resources)
        val (x, y) = readPosition(
            view.context,
            windowFrame.right - windowFrame.left - Settings.getValues().mFloatingWidth,
            windowFrame.bottom - windowFrame.top - extraHeight.toInt() - actualFloatingHeight
        )
        if (DebugFlags.DEBUG_ENABLED)
            Log.d(TAG, "place floating view at $x, $y, width ${Settings.getValues().mFloatingWidth}, height $actualFloatingHeight")
        // LinceBoard: alrededor del teclado queda un margen transparente para las marcas de las esquinas.
        val m = margen(view.resources)
        ViewLayoutUtils.placeViewAt(view, x - m, y - m, Settings.getValues().mFloatingWidth + 2 * m, ViewGroup.LayoutParams.WRAP_CONTENT)
        margenMarco(view, m)
        sinRellenoDelSistema(view.findViewById(R.id.keyboard_view), true)
        view.findViewById<View>(R.id.main_keyboard_frame)?.invalidateOutline()
        if (view.findViewById<View>(R.id.float_handle_container)?.isVisible == true)
            return
        view.findViewById<View>(R.id.float_handle_container)?.isVisible = true
        view.findViewById<ImageView>(R.id.drag_handle)?.apply {
            imageTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(Settings.getValues().mColors.get(ColorType.KEY_TEXT), 0x80))
            setDragListener(view)
        }
    }

    @JvmStatic
    fun disableFloating(view: View?) {
        val lp = view?.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.width == ViewGroup.LayoutParams.MATCH_PARENT) return // not floating
        if (DebugFlags.DEBUG_ENABLED)
            Log.d(TAG, "disable floating view")
        lp.width = ViewGroup.LayoutParams.MATCH_PARENT
        lp.height = ViewGroup.LayoutParams.MATCH_PARENT
        lp.leftMargin = 0
        lp.topMargin = 0
        view.findViewById<View>(R.id.float_handle_container)?.isGone = true
        mostrarEsquinas(view, false)
        margenMarco(view, 0)
        sinRellenoDelSistema(view.findViewById(R.id.keyboard_view), false)
        view.findViewById<View>(R.id.main_keyboard_frame)?.invalidateOutline()
    }

    @JvmStatic
    fun getFloatingHandleHeight(resources: Resources) = resources.getDimension(R.dimen.config_floating_handle_height)

    @JvmStatic
    fun readPosition(context: Context, maxX: Int, maxY: Int): Pair<Int, Int> {
        // got a crash report where max was < 0 -> probably some crap like visibleDisplayFrame size 0
        val maxX = maxX.coerceAtLeast(0)
        val maxY = maxY.coerceAtLeast(0)
        val width = context.resources.displayMetrics.widthPixels
        val x = context.prefs().getInt(Settings.PREF_FLOATING_POS_X_PREFIX + width, width / 2)
        val y = context.prefs().getInt(Settings.PREF_FLOATING_POS_Y_PREFIX + width, context.resources.displayMetrics.heightPixels / 2)
        if (x > maxX || y > maxY)
            savePosition(context, maxX, maxY)
        return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
    }

    private fun savePosition(context: Context, x: Int, y: Int) {
        val width = context.resources.displayMetrics.widthPixels
        context.prefs().edit {
            putInt(Settings.PREF_FLOATING_POS_X_PREFIX + width, x)
            putInt(Settings.PREF_FLOATING_POS_Y_PREFIX + width, y)
        }
    }

    private fun getSuggestionStripHeight(resources: Resources) =
        if (Settings.getValues().mToolbarMode == ToolbarMode.HIDDEN) 0
        else resources.getDimension(R.dimen.config_suggestions_strip_height).toInt()

    /** Distancia al borde de abajo a la que el teclado flotante vuelve a su sitio al soltarlo. */
    private fun distanciaAcople(resources: Resources) = 40 * resources.displayMetrics.density

    /**
     * LinceBoard: flotando, el teclado no deja debajo el hueco de la barra de navegación
     * (el sistema se lo pasa a la vista como relleno).
     */
    private fun sinRellenoDelSistema(teclado: View?, flotante: Boolean) {
        teclado ?: return
        if (flotante) {
            teclado.setOnApplyWindowInsetsListener { v, insets ->
                if (v.paddingTop != 0 || v.paddingBottom != 0) v.setPadding(v.paddingLeft, 0, v.paddingRight, 0)
                insets
            }
            if (teclado.paddingTop != 0 || teclado.paddingBottom != 0)
                teclado.setPadding(teclado.paddingLeft, 0, teclado.paddingRight, 0)
        } else {
            teclado.setOnApplyWindowInsetsListener(null)
            teclado.requestApplyInsets()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ImageView.setDragListener(view: View) {
        var startX = 0f
        var startY = 0f
        var totalX = 0f
        var totalY = 0f
        var inicio = 0L
        val lp = view.layoutParams as ViewGroup.MarginLayoutParams
        var positionX = 0f
        var positionY = 0f
        val umbral = ViewConfiguration.get(context).scaledTouchSlop
        setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    totalX = 0f
                    totalY = 0f
                    inicio = event.eventTime
                    positionX = (lp.leftMargin + margen(resources)).toFloat()
                    positionY = (lp.topMargin + margen(resources)).toFloat()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    startX = event.rawX
                    startY = event.rawY
                    totalX += abs(dx)
                    totalY += abs(dy)
                    if (totalX + totalY < umbral) return@setOnTouchListener true
                    val sv = Settings.getValues()
                    val availableWidth = windowFrame.right - windowFrame.left
                    val availableHeight = windowFrame.bottom - windowFrame.top
                    positionX = (positionX + dx).coerceIn(0f, (availableWidth - sv.mFloatingWidth).toFloat().coerceAtLeast(0f))
                    val maxY = (availableHeight - extraHeight - actualFloatingHeight).coerceAtLeast(0f)
                    positionY = (positionY + dy).coerceIn(0f, maxY)
                    lp.leftMargin = positionX.toInt() - margen(resources)
                    lp.topMargin = positionY.toInt() - margen(resources)
                    savePosition(context, positionX.toInt(), positionY.toInt())
                    view.layoutParams = lp // to update immediately
                    // LinceBoard: junto al borde de abajo, el asa se ilumina: al soltar, el teclado vuelve a su sitio.
                    val acoplar = positionY >= maxY - distanciaAcople(resources)
                    alpha = if (acoplar) 1f else 0.6f
                    if (acoplar) setColorFilter(sv.mColors.get(ColorType.ACTION_KEY_BACKGROUND), PorterDuff.Mode.SRC_IN)
                    else clearColorFilter()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    alpha = 1f
                    clearColorFilter()
                    if (event.action != MotionEvent.ACTION_UP) return@setOnTouchListener true
                    if (totalX + totalY < umbral && event.eventTime - inicio < ViewConfiguration.getLongPressTimeout()) {
                        // Un toque: se muestran (o se ocultan) las esquinas para cambiar el tamaño.
                        mostrarEsquinas(view, !esquinasVisibles(view))
                        return@setOnTouchListener true
                    }
                    val maxY = windowFrame.bottom - windowFrame.top - extraHeight - actualFloatingHeight
                    if (positionY >= maxY - distanciaAcople(resources)) {
                        // Se deja el teclado flotante un poco más arriba, para la próxima vez.
                        savePosition(context, positionX.toInt(), (maxY - 3 * distanciaAcople(resources)).toInt().coerceAtLeast(0))
                        view.findViewById<KeyboardWrapperView>(R.id.keyboard_view_wrapper)?.keyboardActionListener
                            ?.onCodeInput(KeyCode.TOGGLE_FLOATING_WINDOW, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
                    }
                    true
                }
                else -> false
            }
        }
    }

    // ---------- LinceBoard: esquinas para cambiar el tamaño ----------

    private const val ETIQUETA_ESQUINA = "esquina_flotante"

    private fun esquinas(view: View): List<View> =
        (view as? ViewGroup)?.let { g -> (0 until g.childCount).map { g.getChildAt(it) }.filter { it.tag == ETIQUETA_ESQUINA } }
            ?: emptyList()

    private fun esquinasVisibles(view: View) = esquinas(view).any { it.isVisible }

    /** Margen transparente alrededor del teclado flotante, donde van las marcas de las esquinas. */
    @JvmStatic
    fun margen(resources: Resources) = (14 * resources.displayMetrics.density).toInt()

    /** Lo que se amplía la zona táctil por cada lado: el margen, solo si se ven las esquinas. */
    @JvmStatic
    fun margenTactil(view: View) = if (esquinasVisibles(view)) margen(view.resources) else 0

    private fun margenMarco(view: View, m: Int) {
        val marco = view.findViewById<View>(R.id.main_keyboard_frame) ?: return
        val lp = marco.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.leftMargin == m && lp.topMargin == m && lp.rightMargin == m && lp.bottomMargin == m) return
        lp.setMargins(m, m, m, m)
        marco.layoutParams = lp
    }

    private fun mostrarEsquinas(view: View, mostrar: Boolean) {
        val grupo = view as? FrameLayout ?: return
        if (mostrar && esquinas(view).isEmpty()) {
            val lado = (36 * view.resources.displayMetrics.density).toInt()
            for (esquina in 0..3) {
                val izquierda = esquina % 2 == 0
                val arriba = esquina < 2
                grupo.addView(View(view.context).apply {
                    tag = ETIQUETA_ESQUINA
                    background = MarcaEsquina(izquierda, arriba, Settings.getValues().mColors.get(ColorType.ACTION_KEY_BACKGROUND),
                        3.5f * resources.displayMetrics.density)
                    contentDescription = context.getString(R.string.mover_teclado_flotante)
                    setEsquinaListener(view, izquierda, arriba)
                }, FrameLayout.LayoutParams(lado, lado,
                    (if (izquierda) Gravity.LEFT else Gravity.RIGHT) or (if (arriba) Gravity.TOP else Gravity.BOTTOM)))
            }
        }
        if (mostrar) {
            // Si el teclado está pegado a un borde, se aparta lo justo para que se vean las marcas.
            val m = margen(view.resources)
            val ancho = windowFrame.right - windowFrame.left
            val alto = windowFrame.bottom - windowFrame.top
            val maxX = ancho - Settings.getValues().mFloatingWidth - m
            val maxY = (alto - extraHeight - actualFloatingHeight).toInt() - m
            val (x, y) = readPosition(view.context, Int.MAX_VALUE, Int.MAX_VALUE)
            val nx = if (maxX >= m) x.coerceIn(m, maxX) else x
            val ny = if (maxY >= m) y.coerceIn(m, maxY) else y
            if (nx != x || ny != y) {
                savePosition(view.context, nx, ny)
                setFloating(view)
            }
        }
        esquinas(view).forEach { it.isVisible = mostrar; if (mostrar) it.bringToFront() }
        view.requestLayout() // para recalcular la zona táctil
    }

    /** Marca en forma de L, del color de acento, en una esquina del teclado. */
    private class MarcaEsquina(private val izquierda: Boolean, private val arriba: Boolean, color: Int, grosor: Float) : Drawable() {
        private val pincel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = grosor
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }
        private val trazo = Path()
        override fun draw(canvas: Canvas) {
            val b = bounds
            val m = b.width() * 0.17f // la L queda en el margen, separada del teclado
            val largo = b.width() * 0.6f
            val radio = b.width() * 0.3f
            val x = if (izquierda) b.left + m else b.right - m
            val y = if (arriba) b.top + m else b.bottom - m
            val sx = if (izquierda) 1 else -1
            val sy = if (arriba) 1 else -1
            trazo.reset()
            trazo.moveTo(x, y + sy * largo)
            trazo.lineTo(x, y + sy * radio)
            trazo.quadTo(x, y, x + sx * radio, y)
            trazo.lineTo(x + sx * largo, y)
            canvas.drawPath(trazo, pincel)
        }
        override fun setAlpha(alpha: Int) { pincel.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { pincel.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun View.setEsquinaListener(view: View, izquierda: Boolean, arriba: Boolean) {
        var startX = 0f
        var startY = 0f
        var anchoInicial = 0
        var altoInicial = 0
        var xInicial = 0
        var yInicial = 0
        var ultimoAncho = 0
        var ultimoAlto = 0
        setOnTouchListener { _, event ->
            val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    anchoInicial = Settings.getValues().mFloatingWidth
                    altoInicial = actualFloatingHeight
                    xInicial = lp.leftMargin + margen(resources)
                    yInicial = lp.topMargin + margen(resources)
                    ultimoAncho = anchoInicial
                    ultimoAlto = altoInicial
                    alpha = 0.7f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startX).toInt()
                    val dy = (event.rawY - startY).toInt()
                    val disponibleAncho = windowFrame.right - windowFrame.left
                    val disponibleAlto = windowFrame.bottom - windowFrame.top
                    val dm = resources.displayMetrics
                    // tamaño mínimo independiente de la orientación
                    val minAncho = (minOf(dm.widthPixels, dm.heightPixels) * 0.2).toInt().coerceAtLeast(200)
                    val minAlto = (minAncho * 0.75).toInt()
                    // borde fijo: el contrario a la esquina que se arrastra
                    val derecha = xInicial + anchoInicial
                    val abajo = yInicial + altoInicial
                    val maxAncho = ((disponibleAncho * 0.95f).toInt()).coerceAtMost(if (izquierda) derecha else disponibleAncho - xInicial)
                    val maxAlto = ((disponibleAlto * 0.9f).toInt() - extraHeight.toInt())
                        .coerceAtMost(if (arriba) abajo else disponibleAlto - extraHeight.toInt() - yInicial)
                    val ancho = (anchoInicial + if (izquierda) -dx else dx).coerceIn(minAncho, maxAncho.coerceAtLeast(minAncho))
                    val alto = (altoInicial + if (arriba) -dy else dy).coerceIn(minAlto, maxAlto.coerceAtLeast(minAlto))
                    if (abs(ancho - ultimoAncho) < 3 && abs(alto - ultimoAlto) < 3) return@setOnTouchListener true
                    ultimoAncho = ancho
                    ultimoAlto = alto
                    savePosition(context, if (izquierda) derecha - ancho else xInicial, if (arriba) abajo - alto else yInicial)
                    setFloatingSize(context, ancho, alto)
                    KeyboardSwitcher.getInstance().reloadKeyboard()
                    // la ventana se recoloca en setFloating, al que llama reloadKeyboard
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    alpha = 1f
                    true
                }
                else -> false
            }
        }
    }

    // mFloatingHeight does not consider whether everything or only the toolbar is shown
    private val actualFloatingHeight get() = if (Settings.getInstance().readShowToolbarOnly()) 0 else Settings.getValues().mFloatingHeight
}
