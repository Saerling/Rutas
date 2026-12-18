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

    // Estilo de Plata (Monarch): crema en claro, casi negro en oscuro, tarjetas con borde fino y texto cálido.
    val Bg: Color get() = if (!o) Color(0xFFF5F1E8) else if (p) Color.Black else Color(0xFF0B0B0C)
    /** Campos, filas de ajustes y tarjetas. */
    val Card: Color get() = if (!o) Color(0xFFFFFDF8) else Color(0xFF131316)
    /** Lo mismo pero un escalón más marcado (campo con foco, mosaicos). */
    val CardHigh: Color get() = if (!o) Color(0xFFEFE9DC) else Color(0xFF1C1C20)
    /** Fondo de las hojas inferiores y de los menús. */
    val Hoja: Color get() = if (!o) Color(0xFFF8F4EC) else Color(0xFF0F0F11)
    /** Filas sobre una hoja: un escalón distintas de la hoja. */
    val HojaFila: Color get() = if (!o) Color(0xFFFFFDF8) else Color(0xFF16161A)
    /** Tinte del cristal de la barra. */
    val Cristal: Color get() = if (!o) Color(0xFFFFFDF8) else Color(0xFF151518)
    val Glass: Color get() = if (!o) Color(0xF5FFFDF8) else Color(0xF0151518)
    val GlassBorder: Color get() = if (!o) Color(0xFFE3DCCD) else Color(0xFF24242A)
    // Borde de cristal: una línea finísima (blanco al 5 % en oscuro), como el de musicfy.
    val GlassBorderBrush: Brush get() = if (!o) Brush.verticalGradient(listOf(Color(0x1F000000), Color(0x0F000000)))
        else Brush.verticalGradient(listOf(Color(0x14FFFFFF), Color(0x0DFFFFFF)))
    val Text: Color get() = if (!o) Color(0xFF17150F) else Color(0xFFF3F1EC)
    val Muted: Color get() = if (!o) Color(0xFF6C675C) else Color(0xFF8F8D87)
    /** Texto de pista dentro de un campo vacío. */
    val Pista: Color get() = if (!o) Color(0xFF6A645A) else Color(0xFF7D7B76)
    /** Etiquetas en mono (las de sección): el tono cálido de Plata. */
    val Acento: Color get() = if (!o) Color(0xFFA84E22) else Color(0xFFD98B5F)
    /** A tiempo / en vivo. */
    val Bien: Color get() = if (!o) Color(0xFF2C8A57) else Color(0xFF4CC38A)
    /** Tarde o con aviso. */
    val Tarde: Color get() = if (!o) Color(0xFF9A6210) else Color(0xFFE5A84B)
    /** Pista de los medidores (lo que falta). */
    val PistaMedidor: Color get() = if (!o) Color(0xFFE3DCCD) else Color(0xFF2C2C32)
    /** Botones redondos y píldoras (el gris #2C2C2E de musicfy). */
    val PillFill: Color get() = if (!o) Color(0x1409090B) else Color(0x1AFAFAFA)
    /** Línea divisoria fina. */
    val Linea: Color get() = if (!o) Color(0xFFE3DCCD) else Color(0xFF24242A)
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
    /** Título de página: Instrument Serif, como Plata. */
    val Display = TextStyle(fontFamily = co.saerling.rutas.InstrumentSerif, fontWeight = FontWeight.Normal, fontSize = 38.sp, lineHeight = 42.sp, letterSpacing = (-0.01).em)
    /** Frase en serif sobre un número grande («Tu B13 llega en»). */
    val Serif = TextStyle(fontFamily = co.saerling.rutas.InstrumentSerif, fontWeight = FontWeight.Normal, fontSize = 26.sp, lineHeight = 29.sp)
    /** El dato principal, grande y con aire (Copilot): Geist SemiBold apretado, con números tabulares. */
    val Numero = TextStyle(fontFamily = co.saerling.rutas.Geist, fontWeight = FontWeight.SemiBold, fontSize = 54.sp, lineHeight = 56.sp, letterSpacing = (-0.035).em, fontFeatureSettings = "tnum")
    val NumeroMedio = TextStyle(fontFamily = co.saerling.rutas.Geist, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 31.sp, letterSpacing = (-0.03).em, fontFeatureSettings = "tnum")
    val Hero = m.headlineSmall.copy(fontWeight = FontWeight.Bold)
    val Section = m.titleMedium
    val Body = m.bodyMedium
    val Label = m.labelMedium
    val Mono = TextStyle(fontFamily = co.saerling.rutas.GeistMono, fontWeight = FontWeight.Medium, fontSize = 12.sp)
    /** Etiqueta de Paradero: Geist Mono en mayúsculas espaciadas (11 sp, +1.8). */
    val Eyebrow = TextStyle(fontFamily = co.saerling.rutas.GeistMono, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 1.2.sp)
}
