package co.saerling.rutas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import java.io.File
import android.graphics.Color as ColorAndroid

/** Geist, la letra de Paradero (Croma): títulos apretados y texto claro. */
val Geist = FontFamily(
    Font(R.font.geist_regular, FontWeight.Normal),
    Font(R.font.geist_medium, FontWeight.Medium),
    Font(R.font.geist_semibold, FontWeight.SemiBold),
    Font(R.font.geist_bold, FontWeight.Bold),
)

/** Geist Mono: códigos de ruta y etiquetas en mayúsculas espaciadas, como en Paradero. */
val GeistMono = FontFamily(Font(R.font.geist_mono_medium, FontWeight.Medium))

/** Instrument Serif: los títulos con cursiva del estilo de Plata (Monarch). */
val InstrumentSerif = FontFamily(
    Font(R.font.instrument_serif_regular, FontWeight.Normal, androidx.compose.ui.text.font.FontStyle.Normal),
    Font(R.font.instrument_serif_italic, FontWeight.Normal, androidx.compose.ui.text.font.FontStyle.Italic),
)

// Una paleta es un color de acento. La primera, «Rutas», es la luz propia de la app (filosofía de diseño): la de por
// defecto. «Mochy» es la monocroma de antes; quien ya había elegido una, la conserva.
data class Paleta(val nombre: String, val color: Color)

object Paletas {
    // Esta paleta toma el color de tu fondo de pantalla (Android 12 o superior).
    const val SISTEMA = "Sistema"

    const val MONO = "Mochy"

    val fijas = listOf(
        Paleta("Rutas", Color(0xFFEE4A1A)),
        Paleta(MONO, Color(0xFFE0E0E0)),
        Paleta("Rojo", Color(0xFFFA233B)),
        Paleta("Naranja", Color(0xFFFF8A3D)),
        Paleta("Dorado", Color(0xFFF2C14E)),
        Paleta("Verde", Color(0xFF3DDC84)),
        Paleta("Turquesa", Color(0xFF2EC4B6)),
        Paleta("Azul", Color(0xFF4C8DFF)),
        Paleta("Violeta", Color(0xFFA37BFF)),
        Paleta("Rosa", Color(0xFFFF5FA2)),
    )

    val porDefecto = fijas.first()
}

// Devuelve el color de acento de una paleta por su nombre.
@Composable
fun colorDePaleta(nombre: String, oscuro: Boolean = true): Color {
    if (nombre == Paletas.SISTEMA && Build.VERSION.SDK_INT >= 31) {
        val ctx = LocalContext.current
        return if (oscuro) dynamicDarkColorScheme(ctx).primary else androidx.compose.material3.dynamicLightColorScheme(ctx).primary
    }
    // El gris claro de «Musicfy» no se vería sobre fondo claro: ahí es casi negro.
    if (nombre == Paletas.MONO && !oscuro) return Color(0xFF1C1C1E)
    return (Paletas.fijas.firstOrNull { it.nombre == nombre } ?: Paletas.porDefecto).color
}

// Negro o blanco, según cuál se lea mejor encima del color dado.
fun textoSobre(color: Color): Color =
    if (color.luminance() > 0.27f) Color.Black else Color.White

// Paleta de Mochy (ui/theme/Theme.kt de Mochy Music): monocroma, sin color dinámico de Material You. Mochy deja
// sin fijar los surfaceContainer*, outline, tertiary… y ahí Material pone sus grises violáceos; aquí van neutros.
private val EsquemaPuro = darkColorScheme(
    primary = Color(0xFFE0E0E0),
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF333333),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFB0B0B0),
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF2C2C2C),
    onSecondaryContainer = Color.White,
    tertiary = Color(0xFFB0B0B0),
    onTertiary = Color.Black,
    tertiaryContainer = Color(0xFF2C2C2C),
    onTertiaryContainer = Color.White,
    background = Color.Black,
    onBackground = Color(0xFFFAFAFA),
    surface = Color.Black,
    onSurface = Color(0xFFFAFAFA),
    surfaceVariant = Color(0xFF18181B),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceTint = Color.Black,
    surfaceBright = Color(0xFF2C2C2E),
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF09090B),
    surfaceContainer = Color(0xFF131316),
    surfaceContainerHigh = Color(0xFF18181B),
    surfaceContainerHighest = Color(0xFF27272A),
    outline = Color(0xFF3F3F46),
    outlineVariant = Color(0xFF27272A),
    inverseSurface = Color(0xFFE0E0E0),
    inverseOnSurface = Color.Black,
    inversePrimary = Color(0xFF333333),
    error = Color(0xFFE57373),
    onError = Color.Black,
    scrim = Color.Black,
)

// Oscuro "normal": casi negro con texto cálido.
private val EsquemaOscuro = EsquemaPuro.copy(
    background = Color(0xFF0C0C0E),
    onBackground = Color(0xFFF3F2EE),
    surface = Color(0xFF0C0C0E),
    onSurface = Color(0xFFF3F2EE),
    surfaceDim = Color(0xFF0C0C0E),
    surfaceContainerLowest = Color(0xFF0C0C0E),
    surfaceContainerLow = Color(0xFF121214),
    surfaceContainer = Color(0xFF171719),
    surfaceContainerHigh = Color(0xFF1D1D20),
    surfaceContainerHighest = Color(0xFF242326),
    surfaceVariant = Color(0xFF171719),
    onSurfaceVariant = Color(0xFFA5A39D),
    outlineVariant = Color(0xFF29292D),
)

