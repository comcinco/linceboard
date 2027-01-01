// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import helium314.keyboard.latin.R

/** Colores de la configuración de LinceBoard: los mismos del tema Lince del teclado. */
object ColoresLince {
    val fondo = Color(0xFF1F2227)
    val tarjeta = Color(0xFF2B2F36)
    val tarjetaAlta = Color(0xFF343840)
    val fondoVista = Color(0xFF181A1F)
    val acento = Color(0xFFF0A23B)
    val acentoSuave = Color(0x24F0A23B)
    val texto = Color(0xFFEEF0F3)
    val textoSuave = Color(0xFF9AA0A8)
    val borde = Color(0xFF3E434C)
    val activo = Color(0xFF5BD47A)
}

val Poppins = FontFamily(
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.Medium),
    Font(R.font.poppins_semibold, FontWeight.SemiBold),
    Font(R.font.poppins_semibold, FontWeight.Bold),
)

// Poppins ya es ancha: sin el espaciado extra entre letras de Material.
private fun TextStyle.poppins(peso: FontWeight? = null) = copy(fontFamily = Poppins, fontWeight = peso ?: fontWeight, letterSpacing = 0.sp)

/**
 * Tema de la configuración: oscuro grafito con acento ámbar y tipografía Poppins (propuesta «Lince»).
 * Se usa siempre el mismo, con el sistema en modo claro u oscuro, para que vaya a juego con el teclado.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
fun Theme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val c = ColoresLince
    val esquema = darkColorScheme(
        primary = c.acento,
        onPrimary = Color(0xFF1A1A1A),
        primaryContainer = Color(0xFF3A2D1C),
        onPrimaryContainer = c.acento,
        secondary = c.acento,
        onSecondary = Color(0xFF1A1A1A),
        secondaryContainer = Color(0xFF3A2D1C),
        onSecondaryContainer = c.acento,
        tertiary = c.acento,
        background = c.fondo,
        onBackground = c.texto,
        surface = c.fondo,
        onSurface = c.texto,
        surfaceVariant = c.tarjeta,
        onSurfaceVariant = c.textoSuave,
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = c.fondoVista,
        surfaceContainerLow = Color(0xFF24272D),
        surfaceContainer = c.fondo,
        surfaceContainerHigh = c.tarjeta,
        surfaceContainerHighest = c.tarjetaAlta,
        outline = c.borde,
        outlineVariant = Color(0xFF2F333A),
        inverseSurface = c.texto,
        inverseOnSurface = c.fondo,
    )
    val t = Typography()
    MaterialTheme(
        colorScheme = esquema,
        typography = Typography(
            displayLarge = t.displayLarge.poppins(), displayMedium = t.displayMedium.poppins(),
            displaySmall = t.displaySmall.poppins(),
            headlineLarge = t.headlineLarge.poppins(FontWeight.SemiBold),
            headlineMedium = t.headlineMedium.poppins(FontWeight.SemiBold),
            headlineSmall = t.headlineSmall.poppins(FontWeight.SemiBold),
            titleLarge = t.titleLarge.poppins(FontWeight.SemiBold),
            titleMedium = t.titleMedium.poppins(FontWeight.SemiBold),
            titleSmall = t.titleSmall.poppins(FontWeight.SemiBold),
            bodyLarge = t.bodyLarge.poppins(), bodyMedium = t.bodyMedium.poppins(), bodySmall = t.bodySmall.poppins(),
            labelLarge = t.labelLarge.poppins(FontWeight.Medium), labelMedium = t.labelMedium.poppins(FontWeight.Medium),
            labelSmall = t.labelSmall.poppins(FontWeight.Medium),
        ),
        content = content
    )
}

const val previewDark = true
