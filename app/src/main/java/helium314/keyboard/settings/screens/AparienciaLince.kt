// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.graphics.Typeface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import helium314.keyboard.keyboard.FormaTeclas
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ColoresLince
import helium314.keyboard.latin.utils.getActivity
import helium314.keyboard.latin.utils.getStringResourceOrName
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity
import helium314.keyboard.settings.dialogs.ColorThemePickerDialog
import helium314.keyboard.settings.preferences.PreferenceCategory

/**
 * Apariencia de LinceBoard: el teclado de muestra queda fijo arriba y cambia al momento al tocar un
 * tema, una forma de tecla o una tipografía; debajo, el resto de ajustes de apariencia.
 */
@Composable
fun AparienciaLince(ajustes: List<Any?>) {
    val ctx = LocalContext.current
    val prefs = ctx.prefs()
    var tema by remember { mutableStateOf(prefs.getString(Settings.PREF_THEME_COLORS, Defaults.PREF_THEME_COLORS)!!) }
    var forma by remember { mutableStateOf(FormaTeclas.forma(ctx)) }
    var fuente by remember { mutableStateOf(prefs.getString(Settings.PREF_KEY_FONT, Defaults.PREF_KEY_FONT)!!) }
    var dialogoTemas by remember { mutableStateOf(false) }

    fun recargar() = KeyboardSwitcher.getInstance().setThemeNeedsReload()
    val temas = remember { KeyboardTheme.getAvailableDefaultColors(prefs, false) }
    val colores = remember(tema, forma) { KeyboardTheme.coloresDeTema(ctx, tema) }

    Column(Modifier.fillMaxSize()) {
        // El teclado de verdad, fijo arriba: refleja todos los ajustes de apariencia.
        val cambios = (ctx.getActivity() as? SettingsActivity)?.prefChanged?.collectAsState()?.value ?: 0
        Box(Modifier.fillMaxWidth().background(ColoresLince.fondoVista).padding(top = 10.dp)) {
            TecladoReal(cambios, Modifier.fillMaxWidth())
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
        ) {
            Titulo(stringResource(R.string.theme_colors))
            Carrusel {
                temas.forEach { nombre ->
                    val c = remember(nombre, forma) { KeyboardTheme.coloresDeTema(ctx, nombre) }
                    Opcion(nombre.getStringResourceOrName("theme_name_", ctx), nombre == tema, Modifier.width(132.dp), {
                        tema = nombre
                        prefs.edit { putString(Settings.PREF_THEME_COLORS, nombre) }
                        recargar()
                    }) { TecladoMuestra(c, FormaTeclas.ESTANDAR, familia(fuente), Modifier.fillMaxWidth(), 15.dp, 6.sp, redondo = 10.dp) }
                }
                // Temas propios y más opciones: el selector de siempre.
                Opcion(stringResource(R.string.tema_mas), false, Modifier.width(96.dp), { dialogoTemas = true }) {
                    Box(Modifier.fillMaxWidth().height(80.dp).background(ColoresLince.tarjeta), Alignment.Center) {
                        Text("+", fontSize = 30.sp, color = ColoresLince.acento)
                    }
                }
            }

            Titulo(stringResource(R.string.key_shape))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(FormaTeclas.ESTANDAR to R.string.key_shape_standard, FormaTeclas.CAPSULA to R.string.key_shape_capsule,
                    FormaTeclas.CRISTAL to R.string.key_shape_glass).forEach { (f, nombre) ->
                    Opcion(stringResource(nombre), f == forma, Modifier.weight(1f), {
                        forma = f
                        prefs.edit {
                            putString(Settings.PREF_KEY_SHAPE, f)
                            // Cápsula y cristal necesitan la separación entre teclas del modo con bordes.
                            if (f != FormaTeclas.ESTANDAR) putBoolean(Settings.PREF_THEME_KEY_BORDERS, true)
                        }
                        recargar()
                    }) { TecladoMuestra(colores, f, familia(fuente), Modifier.fillMaxWidth(), 11.dp, 0.sp, redondo = 10.dp) }
                }
            }

            Titulo(stringResource(R.string.key_font))
            Carrusel {
                (listOf(Defaults.PREF_KEY_FONT to stringResource(R.string.key_font_system)) + KeyboardTypeface.FUENTES_INCLUIDAS.toList())
                    .forEach { (clave, nombre) ->
                        val elegida = clave == fuente
                        val borde by animateColorAsState(if (elegida) ColoresLince.acento else Color.Transparent, label = "borde")
                        Column(
                            Modifier.size(76.dp).clip(RoundedCornerShape(18.dp)).background(ColoresLince.tarjeta)
                                .border(2.dp, borde, RoundedCornerShape(18.dp))
                                .clickable {
                                    fuente = clave
                                    prefs.edit { putString(Settings.PREF_KEY_FONT, clave) }
                                    KeyboardTypeface.clearCache()
                                    recargar()
                                },
                            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("Aa", fontFamily = familia(clave), fontSize = 24.sp, color = ColoresLince.texto)
                            Text(nombre, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (elegida) ColoresLince.acento else ColoresLince.textoSuave)
                        }
                    }
            }
            Spacer(Modifier.height(8.dp))

            // El resto de ajustes de apariencia, como siempre.
            ajustes.forEach {
                if (it is Int) PreferenceCategory(stringResource(it))
                else AnimatedVisibility(visible = it != null) {
                    if (it != null) SettingsActivity.settingsContainer[it]?.Preference()
                }
            }
        }
    }
    if (dialogoTemas) {
        val ajuste = SettingsActivity.settingsContainer[Settings.PREF_THEME_COLORS]
        if (ajuste == null) dialogoTemas = false
        else ColorThemePickerDialog(
            onDismissRequest = {
                dialogoTemas = false
                tema = prefs.getString(Settings.PREF_THEME_COLORS, Defaults.PREF_THEME_COLORS)!!
            },
            setting = ajuste, isNight = false, default = Defaults.PREF_THEME_COLORS
        )
    }
}

