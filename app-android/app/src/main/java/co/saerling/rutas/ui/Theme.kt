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
    /** Siempre letra clara: toda la app va sobre la luz (también de día). Queda por las piezas que lo consultan. */
    var oscuro by mutableStateOf(true)
    /** Tema claro: la luz naranja encendida. Sin él, la misma luz casi apagada. */
    var dia by mutableStateOf(false)
    var puro by mutableStateOf(true)
    var nord by mutableStateOf(false)
    /** Cuál de las luces toca: cambia cuando hay que volver a calcular el fondo o el mapa. */
    val luz: Int get() = if (nord) 3 else if (dia) 0 else if (puro) 1 else 2
}

/**
 * Colores de la app: «todo sobre la luz». El fondo es la misma luz de la portada, más oscura, y encima van letra clara y
 * tarjetas translúcidas. Son propiedades calculadas: siguen al tema (día, noche, Nord) sin pasar nada por parámetros.
 */
object LectorColors {
    private fun c(dia: Long, noche: Long, nord: Long) = Color(if (TemaActual.nord) nord else if (TemaActual.dia) dia else noche)

    /** El tono más oscuro de la luz: tinta de lo que va sobre blanco, y fondo mientras la luz se calcula. */
    val Bg: Color get() = c(0xFF2A0604, 0xFF0B0504, 0xFF2A303C)
    /** Campos, filas de ajustes y tarjetas: translúcidas, la luz sigue por debajo. */
    val Card: Color get() = c(0xCC4C1208, 0xDB1D1311, 0xCC3F4A5E)
    /** Lo mismo pero un escalón más marcado (campo con foco, mosaicos). */
    val CardHigh: Color get() = c(0xD9612A20, 0xE6312522, 0xD94A5568)
    /** Fondo de las hojas inferiores y de los menús: macizo. */
    val Hoja: Color get() = c(0xFF3A0D06, 0xFF150E0C, 0xFF323947)
    /** Filas sobre una hoja: un escalón distintas de la hoja. */
    val HojaFila: Color get() = c(0xFF52190E, 0xFF231917, 0xFF3F4A5E)
    /** Tinte del cristal de la barra. */
    val Cristal: Color get() = c(0xFF4A1207, 0xFF171210, 0xFF3B4252)
    /** Lo que flota sobre la página o el mapa: casi macizo. */
    val Glass: Color get() = c(0xF74A1207, 0xF7171210, 0xF73B4252)
    val GlassBorder: Color get() = c(0x1AFFFFFF, 0x12FFFFFF, 0x14FFFFFF)
    val GlassBorderBrush: Brush get() = Brush.verticalGradient(listOf(Color(0x24FFFFFF), Color(0x12FFFFFF)))
    val Text: Color get() = c(0xFFFFFFFF, 0xFFFBF6F0, 0xFFECEFF4)
    val Muted: Color get() = c(0xE0FFFFFF, 0xADFBF6F0, 0xD6ECEFF4)
    /** Lo que se camina, en el mapa: macizo (el mapa no admite transparencia) y más suave que las rutas. */
    val APieEnMapa: Color get() = c(0xFFC2A99E, 0xFF9A948E, 0xFF9AA6BA)
    /** Texto de pista dentro de un campo vacío. */
    val Pista: Color get() = c(0xD1FFFFFF, 0x9EFBF6F0, 0xCCECEFF4)
    /** El durazno de la luz para letra: se lee en pequeño sobre las tres. */
    val Acento: Color get() = c(0xFFFFDCC0, 0xFFFF9668, 0xFFF0D59E)
    /** A tiempo / en vivo. */
    val Bien: Color get() = c(0xFFA8F4C5, 0xFF5FD59A, 0xFFC3DFAC)
    /** Tarde o con aviso. */
    val Tarde: Color get() = c(0xFFFFE08F, 0xFFF0B456, 0xFFF0D59E)
    /** Trancado, cancelado o con error. */
    val Error: Color get() = c(0xFFFFD0CC, 0xFFFF8A84, 0xFFF9CDD2)
    /** La placa pequeña del código de una ruta: oscura, para que su marca de color se vea. */
    val Placa: Color get() = c(0xEB170503, 0xEB0B0807, 0xEB242933)
    /** El color de una ruta en una línea fina sobre la luz o una tarjeta: aclarado, para que no se pierda en el naranja. */
    fun linea(color: Color): Color = androidx.compose.ui.graphics.lerp(color, Color.White, if (TemaActual.nord) .4f else if (TemaActual.dia) .55f else .3f)
    /** Pista de los medidores (lo que falta). */
    val PistaMedidor: Color get() = c(0x38FFFFFF, 0x2EFFFFFF, 0x33FFFFFF)
    /** Botones redondos y píldoras. */
    val PillFill: Color get() = c(0x17FFFFFF, 0x17FAFAFA, 0x12FFFFFF)
    /** Línea divisoria fina. */
    val Linea: Color get() = c(0x24FFFFFF, 0x1AFFFFFF, 0x1FFFFFFF)
    /** Velo para resaltar una fila al pulsar. */
    val Resalte: Color get() = Color(0x1FFFFFFF)
    /** Píldora iluminada de la pestaña activa. */
    val Iluminada: Color get() = Color(0x1AFAFAFA)
    /** Fondo de los botones redondos que van encima de imágenes (portada, cabeceras). */
    val SobreImagen: Color get() = Color(0x66000000)
    /** Círculo del icono de una fila de ajustes (claro, con el glifo oscuro). */
    val IconoFila: Color get() = c(0xFFFFFFFF, 0xFFF1E9E3, 0xFFECEFF4)
    val IconoFilaGlifo: Color get() = Bg
    val Aviso: Color get() = c(0xFF571509, 0xFF231917, 0xFF434C5E)
}

