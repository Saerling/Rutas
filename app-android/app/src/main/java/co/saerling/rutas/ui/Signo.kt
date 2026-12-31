package co.saerling.rutas.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import co.saerling.rutas.R

private fun mezcla(a: Float, b: Float, f: Float) = a + (b - a) * f
private fun suave(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

/**
 * El signo de Rutas: una línea que dobla, tres veces. [r]: medio ancho en píxeles. En reposo ([junto] = 0) son las tres
 * líneas del ícono; cuando pasa algo se juntan en una sola pieza ([junto] = 1) y abre los ojos ([ojos], huecos por los
 * que se ve la luz). [aplasta]: cuánto se achata al rebotar.
 */
fun DrawScope.signo(centro: Offset, r: Float, color: Color = Color.White, junto: Float = 0f, ojos: Float = 0f, aplasta: Float = 0f, camino: Path = Path()) {
    val z = r * .92f
    val sx = z * (1f + aplasta); val sy = z * (1f - aplasta)
    val c = 1f - junto.coerceIn(0f, 1f)
    fun piezas() {
        val cuerpo = suave(.25f, 1f, 1f - c)
        if (cuerpo > .01f) drawRoundRect(color, Offset(centro.x - 1.1f * sx * cuerpo, centro.y - .74f * sy * cuerpo), Size(2.2f * sx * cuerpo, 1.48f * sy * cuerpo), CornerRadius(.6f * sx * cuerpo, .6f * sy * cuerpo))
        val alto = .42f * c; val x = mezcla(.72f, .85f, c)
        camino.rewind()
        for (i in -1..1) {
            val o = i * mezcla(.34f, .43f, c); val q = .414f * o * c
            camino.moveTo(centro.x - x * sx, centro.y + (alto + o) * sy)
            camino.lineTo(centro.x + (-.42f + q) * sx, centro.y + (alto + o) * sy)
            camino.lineTo(centro.x + (.42f + q) * sx, centro.y + (-alto + o) * sy)
            camino.lineTo(centro.x + x * sx, centro.y + (-alto + o) * sy)
        }
        drawPath(camino, color, style = Stroke(mezcla(.4f, .3f, c) * z, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    if (ojos <= .03f) { piezas(); return }
    drawIntoCanvas { lienzo ->
        lienzo.saveLayer(Rect(centro, r * 1.7f), Paint())
        piezas()
        val h = (.4f * z * ojos).coerceAtLeast(1.4f); val w = .15f * z
        for (s in intArrayOf(-1, 1)) drawRoundRect(Color.Black, Offset(centro.x + s * .32f * z - w / 2, centro.y - .04f * z - h / 2), Size(w, h), CornerRadius(w / 2), blendMode = BlendMode.Clear)
        lienzo.restore()
    }
}

/** El signo ocupa el 58 % del ícono. */
internal const val RADIO_EN_ICONO = .3f

/** El ícono de la app en pequeño: el signo en blanco sobre su luz, en un cuadrado de esquinas redondas. */
@Composable
fun LogoApp(modifier: Modifier = Modifier, lado: Dp = 42.dp) {
    Box(modifier.size(lado).clip(SuaveShape(lado * .31f)), Alignment.Center) {
        Image(painterResource(R.drawable.ic_luz), "Rutas", Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        Canvas(Modifier.matchParentSize()) { signo(center, size.minDimension * RADIO_EN_ICONO) }
    }
}
