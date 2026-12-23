package co.saerling.rutas.ui.rutas

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.saerling.rutas.ui.*
import co.saerling.rutas.ui.mochy.ChromeShadow
import co.saerling.rutas.ui.mochy.drawChromeOutline
import co.saerling.rutas.ui.mochy.pressBounce
import kotlinx.coroutines.launch

/** El cristal de la barra y de la esfera de buscar: recorte redondo, sombra suave y borde fino. */
@Composable
private fun Modifier.cristalBarra(): Modifier = this
    .shadow(ChromeShadow.radius, CircleShape, clip = false, ambientColor = ChromeShadow.color, spotColor = ChromeShadow.color)
    .clip(CircleShape)
    .drawWithContent { drawContent(); drawChromeOutline(Offset.Zero, size, cornerRadius = size.height / 2f) }

/** Cuánto más ancha es la pestaña elegida (lleva su palabra) que las demás (solo ícono). */
private const val ANCHO_ELEGIDA = 2.1f
private val AltoPildora = 40.dp

/**
 * La barra de pestañas de la filosofía de diseño: 52 de alto, la elegida muestra su nombre en serif dentro de una
 * píldora de 40 y las demás solo su ícono. La píldora se desliza de una a otra: el borde de adelante llega antes que
 * el de atrás. Se lee todo al dibujar o al medir, así que moverse no recompone nada.
 */
@Composable
fun BarraRutas(pestanas: List<Pestana>, elegida: Int, alElegir: (Pestana) -> Unit, modifier: Modifier = Modifier, dentro: Modifier = Modifier) {
    val total = pestanas.size - 1 + ANCHO_ELEGIDA
    val izq = remember { Animatable(elegida.coerceAtLeast(0) / total) }
    val der = remember { Animatable((elegida.coerceAtLeast(0) + ANCHO_ELEGIDA) / total) }
    val visible = remember { Animatable(if (elegida >= 0) 1f else 0f) }
    LaunchedEffect(elegida) {
        if (elegida < 0) { visible.animateTo(0f, tween(160)); return@LaunchedEffect }
        val a = elegida / total; val b = (elegida + ANCHO_ELEGIDA) / total
        if (visible.value == 0f || Mov.reducido) { izq.snapTo(a); der.snapTo(b) }
        launch { visible.animateTo(1f, tween(160)) }
        val derecha = a > izq.value
        val adelante = spring<Float>(dampingRatio = 0.86f, stiffness = 700f)
        val atras = spring<Float>(dampingRatio = 0.86f, stiffness = 380f)
        launch { izq.animateTo(a, if (derecha) atras else adelante) }
        der.animateTo(b, if (derecha) adelante else atras)
    }
    val luz = LectorColors.Text.copy(alpha = 0.1f)
    Box(modifier.height(AltoBarra).cristalBarra().then(dentro)) {
        FondoCristal(CristalApp, Modifier.fillMaxSize())
        Row(
            Modifier.fillMaxSize().padding(horizontal = 6.dp).drawBehind {
                val h = AltoPildora.toPx()
                drawRoundRect(luz, Offset(izq.value * size.width, (size.height - h) / 2), Size((der.value - izq.value).coerceAtLeast(0f) * size.width, h), CornerRadius(h / 2), alpha = visible.value)
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            pestanas.forEachIndexed { i, p ->
                val sel = i == elegida
                val fuente = remember { MutableInteractionSource() }
                val ancho by animateFloatAsState(if (sel) ANCHO_ELEGIDA else 1f, spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow * 1.4f), label = "ancho")
                val palabra = animateFloatAsState(if (sel) 1f else 0f, tween(if (sel) 220 else 120), label = "palabra")
                Box(
                    Modifier.weight(ancho).fillMaxHeight().pressBounce(fuente, pressedScale = 0.88f)
                        .semantics(mergeDescendants = true) { contentDescription = p.label; role = Role.Tab; selected = sel }
                        .clickable(fuente, null) { Tacto.tic(); alElegir(p) },
                    Alignment.Center,
                ) {
                    Icon(p.apagado, null, tint = LectorColors.Text, modifier = Modifier.size(24.dp).graphicsLayer { alpha = 0.7f * (1f - palabra.value) })
                    if (sel || palabra.value > 0f) Text(
                        p.label, style = LectorType.Serif.copy(fontSize = 19.sp, lineHeight = 22.sp), color = LectorColors.Text, maxLines = 1, softWrap = false,
                        modifier = Modifier.graphicsLayer { alpha = palabra.value },
                    )
                }
            }
        }
    }
}

/** Buscar, en su esfera de 52 al lado de la barra. */
@Composable
fun EsferaBarra(p: Pestana, elegida: Boolean, alElegir: () -> Unit, modifier: Modifier = Modifier) {
    val fuente = remember { MutableInteractionSource() }
    val luz = LectorColors.Text.copy(alpha = 0.1f)
    val prendida by animateFloatAsState(if (elegida) 1f else 0f, tween(180), label = "buscar")
    Box(
        modifier.size(AltoBarra).pressBounce(fuente, pressedScale = 0.92f).cristalBarra()
            .semantics { contentDescription = p.label; role = Role.Tab; selected = elegida }
            .clickable(fuente, null) { Tacto.tic(); alElegir() },
        Alignment.Center,
    ) {
        FondoCristal(CristalApp, Modifier.fillMaxSize())
        Box(Modifier.size(AltoPildora).drawBehind { drawCircle(luz, alpha = prendida) })
        Icon(if (elegida) p.activo else p.apagado, null, tint = LectorColors.Text.copy(alpha = 0.7f + 0.3f * prendida), modifier = Modifier.size(24.dp))
    }
}