/**
 * Tipografía de la filosofía de diseño: Instrument Serif para títulos (36), secciones (24) y frases; Geist para filas
 * (16) y detalles (14, con números tabulares); Geist Mono en mayúsculas (12) solo para etiquetas pequeñas.
 */
object LectorType {
    private fun geist(tam: Int, alto: Int, peso: FontWeight, junta: Double = -0.012) = TextStyle(fontFamily = co.saerling.rutas.Geist, fontWeight = peso, fontSize = tam.sp, lineHeight = alto.sp, letterSpacing = junta.em, fontFeatureSettings = "tnum")
    /** Título de página. */
    val Display = TextStyle(fontFamily = co.saerling.rutas.InstrumentSerif, fontWeight = FontWeight.Normal, fontSize = 36.sp, lineHeight = 39.sp, letterSpacing = (-0.01).em)
    /** Título de una parte de la página y frases («15 paradas», «Tu B13 llega en»). */
    val Serif = TextStyle(fontFamily = co.saerling.rutas.InstrumentSerif, fontWeight = FontWeight.Normal, fontSize = 24.sp, lineHeight = 28.sp)
    /** El dato principal, grande y con aire (Copilot): Geist SemiBold apretado, con números tabulares. */
    val Numero = TextStyle(fontFamily = co.saerling.rutas.Geist, fontWeight = FontWeight.SemiBold, fontSize = 54.sp, lineHeight = 56.sp, letterSpacing = (-0.035).em, fontFeatureSettings = "tnum")
    val NumeroMedio = TextStyle(fontFamily = co.saerling.rutas.Geist, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 31.sp, letterSpacing = (-0.03).em, fontFeatureSettings = "tnum")
    val Hero = geist(24, 30, FontWeight.SemiBold, -0.03)
    val Section = geist(16, 21, FontWeight.Medium)
    val Body = geist(14, 20, FontWeight.Normal, -0.005)
    val Label = geist(13, 17, FontWeight.Normal, -0.005)
    val Mono = TextStyle(fontFamily = co.saerling.rutas.GeistMono, fontWeight = FontWeight.Medium, fontSize = 12.sp)
    val Eyebrow = TextStyle(fontFamily = co.saerling.rutas.GeistMono, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 1.0.sp)
}
