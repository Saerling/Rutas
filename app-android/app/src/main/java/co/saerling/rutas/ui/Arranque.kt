package co.saerling.rutas.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

/**
 * La apertura. La portada de Cerca se enciende sola a partir del dibujo de la pantalla de inicio del sistema, siguiendo
 * [ArranqueRevelado]; aquí solo corre su reloj. Si la app no abre en la portada (un atajo del ícono) o se pide «Ver
 * animación», la misma portada va encima ([tapa]) y se retira para dejar ver lo que hay.
 */
@Composable
fun ArranqueOverlay(tapa: Boolean, repetida: Boolean, alTerminar: () -> Unit) {
    val fuera = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        val modo = if (MovimientoReducido.activo) AnimArranque.NINGUNA else Aspecto.arranque
        val luz = Animatable(ArranqueRevelado.valor)
        when (modo) {
            AnimArranque.LUZ -> {
                delay(60)
                luz.animateTo(1f, spring(dampingRatio = .86f, stiffness = 95f, visibilityThreshold = .002f)) { ArranqueRevelado.valor = value }
            }
            AnimArranque.RAPIDA -> luz.animateTo(1f, tween(280, easing = EnfasisEasing)) { ArranqueRevelado.valor = value }
            AnimArranque.NINGUNA -> Unit
        }
        ArranqueRevelado.valor = 1f
        if (tapa && modo != AnimArranque.NINGUNA) {
            // Con un atajo ibas a otra cosa: se quita apenas se enciende. Si la pediste para verla, se queda un momento.
            if (modo == AnimArranque.LUZ) delay(if (repetida) 700 else 40)
            fuera.animateTo(1f, tween(if (modo == AnimArranque.LUZ) 320 else 160, easing = EnfasisEasing))
        }
        alTerminar()
    }
    if (tapa) Box(
        Modifier.fillMaxSize().graphicsLayer { val f = fuera.value; alpha = 1f - f; scaleX = 1f + .06f * f; scaleY = 1f + .06f * f }
            .pointerInput(Unit) { detectTapGestures { } }, // mientras dura, nada de toques a la app de debajo
    ) { Portada(PortadaRutas.dato?.takeIf { repetida } ?: DatoPortada("", ""), { 0f }, viva = true) }
}

/** Cuánto se ha encendido la portada (0 = la pantalla de inicio del sistema, 1 = encendida). */
object ArranqueRevelado {
    var valor by androidx.compose.runtime.mutableFloatStateOf(1f)
    var repetir by androidx.compose.runtime.mutableIntStateOf(0)
}
