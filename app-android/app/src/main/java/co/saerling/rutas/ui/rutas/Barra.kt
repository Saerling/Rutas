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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
private fun Modifier.cristalBarra(luz: () -> Float): Modifier = this
    .graphicsLayer {
        // Sobre la portada no hay sombra: solo el cristal claro y su borde.
        shadowElevation = ChromeShadow.radius.toPx() * (1f - luz()); shape = CircleShape; clip = true
        ambientShadowColor = ChromeShadow.color; spotShadowColor = ChromeShadow.color
    }
    .drawWithContent {
        val l = luz()
        drawContent()
        if (l < 1f) drawChromeOutline(Offset.Zero, size, cornerRadius = size.height / 2f, alpha = 1f - l)
        if (l > 0f) { val g = 1.dp.toPx(); drawRoundRect(BordeLuz, Offset(g / 2, g / 2), Size(size.width - g, size.height - g), CornerRadius(size.height / 2), style = Stroke(g), alpha = l) }
    }

/** El fondo de la barra: el cristal de siempre y, sobre la luz de la portada, un blanco tenue (sin desenfocar nada). */
@Composable
private fun FondoBarra(luz: State<Float>) {
    val conCristal by remember(luz) { derivedStateOf { luz.value < 1f } }
    if (conCristal) FondoCristal(CristalApp, Modifier.fillMaxSize().graphicsLayer { alpha = 1f - luz.value })
    Box(Modifier.fillMaxSize().drawBehind { drawRect(CristalLuz, alpha = luz.value) })
}

/** 1 = la barra va sobre la luz de la portada (tinta blanca); 0 = sobre la página. */
@Composable
fun luzDeBarra(): State<Float> = animateFloatAsState(if (PortadaRutas.sobreLuz) 1f else 0f, tween(if (Mov.reducido) 0 else 300), label = "luz")

/** Cuánto más ancha es la pestaña elegida (lleva su palabra) que las demás (solo ícono). */
private const val ANCHO_ELEGIDA = 2.1f
private val AltoPildora = 40.dp

/**
 * La barra de pestañas de la filosofía de diseño: 52 de alto, la elegida muestra su nombre en serif dentro de una
 * píldora de 40 y las demás solo su ícono. La píldora se desliza de una a otra: el borde de adelante llega antes que
 * el de atrás. Se lee todo al dibujar o al medir, así que moverse no recompone nada.
 */
@Composable
fun BarraRutas(pestanas: List<Pestana>, elegida: Int, alElegir: (Pestana) -> Unit, luz: State<Float>, modifier: Modifier = Modifier, dentro: Modifier = Modifier) {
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
    val texto = LectorColors.Text
    val tinta = { lerp(texto, Color.White, luz.value) }
    Box(modifier.height(AltoBarra).cristalBarra { luz.value }.then(dentro)) {
        FondoBarra(luz)
        Row(
            Modifier.fillMaxSize().padding(horizontal = 6.dp).drawBehind {
                val h = AltoPildora.toPx()
                drawRoundRect(tinta().copy(alpha = 0.1f + 0.05f * luz.value), Offset(izq.value * size.width, (size.height - h) / 2), Size((der.value - izq.value).coerceAtLeast(0f) * size.width, h), CornerRadius(h / 2), alpha = visible.value)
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
                    Icon(p.apagado, null, tint = tinta(), modifier = Modifier.size(24.dp).graphicsLayer { alpha = (0.7f + 0.2f * luz.value) * (1f - palabra.value) })
                    if (sel || palabra.value > 0f) Text(
                        p.label, style = LectorType.Serif.copy(fontSize = 19.sp, lineHeight = 22.sp), color = tinta(), maxLines = 1, softWrap = false,
                        modifier = Modifier.graphicsLayer { alpha = palabra.value },
                    )
                }
            }
        }
    }
}

/** Buscar, en su esfera de 52 al lado de la barra. */
@Composable
fun EsferaBarra(p: Pestana, elegida: Boolean, alElegir: () -> Unit, luz: State<Float>, modifier: Modifier = Modifier) {
    val fuente = remember { MutableInteractionSource() }
    val texto = LectorColors.Text
    val tinta = { lerp(texto, Color.White, luz.value) }
    val prendida by animateFloatAsState(if (elegida) 1f else 0f, tween(180), label = "buscar")
    Box(
        modifier.size(AltoBarra).pressBounce(fuente, pressedScale = 0.92f).cristalBarra { luz.value }
            .semantics { contentDescription = p.label; role = Role.Tab; selected = elegida }
            .clickable(fuente, null) { Tacto.tic(); alElegir() },
        Alignment.Center,
    ) {
        FondoBarra(luz)
        Box(Modifier.size(AltoPildora).drawBehind { drawCircle(tinta().copy(alpha = 0.1f), alpha = prendida) })
        Icon(if (elegida) p.activo else p.apagado, null, tint = tinta().copy(alpha = 0.7f + 0.3f * maxOf(prendida, luz.value * .7f)), modifier = Modifier.size(24.dp))
    }
}
