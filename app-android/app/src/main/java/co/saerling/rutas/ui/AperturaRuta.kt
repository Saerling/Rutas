package co.saerling.rutas.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.hypot

/*
 * Geometría del icono (lienzo de 108, como el icono adaptable; ver design/icono.svg en el repo): la ruta va del paradero
 * de salida (anillo, abajo a la izquierda) al destino (disco, arriba a la derecha) y el bus va en la mitad.
 */
private val P0 = Offset(34f, 71f)
private val P1 = Offset(62f, 74f)
private val P2 = Offset(46f, 37f)
private val P3 = Offset(74f, 37f)
private const val ESCALA_ICONO = 1.16f
private val Rojo = Color(0xFFFF3B30)
private val Rojo2 = Color(0xFFE01E37)
private val Naranja = Color(0xFFFF6A3D)
private val FondoIcono = Color(0xFF0B0B0C)

/** Arranca rápido, frena al final: como un bus que llega al paradero. */
private val Llegada = CubicBezierEasing(0.45f, 0f, 0.15f, 1f)
private val Apertura = CubicBezierEasing(0.6f, 0f, 0.2f, 1f)

/**
 * Animación de inicio «Ruta» (unos 0,9 s). El primer fotograma es la pantalla de inicio del sistema (Android 12+:
 * fondo oscuro y solo el anillo de salida, mismo tamaño y sitio), luego la ruta se traza con su brillo, el bus la
 * recorre hasta la mitad, el destino aparece con un rebote y se abre como un círculo por el que aparece la app.
 * Tocar la pantalla la salta. [alRevelar] recibe 0→1 mientras la app de debajo queda a la vista.
 */
@Composable
fun AperturaRuta(alRevelar: (Float) -> Unit, alTerminar: () -> Unit) {
    val trazo = remember { Animatable(0f) }
    val destino = remember { Animatable(0f) }
    val abrir = remember { Animatable(0f) }
    val revelar by rememberUpdatedState(alRevelar)
    val terminar by rememberUpdatedState(alTerminar)
    var saltar by remember { mutableStateOf(false) }

    LaunchedEffect(saltar) {
        if (saltar) {
            abrir.animateTo(1f, tween(200)) { revelar(value) }
            terminar(); return@LaunchedEffect
        }
        delay(40)
        launch { delay(470); destino.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 520f)) }
        trazo.animateTo(1f, tween(560, easing = Llegada))
        delay(90)
        abrir.animateTo(1f, tween(460, easing = Apertura)) { revelar(value) }
        terminar()
    }

    val ruta = remember { Path() }
    val tramo = remember { Path() }
    val medida = remember { PathMeasure() }

    Canvas(
        Modifier.fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .pointerInput(Unit) { detectTapGestures { saltar = true } },
    ) {
        val u = 288.dp.toPx() / 108f * ESCALA_ICONO
        val c = Offset(size.width / 2f, size.height / 2f)
        fun p(o: Offset) = c + (o - Offset(54f, 54f)) * u
        ruta.reset(); ruta.moveTo(p(P0).x, p(P0).y)
        ruta.cubicTo(p(P1).x, p(P1).y, p(P2).x, p(P2).y, p(P3).x, p(P3).y)
        medida.setPath(ruta, false)
        val largo = medida.length
        val t = trazo.value
        val a = abrir.value
        val tinta = (1f - a * 1.6f).coerceIn(0f, 1f)

        drawRect(FondoIcono)
        withTransform({ scale(1f + 0.22f * a, 1f + 0.22f * a, p(P3)) }) {
            // La ruta dibujándose: brillo ancho debajo y el trazo con degradado encima.
            if (t > 0f) {
                tramo.reset()
                medida.getSegment(0f, largo * t, tramo, true)
                drawPath(tramo, Rojo.copy(alpha = 0.22f * tinta), style = Stroke(15f * u, cap = StrokeCap.Round))
                drawPath(tramo, Brush.linearGradient(listOf(Rojo2, Naranja), p(P0), p(P3)), alpha = tinta, style = Stroke(7f * u, cap = StrokeCap.Round))
            }
            // Anillo de salida.
            drawCircle(FondoIcono, 6f * u, p(P0), alpha = tinta)
            drawCircle(Color.White, 6f * u, p(P0), alpha = tinta, style = Stroke(3.6f * u))
            // Destino: aparece con un rebote cuando la ruta lo alcanza.
            val d = destino.value
            if (d > 0f) {
                drawCircle(Color.White, 8f * u * d, p(P3), alpha = tinta)
                drawCircle(Rojo2, 3.2f * u * d, p(P3), alpha = tinta)
            }
            // El bus sigue la ruta un poco detrás del trazo y se queda en la mitad, como en el icono.
            if (t > 0.02f) {
                val en = medida.getPosition(largo * 0.5f * t)
                val tan = medida.getTangent(largo * 0.5f * t)
                val grados = Math.toDegrees(atan2(tan.y, tan.x).toDouble()).toFloat()
                rotate(grados, en) {
                    drawRoundRect(Color.White, en - Offset(8.5f * u, 5f * u), Size(17f * u, 10f * u), CornerRadius(4.2f * u), alpha = tinta)
                    drawRoundRect(FondoIcono, en + Offset(3.2f * u, -3.4f * u), Size(3f * u, 6.8f * u), CornerRadius(1.3f * u), alpha = tinta)
                    drawRoundRect(FondoIcono.copy(alpha = 0.18f), en + Offset(-5.8f * u, -3.4f * u), Size(7.6f * u, 6.8f * u), CornerRadius(1.3f * u), alpha = tinta)
                }
            }
        }
        // El destino se abre: por el círculo se ve la app.
        if (a > 0f) {
            val lejos = listOf(Offset.Zero, Offset(size.width, 0f), Offset(0f, size.height), Offset(size.width, size.height))
                .maxOf { hypot(it.x - p(P3).x, it.y - p(P3).y) }
            drawCircle(Color.Transparent, 3.2f * u + (lejos * 1.05f) * a, p(P3), blendMode = BlendMode.Clear)
        }
    }
}
