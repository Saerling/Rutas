package co.saerling.rutas.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em

// Geist en todos los textos de la app, como Paradero.
val LectorFont: FontFamily = co.saerling.rutas.Geist

/**
 * Tema actual (claro / oscuro / negro puro). Es estado de Compose: al cambiarlo, todo lo que lee [LectorColors]
 * se vuelve a pintar. Lo fija la actividad al arrancar y cada vez que cambia el ajuste o el modo del sistema.
 */
@Stable
object TemaActual {
    var oscuro by mutableStateOf(true)
    var puro by mutableStateOf(true)
}

/**
 * Colores de la app. Son propiedades calculadas: siguen al tema sin tener que pasar nada por parámetros.
 * En oscuro son los grises de musicfy: negro de fondo, campos #141416, hojas #0B0B0C, botones #2C2C2E.
 */
object LectorColors {
    private val o get() = TemaActual.oscuro
    private val p get() = TemaActual.puro

    val Bg: Color get() = if (!o) Color(0xFFFDFCFC) else if (p) Color.Black else Color(0xFF09090B)
    /** Campos, filas de ajustes y tarjetas (el «Field» de musicfy). */
    val Card: Color get() = if (!o) Color(0xFFFFFFFF) else Color(0xFF18181B)
    /** Lo mismo pero un escalón más claro (campo con foco, mosaicos). */
    val CardHigh: Color get() = if (!o) Color(0xFFF5F3F1) else Color(0xFF27272A)
    /** Fondo de las hojas inferiores y de los menús. */
    val Hoja: Color get() = if (!o) Color(0xFFFFFFFF) else Color(0xFF131316)
    /** Filas sobre una hoja: un escalón más claras que la hoja. */
    val HojaFila: Color get() = if (!o) Color(0xFFF5F3F1) else Color(0xFF18181B)
    /** Tinte del cristal de la barra y el mini lector (#131313 al 78 % sobre el fondo desenfocado). */
    val Cristal: Color get() = if (!o) Color(0xFFFFFFFF) else Color(0xFF18181B)
    val Glass: Color get() = if (!o) Color(0xF5FFFFFF) else Color(0xF018181B)
    val GlassBorder: Color get() = if (!o) Color(0xFFEBE8E4) else Color(0xFF27272A)
    // Borde de cristal: una línea finísima (blanco al 5 % en oscuro), como el de musicfy.
    val GlassBorderBrush: Brush get() = if (!o) Brush.verticalGradient(listOf(Color(0x1F000000), Color(0x0F000000)))
        else Brush.verticalGradient(listOf(Color(0x14FFFFFF), Color(0x0DFFFFFF)))
    val Text: Color get() = if (!o) Color(0xFF09090B) else Color(0xFFFAFAFA)
    val Muted: Color get() = if (!o) Color(0xFF59544F) else Color(0xFFA1A1AA)
    /** Texto de pista dentro de un campo vacío. */
    val Pista: Color get() = if (!o) Color(0xFF706C67) else Color(0xFF82828A)
    /** Botones redondos y píldoras (el gris #2C2C2E de musicfy). */
    val PillFill: Color get() = if (!o) Color(0x1409090B) else Color(0x1AFAFAFA)
    /** Línea divisoria fina. */
    val Linea: Color get() = if (!o) Color(0xFFEBE8E4) else Color(0xFF27272A)
    /** Velo para resaltar una fila al pulsar (blanco al 12 %). */
    val Resalte: Color get() = if (!o) Color(0x14000000) else Color(0x1FFFFFFF)
    /** Píldora iluminada de la pestaña activa (blanco al 10 %). */
    val Iluminada: Color get() = if (!o) Color(0x1409090B) else Color(0x1AFAFAFA)
    /** Fondo de los botones redondos que van encima de imágenes (portada, cabeceras). */
    val SobreImagen: Color get() = if (!o) Color(0x99FFFFFF) else Color(0x66000000)
    /** Círculo del icono de una fila de ajustes (claro, con el glifo oscuro). */
    val IconoFila: Color get() = if (!o) Color(0xFF1C1C1E) else Color(0xFFE5E5EA)
    val IconoFilaGlifo: Color get() = if (!o) Color.White else Color(0xFF1C1C1E)
    val Aviso: Color get() = if (!o) Color(0xFFFFFFFF) else Color(0xFF1E1E1E)
    val Error: Color = Color(0xFFE57373)
}

/**
 * Tipografía: los estilos de Mochy (ui/mochy/MochyType.kt, Inter SemiBold con -0.05 em) con los nombres de Shiori.
 * Display es el título de página de Mochy (34 sp, negrita, -0.04 em).
 */
object LectorType {
    private val m = co.saerling.rutas.ui.mochy.AppTypography
    val Display = m.displaySmall.copy(fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.04).em)
    val Hero = m.headlineSmall.copy(fontWeight = FontWeight.Bold)
    val Section = m.titleMedium
    val Body = m.bodyMedium
    val Label = m.labelMedium
    val Mono = TextStyle(fontFamily = co.saerling.rutas.GeistMono, fontWeight = FontWeight.Medium, fontSize = 12.sp)
    /** Etiqueta de Paradero: Geist Mono en mayúsculas espaciadas (11 sp, +1.8). */
    val Eyebrow = TextStyle(fontFamily = co.saerling.rutas.GeistMono, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 1.8.sp)
}
