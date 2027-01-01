// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Outline
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.keyboard.FormaTeclas
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.ResourceUtils

/**
 * Vista previa con el teclado de verdad: el mismo que dibuja el teclado, con todos los ajustes de
 * apariencia (tema, estilo, bordes, forma, tipografía y tamaños, altura, separación, fondo…).
 * Se vuelve a construir cada vez que cambia [version], es decir, cada vez que cambia un ajuste.
 */
@Composable
fun TecladoReal(version: Int, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { MarcoVistaPrevia(it) },
        update = { it.construir(version) },
        modifier = modifier,
    )
}

/** Marco que no deja pasar los toques al teclado: solo se mira. */
@SuppressLint("ViewConstructor")
private class MarcoVistaPrevia(context: Context) : FrameLayout(context) {
    private var construida = -1

    override fun onInterceptTouchEvent(ev: MotionEvent?) = true
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent?) = true

    fun construir(version: Int) {
        if (version == construida) return
        construida = version
        // Después de que los ajustes se hayan vuelto a cargar con el cambio.
        post { hacer() }
    }

    private fun hacer() {
        try {
            val sv = Settings.getValues() ?: return
            val tema = KeyboardTheme.getKeyboardTheme(context)
            val ctx = ContextThemeWrapper(context, tema.mStyleId)
            KeyboardLayoutSet.onKeyboardThemeChanged() // los teclados guardados tienen los tamaños de antes
            KeyboardTypeface.clearCache()
            if (!RichInputMethodManager.isInitialized()) RichInputMethodManager.init(context)
            AccessibilityUtils.init(context.applicationContext) // MainKeyboardView lo necesita
            val editor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT }
            val ancho = ResourceUtils.getKeyboardWidth(ctx, sv)
            val alto = ResourceUtils.getKeyboardHeight(ctx.resources, sv)
            val teclado = KeyboardLayoutSet.Builder(ctx, editor, sv)
                .setKeyboardGeometry(ancho, alto)
                .setSubtype(RichInputMethodManager.getInstance().currentSubtype)
                .build()
                .getKeyboard(KeyboardElement.ALPHABET)
            val vista = MainKeyboardView(ctx, null)
            vista.setKeyboard(teclado)
            removeAllViews()
            addView(vista, LayoutParams(ancho, teclado.mOccupiedHeight))
            sv.mColors.setBackground(this, ColorType.MAIN_BACKGROUND)
            // Las esquinas de arriba redondeadas, como en el teclado.
            val radio = FormaTeclas.radioTecladoPx(context)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height + radio.toInt(), radio)
            }
            clipToOutline = true
        } catch (e: Exception) {
            Log.w("TecladoReal", "no se puede mostrar la vista previa", e)
        }
    }
}