// Nord (nordtheme.com): el tema opcional, azul pizarra con texto de nieve.
private val EsquemaNord = EsquemaPuro.copy(
    background = Color(0xFF2E3440),
    onBackground = Color(0xFFECEFF4),
    surface = Color(0xFF2E3440),
    onSurface = Color(0xFFECEFF4),
    surfaceTint = Color(0xFF2E3440),
    surfaceBright = Color(0xFF4C566A),
    surfaceDim = Color(0xFF2E3440),
    surfaceContainerLowest = Color(0xFF2E3440),
    surfaceContainerLow = Color(0xFF343B49),
    surfaceContainer = Color(0xFF3B4252),
    surfaceContainerHigh = Color(0xFF434C5E),
    surfaceContainerHighest = Color(0xFF4C566A),
    surfaceVariant = Color(0xFF3B4252),
    onSurfaceVariant = Color(0xFFC2CAD8),
    outline = Color(0xFF616E88),
    outlineVariant = Color(0xFF434C5E),
)

// Claro: crema con tinta casi negra.
private val EsquemaClaro = lightColorScheme(
    primary = Color.Black,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEAE7DC),
    onPrimaryContainer = Color(0xFF171611),
    secondary = Color(0xFF625F55),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAE7DC),
    onSecondaryContainer = Color(0xFF171611),
    tertiary = Color(0xFF625F55),
    onTertiary = Color.White,
    background = Color(0xFFF4F2EA),
    onBackground = Color(0xFF171611),
    surface = Color(0xFFF4F2EA),
    onSurface = Color(0xFF171611),
    surfaceVariant = Color(0xFFEAE7DC),
    onSurfaceVariant = Color(0xFF625F55),
    surfaceTint = Color(0xFFFFFEFA),
    surfaceBright = Color(0xFFFFFEFA),
    surfaceDim = Color(0xFFE3DFD2),
    surfaceContainerLowest = Color(0xFFFFFEFA),
    surfaceContainerLow = Color(0xFFFFFEFA),
    surfaceContainer = Color(0xFFFFFEFA),
    surfaceContainerHigh = Color(0xFFF0EDE3),
    surfaceContainerHighest = Color(0xFFEAE7DC),
    outline = Color(0xFFB5B1A5),
    outlineVariant = Color(0xFFDFDBCF),
    error = Color(0xFFA8392B),
)

// Geist en todo, con peso medio y el interletrado apenas cerrado (igual que LectorType).
private fun TextStyle.mf(f: FontFamily) = copy(fontFamily = f, fontWeight = FontWeight.Medium, letterSpacing = (-0.012).em)

private fun Typography.conFuente(f: FontFamily) = copy(
    displayLarge = displayLarge.mf(f),
    displayMedium = displayMedium.mf(f),
    displaySmall = displaySmall.mf(f),
    headlineLarge = headlineLarge.mf(f),
    headlineMedium = headlineMedium.mf(f),
    headlineSmall = headlineSmall.mf(f),
    titleLarge = titleLarge.mf(f),
    titleMedium = titleMedium.mf(f),
    titleSmall = titleSmall.mf(f),
    bodyLarge = bodyLarge.mf(f),
    bodyMedium = bodyMedium.mf(f),
    bodySmall = bodySmall.mf(f),
    labelLarge = labelLarge.mf(f),
    labelMedium = labelMedium.mf(f),
    labelSmall = labelSmall.mf(f),
)

private val Tipografia = Typography().conFuente(Geist)

@Composable
fun LectorTheme(
    acento: Color = Paletas.porDefecto.color,
    oscuro: Boolean = true,
    puro: Boolean = true,
    nord: Boolean = false,
    content: @Composable () -> Unit,
) {
    val base = if (nord) EsquemaNord else if (!oscuro) EsquemaClaro else if (puro) EsquemaPuro else EsquemaOscuro
    // El acento elegido sustituye al primario, ajustado para que letra e íconos de ese color se lean sobre las tarjetas.
    val esquema = remember(base, acento, oscuro, nord) { val a = if (oscuro) aclarar(acento, if (nord) .4f else .3f) else oscurecer(acento, .15f); base.copy(primary = a, onPrimary = textoSobre(a)) }
    androidx.compose.runtime.CompositionLocalProvider(LocalAcento provides acento) {
        MaterialTheme(
            colorScheme = esquema,
            typography = Tipografia,
            content = content,
        )
    }
}

private fun oscurecer(c: Color, maximo: Float): Color {
    var f = 0f; var r = c
    while (r.luminance() > maximo && f < 1f) { f += .04f; r = androidx.compose.ui.graphics.lerp(c, Color.Black, f) }
    return r
}

/** El acento tal como lo elegiste, sin ajustar: para rellenos grandes, como la tarjeta de TuLlave. */
val LocalAcento = androidx.compose.runtime.staticCompositionLocalOf { Paletas.porDefecto.color }

private fun aclarar(c: Color, minimo: Float): Color {
    var f = 0f; var r = c
    while (r.luminance() < minimo && f < 1f) { f += .05f; r = androidx.compose.ui.graphics.lerp(c, Color.White, f) }
    return r
}
