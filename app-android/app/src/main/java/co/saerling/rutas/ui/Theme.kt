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
    /** Tema claro: fondo crema y letra casi negra. */
    var dia by mutableStateOf(false)
    val oscuro: Boolean get() = !dia
    var puro by mutableStateOf(true)
    var nord by mutableStateOf(false)
}

/**
 * Colores de la app: crema de día, casi negro de noche y azul pizarra en Nord, con tarjetas macizas encima. La luz
 * naranja vive solo en la portada, el ícono y la tarjeta de TuLlave. Son propiedades calculadas: siguen al tema sin
 * pasar nada por parámetros.
 */
object LectorColors {
    private fun c(dia: Long, noche: Long, nord: Long) = Color(if (TemaActual.nord) nord else if (TemaActual.dia) dia else noche)

    val Bg: Color get() = if (!TemaActual.nord && !TemaActual.dia && TemaActual.puro) Color.Black else c(0xFFF4F2EA, 0xFF0C0C0E, 0xFF2E3440)
    /** Tarjetas, listas y campos. */
    val Card: Color get() = c(0xFFFFFEFA, 0xFF171719, 0xFF3B4252)
    /** Un escalón más marcado: placas, círculos de ícono y botones secundarios. */
    val CardHigh: Color get() = c(0xFFEAE7DC, 0xFF242326, 0xFF4A5468)
    /** Fondo de las hojas inferiores y de los menús. */
    val Hoja: Color get() = c(0xFFF8F6EF, 0xFF121214, 0xFF343B49)
    /** Filas sobre una hoja: un escalón distintas de la hoja. */
    val HojaFila: Color get() = c(0xFFFFFEFA, 0xFF1D1D20, 0xFF3F475A)
    /** Tinte del cristal de la barra. */
    val Cristal: Color get() = c(0xFFFFFEFA, 0xFF232326, 0xFF3B4252)
    /** Lo que flota sobre el mapa: casi macizo. */
    val Glass: Color get() = c(0xF5FFFEFA, 0xF5232326, 0xF53B4252)
    /** El borde finísimo de tarjetas y cristales. */
    val GlassBorder: Color get() = c(0x0F000000, 0x14FFFFFF, 0x12FFFFFF)
    val GlassBorderBrush: Brush get() = androidx.compose.ui.graphics.SolidColor(GlassBorder)
    val Text: Color get() = c(0xFF171611, 0xFFF3F2EE, 0xFFECEFF4)
    val Muted: Color get() = c(0xFF625F55, 0xFFA5A39D, 0xFFC2CAD8)
    /** Solo adornos: la flecha de una fila. */
    val Tenue: Color get() = c(0xFF8B877A, 0xFF85837D, 0xFF98A3B8)
    /** Lo que se camina, en el mapa. */
    val APieEnMapa: Color get() = c(0xFF8B877A, 0xFF9A948E, 0xFF9AA6BA)
    /** Texto de pista dentro de un campo vacío. */
    val Pista: Color get() = Muted
    /** La luz de Rutas para letra: oscurecida en claro y aclarada en oscuro, así se lee en pequeño. */
    val Acento: Color get() = c(0xFFC2370B, 0xFFFF8A5C, 0xFFEBCB8B)
    /** Fondo tenue de un ícono en acento. */
    val AcentoSuave: Color get() = c(0xFFFBE5DA, 0xFF3B1C10, 0xFF514F54)
    /** Las etiquetas en Geist Mono. */
    val Etiqueta: Color get() = c(0xFF9C431C, 0xFFE89A6D, 0xFFEBCB8B)
    /** A tiempo / en vivo. */
    val Bien: Color get() = c(0xFF1D7A4A, 0xFF58CD92, 0xFFB5CF9F)
    /** Tarde o con aviso. */
    val Tarde: Color get() = c(0xFF8A5A0C, 0xFFE9B15A, 0xFFEBCB8B)
    /** Trancado, cancelado o con error. */
    val Error: Color get() = c(0xFFA8392B, 0xFFFF9385, 0xFFF0B4BA)
    /** La placa pequeña del código de una ruta. */
    val Placa: Color get() = CardHigh
    /** El color de una ruta en una línea fina: tal cual de día, un poco aclarado de noche para que no se pierda. */
    fun linea(color: Color): Color = if (TemaActual.dia) color else androidx.compose.ui.graphics.lerp(color, Color.White, if (TemaActual.nord) .34f else .16f)
    /** Pista de los medidores (lo que falta). */
    val PistaMedidor: Color get() = CardHigh
    /** Botones redondos y píldoras. */
    val PillFill: Color get() = CardHigh
    /** Línea divisoria fina. */
    val Linea: Color get() = c(0x14000000, 0x17FFFFFF, 0x1FFFFFFF)
    /** Velo para resaltar una fila al pulsar. */
    val Resalte: Color get() = c(0x0F000000, 0x14FFFFFF, 0x14FFFFFF)
    /** Píldora iluminada de la pestaña activa. */
    val Iluminada: Color get() = c(0x14000000, 0x1AFAFAFA, 0x1AFAFAFA)
    /** Fondo de los botones redondos que van encima de imágenes. */
    val SobreImagen: Color get() = Color(0x66000000)
    /** Cuadro del ícono de una fila. */
    val IconoFila: Color get() = CardHigh
    val IconoFilaGlifo: Color get() = Text
    val Aviso: Color get() = c(0xFFFFFEFA, 0xFF29292D, 0xFF434C5E)
}

/**
 * Tipografía de la filosofía de diseño: Instrument Serif para títulos (38), secciones (24) y frases; Geist para filas
 * (16) y detalles (14, con números tabulares); Geist Mono en mayúsculas (12) solo para etiquetas pequeñas.
 */
object LectorType {
    private fun geist(tam: Int, alto: Int, peso: FontWeight, junta: Double = -0.012) = TextStyle(fontFamily = co.saerling.rutas.Geist, fontWeight = peso, fontSize = tam.sp, lineHeight = alto.sp, letterSpacing = junta.em, fontFeatureSettings = "tnum")
    /** Título de página. */
    val Display = TextStyle(fontFamily = co.saerling.rutas.InstrumentSerif, fontWeight = FontWeight.Normal, fontSize = 38.sp, lineHeight = 40.sp, letterSpacing = (-0.018).em)
    /** La frase que abre Cerca y la guía. */
    val Frase = Display.copy(fontSize = 42.sp, lineHeight = 44.sp)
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
    val Eyebrow = TextStyle(fontFamily = co.saerling.rutas.GeistMono, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = .055.em)
    /** Título de una fila. */
    val Fila = geist(16, 20, FontWeight.Medium)
    /** Los minutos a la derecha de una fila. */
    val Min = TextStyle(fontFamily = co.saerling.rutas.Geist, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 24.sp, letterSpacing = (-0.03).em, fontFeatureSettings = "tnum")
}
