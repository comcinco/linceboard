// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import helium314.keyboard.settings.Actualizador
import android.net.Uri
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.collectAsState
import android.content.Context
import android.content.Intent
import android.view.inputmethod.InputMethodManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.DisposableEffect
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.ColoresLince
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils.displayName
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.Theme
import helium314.keyboard.latin.utils.UncachedInputMethodManagerUtils
import helium314.keyboard.latin.utils.previewDark
import helium314.keyboard.settings.SearchSettingsScreen
import helium314.keyboard.settings.initPreview
import helium314.keyboard.settings.screens.gesturedata.END_DATE_EPOCH_MILLIS
import helium314.keyboard.settings.screens.gesturedata.TWO_WEEKS_IN_MILLIS

/** Pantalla principal de la configuración de LinceBoard (propuesta «Lince»): estado del teclado y secciones en tarjetas. */
@Composable
fun MainSettingsScreen(
    onClickAbout: () -> Unit,
    onClickTextCorrection: () -> Unit,
    onClickPreferences: () -> Unit,
    onClickToolbar: () -> Unit,
    onClickGestureTyping: () -> Unit,
    onClickDataGathering: () -> Unit,
    onClickAdvanced: () -> Unit,
    onClickAppearance: () -> Unit,
    onClickLanguage: () -> Unit,
    onClickLayouts: () -> Unit,
    onClickDictionaries: () -> Unit,
    onClickBack: () -> Unit,
) {
    SearchSettingsScreen(
        onClickBack = onClickBack,
        title = stringResource(R.string.ime_settings),
        settings = emptyList(),
        cabecera = { Cabecera() },
    ) {
        val idiomas = SubtypeSettings.getEnabledSubtypes(true).joinToString(", ") { it.displayName() }
        val secciones = listOfNotNull(
            Seccion(R.drawable.ic_settings_appearance, R.string.settings_screen_appearance, stringResource(R.string.resumen_apariencia), onClickAppearance),
            Seccion(R.drawable.ic_settings_correction, R.string.settings_screen_correction, stringResource(R.string.resumen_correccion), onClickTextCorrection),
            Seccion(R.drawable.ic_settings_languages, R.string.language_and_layouts_title, idiomas, onClickLanguage),
            Seccion(R.drawable.ic_settings_preferences, R.string.settings_screen_preferences, stringResource(R.string.resumen_preferencias), onClickPreferences),
            if (JniUtils.sHaveGestureLib) Seccion(R.drawable.ic_settings_gesture, R.string.settings_screen_gesture,
                stringResource(R.string.resumen_gestos), onClickGestureTyping) else null,
            Seccion(R.drawable.ic_settings_toolbar, R.string.settings_screen_toolbar, stringResource(R.string.resumen_barra), onClickToolbar),
            Seccion(R.drawable.ic_settings_layout, R.string.settings_screen_secondary_layouts, stringResource(R.string.resumen_distribuciones), onClickLayouts),
            Seccion(R.drawable.ic_dictionary, R.string.dictionary_settings_category, stringResource(R.string.resumen_diccionarios), onClickDictionaries),
            // el menú de recogida de datos solo aparece mientras dura (y dos semanas más)
            if (JniUtils.sHaveGestureLib && System.currentTimeMillis() < END_DATE_EPOCH_MILLIS + TWO_WEEKS_IN_MILLIS)
                Seccion(R.drawable.ic_settings_gesture, R.string.gesture_data_screen, "", onClickDataGathering) else null,
            Seccion(R.drawable.ic_settings_advanced, R.string.settings_screen_advanced, stringResource(R.string.resumen_avanzado), onClickAdvanced),
            Seccion(R.drawable.ic_settings_about, R.string.settings_screen_about, stringResource(R.string.resumen_acerca), onClickAbout),
        )
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                .padding(horizontal = 16.dp)
        ) {
            TarjetaEstado()
            TarjetaActualizacion()
            Spacer(Modifier.height(14.dp))
            secciones.chunked(2).forEach { fila ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    fila.forEach { TarjetaSeccion(it, Modifier.weight(1f).fillMaxHeight()) }
                    if (fila.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

private class Seccion(@DrawableRes val icono: Int, val titulo: Int, val resumen: String, val alTocar: () -> Unit)

@Composable
private fun Cabecera() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.lince_icono), null, Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)))
        Column(Modifier.padding(start = 12.dp)) {
            Text(stringResource(R.string.english_ime_name), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.version_lince, BuildConfig.VERSION_NAME), fontSize = 12.sp, color = ColoresLince.textoSuave)
        }
    }
}