@Composable
private fun Titulo(texto: String) = Text(
    texto, color = ColoresLince.acento, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 10.dp)
)

@Composable
private fun Carrusel(contenido: @Composable RowScope.() -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp), content = contenido
)

/** Opción con una miniatura y su nombre debajo; la elegida, con el borde ámbar. */
@Composable
private fun Opcion(nombre: String, elegida: Boolean, modifier: Modifier, alElegir: () -> Unit, miniatura: @Composable () -> Unit) {
    val borde by animateColorAsState(if (elegida) ColoresLince.acento else Color.Transparent, label = "borde")
    Column(modifier.clickable(onClick = alElegir), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(2.dp, borde, RoundedCornerShape(14.dp)).padding(2.dp)) {
            Box(Modifier.clip(RoundedCornerShape(12.dp))) { miniatura() }
        }
        Text(nombre, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (elegida) ColoresLince.acento else ColoresLince.texto, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Tipografía de las teclas por su clave (la del sistema, o una de las incluidas en assets/fonts). */
@Composable
fun familia(clave: String): FontFamily {
    val ctx = LocalContext.current
    return remember(clave) {
        if (clave == Defaults.PREF_KEY_FONT) FontFamily.Default
        else runCatching { FontFamily(Typeface.createFromAsset(ctx.assets, "fonts/$clave.ttf")) }.getOrDefault(FontFamily.Default)
    }
}

private fun Colors.colorDe(tipo: ColorType) = runCatching { Color(get(tipo)) }.getOrDefault(Color.Gray)

/**
 * Teclado de muestra dibujado con Compose, con los colores de un tema, una forma de tecla y una
 * tipografía. Con [letra] a 0 no se escriben las letras.
 */
@Composable
fun TecladoMuestra(colores: Colors, forma: String, fuente: FontFamily, modifier: Modifier, alto: Dp, letra: TextUnit,
                   redondo: Dp = 14.dp) {
    val fondoTeclado = colores.colorDe(ColorType.MAIN_BACKGROUND)
    val tecla = colores.colorDe(ColorType.KEY_BACKGROUND)
    val funcional = colores.colorDe(ColorType.FUNCTIONAL_KEY_BACKGROUND)
    val espacio = colores.colorDe(ColorType.SPACE_BAR_BACKGROUND)
    val accion = colores.colorDe(ColorType.ACTION_KEY_BACKGROUND)
    val texto = colores.colorDe(ColorType.KEY_TEXT)
    val textoAccion = colores.colorDe(ColorType.ACTION_KEY_ICON)
    val hueco = alto * 0.12f
    val radio = when (forma) { FormaTeclas.CAPSULA -> alto * 0.34f; FormaTeclas.CRISTAL -> alto * 0.3f; else -> alto * 0.16f }
    val sinBordes = forma == FormaTeclas.ESTANDAR && tecla.alpha < 0.1f

    val fondo: Modifier = if (forma == FormaTeclas.CRISTAL)
        Modifier.background(Brush.verticalGradient(listOf(Color(0xFF1E2028), Color(0xFF12141A))))
            .background(Brush.radialGradient(listOf(Color(0x708A5A22), Color.Transparent), radius = 900f, center = androidx.compose.ui.geometry.Offset(80f, 0f)))
    else Modifier.background(fondoTeclado)

    @Composable
    fun RowScope.Tecla(etiqueta: String, peso: Float, tipo: Int) { // 0 letra, 1 funcional, 2 espacio, 3 acción
        val forma2: Shape = RoundedCornerShape(if (tipo == 2 && forma == FormaTeclas.ESTANDAR) alto / 2 else radio)
        val base = when (tipo) { 1 -> funcional; 2 -> espacio; 3 -> accion; else -> tecla }
        val mod = Modifier.weight(peso).height(alto)
        val caja = when {
            forma == FormaTeclas.CRISTAL && tipo == 3 ->
                mod.clip(forma2).background(Brush.verticalGradient(listOf(accion, accion.copy(alpha = 0.8f))))
            forma == FormaTeclas.CRISTAL -> {
                val relleno = when (tipo) { 1 -> 0.05f; 2 -> 0.10f; else -> 0.09f }
                mod.clip(forma2).background(Color.White.copy(alpha = relleno))
                    .border(1.dp, Color.White.copy(alpha = if (tipo == 1) 0.12f else 0.14f), forma2)
            }
            forma == FormaTeclas.CAPSULA ->
                mod.clip(forma2).background(Color.Black.copy(alpha = 0.35f)).padding(bottom = alto * 0.06f)
                    .clip(forma2).background(Brush.verticalGradient(listOf(base.copy(alpha = 1f), base.copy(alpha = 0.92f))))
            sinBordes && tipo == 0 -> mod
            else -> mod.clip(forma2).background(base)
        }
        Box(caja, contentAlignment = Alignment.Center) {
            if (letra.value > 0f) Text(etiqueta, fontFamily = fuente, fontSize = if (etiqueta.length > 2) letra * 0.7f else letra,
                color = if (tipo == 3) textoAccion else texto, maxLines = 1, textAlign = TextAlign.Center)
        }
    }

    Column(modifier.clip(RoundedCornerShape(redondo)).then(fondo).padding(hueco * 1.5f),
        verticalArrangement = Arrangement.spacedBy(hueco * 1.6f)) {
        listOf("qwertyuiop", "asdfghjklñ", "⇧zxcvbnm⌫").forEachIndexed { i, fila ->
            Row(Modifier.fillMaxWidth().padding(horizontal = if (i == 1) alto * 0.4f else 0.dp), horizontalArrangement = Arrangement.spacedBy(hueco)) {
                fila.forEach { c -> if (c in "⇧⌫") Tecla(c.toString(), 1.45f, 1) else Tecla(c.toString(), 1f, 0) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(hueco)) {
            Tecla("?123", 1.6f, 1); Tecla(",", 1f, 1); Tecla("Español", 5f, 2); Tecla(".", 1f, 1); Tecla("↵", 1.6f, 3)
        }
    }
}