private enum class Estado { ACTIVO, SIN_ELEGIR, SIN_ACTIVAR }

private fun estado(ctx: Context): Estado {
    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    return when {
        !UncachedInputMethodManagerUtils.isThisImeEnabled(ctx, imm) -> Estado.SIN_ACTIVAR
        !UncachedInputMethodManagerUtils.isThisImeCurrent(ctx, imm) -> Estado.SIN_ELEGIR
        else -> Estado.ACTIVO
    }
}

/** Si el teclado está activo, y un botón para probarlo (o para activarlo o elegirlo, si falta). */
@Composable
private fun TarjetaEstado() {
    val ctx = LocalContext.current
    var est by remember { mutableStateOf(estado(ctx)) }
    var probando by remember { mutableStateOf(false) }
    var texto by remember { mutableStateOf("") }
    // Al volver de los ajustes de Android, o tras elegir el teclado, se mira otra vez.
    val ciclo = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(ciclo) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) est = estado(ctx) }
        ciclo.addObserver(o)
        onDispose { ciclo.removeObserver(o) }
    }
    val forma = RoundedCornerShape(22.dp)
    Column(
        Modifier.fillMaxWidth().padding(top = 4.dp).clip(forma)
            .background(Brush.linearGradient(listOf(Color(0xFF3A2D1C), ColoresLince.tarjeta)))
            .border(BorderStroke(1.dp, ColoresLince.acento.copy(alpha = 0.25f)), forma)
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val color = if (est == Estado.ACTIVO) ColoresLince.activo else ColoresLince.acento
            Box(Modifier.size(9.dp).shadow(6.dp, CircleShape, ambientColor = color, spotColor = color).background(color, CircleShape))
            Text(stringResource(when (est) {
                Estado.ACTIVO -> R.string.estado_activo
                Estado.SIN_ELEGIR -> R.string.estado_sin_elegir
                Estado.SIN_ACTIVAR -> R.string.estado_sin_activar
            }), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(start = 10.dp))
        }
        Text(stringResource(R.string.estado_privacidad), fontSize = 12.5.sp, color = ColoresLince.textoSuave,
            modifier = Modifier.padding(top = 6.dp))
        if (probando && est == Estado.ACTIVO) {
            val foco = remember { FocusRequester() }
            OutlinedTextField(
                value = texto, onValueChange = { texto = it },
                placeholder = { Text(stringResource(R.string.probar_aqui)) },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = ColoresLince.fondo, unfocusedContainerColor = ColoresLince.fondo,
                    focusedBorderColor = ColoresLince.acento, unfocusedBorderColor = ColoresLince.borde),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp).focusRequester(foco)
            )
            LaunchedEffect(Unit) { foco.requestFocus() }
        } else {
            Button(
                onClick = {
                    when (est) {
                        Estado.ACTIVO -> probando = true
                        Estado.SIN_ELEGIR -> (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
                        Estado.SIN_ACTIVAR -> ctx.startActivity(Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = ColoresLince.acento, contentColor = Color(0xFF1A1A1A)),
                modifier = Modifier.padding(top = 12.dp)
            ) {
                Text(stringResource(when (est) {
                    Estado.ACTIVO -> R.string.probar_teclado
                    Estado.SIN_ELEGIR -> R.string.elegir_teclado
                    Estado.SIN_ACTIVAR -> R.string.activar_teclado
                }), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Aviso de versión nueva en GitHub, con el botón para actualizar y el progreso. */
@Composable
private fun TarjetaActualizacion() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Actualizador.buscarSiToca(ctx) }
    val est by Actualizador.estado.collectAsState()
    val version = when (val e = est) {
        is Actualizador.Estado.Disponible -> e.version
        is Actualizador.Estado.Descargando -> e.version
        is Actualizador.Estado.Instalando -> e.version
        is Actualizador.Estado.Permiso -> e.version
        is Actualizador.Estado.Error -> e.version
        else -> null
    } ?: return
    val forma = RoundedCornerShape(22.dp)
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(forma).background(ColoresLince.tarjeta)
            .border(BorderStroke(1.dp, ColoresLince.activo.copy(alpha = 0.35f)), forma)
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(ColoresLince.activo, CircleShape))
            Text(stringResource(R.string.actualizacion_disponible, version.nombre), fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp, modifier = Modifier.padding(start = 10.dp))
        }
        val notas = version.notas.lines().map { it.trim().removePrefix("-").removePrefix("*").trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }.take(3)
            .joinToString("\n") { "• " + it.replace("**", "").replace("`", "") }
        if (notas.isNotEmpty())
            Text(notas, fontSize = 12.5.sp, color = ColoresLince.textoSuave, maxLines = 6, overflow = TextOverflow.Ellipsis,
                lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp))
        when (val e = est) {
            is Actualizador.Estado.Descargando -> {
                LinearProgressIndicator(progress = { e.progreso }, color = ColoresLince.acento, trackColor = ColoresLince.borde,
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp))
                Text(stringResource(R.string.actualizar_descargando, (e.progreso * 100).toInt()), fontSize = 12.sp,
                    color = ColoresLince.textoSuave, modifier = Modifier.padding(top = 6.dp))
            }
            is Actualizador.Estado.Instalando ->
                Text(stringResource(R.string.actualizar_instalando), fontSize = 12.5.sp, modifier = Modifier.padding(top = 12.dp))
            else -> {
                if (e is Actualizador.Estado.Error)
                    Text(e.mensaje, fontSize = 12.5.sp, color = ColoresLince.acento, modifier = Modifier.padding(top = 8.dp))
                if (e is Actualizador.Estado.Permiso)
                    Text(stringResource(R.string.actualizar_permiso), fontSize = 12.5.sp, color = ColoresLince.acento,
                        modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { Actualizador.actualizar(ctx, version) },
                        colors = ButtonDefaults.buttonColors(containerColor = ColoresLince.acento, contentColor = Color(0xFF1A1A1A)),
                    ) {
                        Text(stringResource(if (e is Actualizador.Estado.Error) R.string.actualizar_reintentar else R.string.actualizar),
                            fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Actualizador.URL_VERSIONES))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }, modifier = Modifier.padding(start = 6.dp)) {
                        Text(stringResource(R.string.actualizar_ver_notas), color = ColoresLince.textoSuave)
                    }
                }
            }
        }
    }
}

@Composable
private fun TarjetaSeccion(s: Seccion, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(ColoresLince.tarjeta).clickable(onClick = s.alTocar)
            .heightIn(min = 112.dp).padding(14.dp)
    ) {
        Box(Modifier.size(40.dp).background(ColoresLince.acentoSuave, CircleShape), Alignment.Center) {
            Icon(painterResource(s.icono), null, tint = ColoresLince.acento, modifier = Modifier.size(22.dp))
        }
        Text(stringResource(s.titulo), fontWeight = FontWeight.Medium, fontSize = 14.5.sp, maxLines = 2, lineHeight = 19.sp,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        if (s.resumen.isNotEmpty())
            Text(s.resumen, fontSize = 12.sp, color = ColoresLince.textoSuave, maxLines = 2, overflow = TextOverflow.Ellipsis,
                lineHeight = 16.sp)
    }
}

@Preview
@Composable
private fun PreviewScreen() {
    initPreview(LocalContext.current)
    Theme(previewDark) {
        Surface {
            MainSettingsScreen({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        }
    }
}

