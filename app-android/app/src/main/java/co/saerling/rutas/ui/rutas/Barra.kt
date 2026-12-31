package co.saerling.rutas.ui.rutas

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import co.saerling.rutas.ui.*
import co.saerling.rutas.ui.mochy.ChromeShadow
import co.saerling.rutas.ui.mochy.pressBounce
import kotlinx.coroutines.launch

/** El cristal de la barra: recorte redondo, sombra suave y borde fino. */
@Composable
private fun Modifier.cristalBarra(): Modifier {
    val borde = LectorColors.GlassBorder
    return this
        .graphicsLayer {
            shadowElevation = ChromeShadow.radius.toPx(); shape = CircleShape; clip = true
            ambientShadowColor = ChromeShadow.color; spotShadowColor = ChromeShadow.color
        }
        .drawWithContent {
            drawContent()
            val g = 1.dp.toPx(); drawRoundRect(borde, Offset(g / 2, g / 2), Size(size.width - g, size.height - g), CornerRadius(size.height / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(g))
        }
}

/** Cuánto más ancha es la pestaña elegida (lleva su palabra) que las demás (solo ícono). */
private const val ANCHO_ELEGIDA = 3.1f
private val AltoPildora = 44.dp

/**
 * La barra de pestañas: 54 de alto; la elegida va rellena de tinta con su ícono y su nombre, las demás solo con su ícono.
 * La píldora se desliza de una a otra: el borde de adelante llega antes que el de atrás. Se lee todo al dibujar o al
 * medir, así que moverse no recompone nada.
 */
@Composable
fun BarraRutas(pestanas: List<Pestana>, elegida: Int, alElegir: (Pestana) -> Unit, modifier: Modifier = Modifier, dentro: Modifier = Modifier) {
    val total = pestanas.size - 1 + ANCHO_ELEGIDA
    val izq = remember { Animatable(elegida.coerceAtLeast(0) / total) }
    val der = remember { Animatable((elegida.coerceAtLeast(0) + ANCHO_ELEGIDA) / total) }
    LaunchedEffect(elegida) {
        if (elegida < 0) return@LaunchedEffect
        val a = elegida / total; val b = (elegida + ANCHO_ELEGIDA) / total
        if (Mov.reducido) { izq.snapTo(a); der.snapTo(b); return@LaunchedEffect }
        val derecha = a > izq.value
        val adelante = spring<Float>(dampingRatio = 0.82f, stiffness = 700f)
        val atras = spring<Float>(dampingRatio = 0.82f, stiffness = 380f)
        launch { izq.animateTo(a, if (derecha) atras else adelante) }
        der.animateTo(b, if (derecha) adelante else atras)
    }
    val tinta = LectorColors.Text; val papel = LectorColors.Bg
    Box(modifier.height(AltoBarra).cristalBarra().then(dentro)) {
        FondoCristal(CristalApp, Modifier.fillMaxSize())
        Row(
            Modifier.fillMaxSize().padding(horizontal = 5.dp).drawBehind {
                val h = AltoPildora.toPx()
                drawRoundRect(tinta, Offset(izq.value * size.width, (size.height - h) / 2), Size((der.value - izq.value).coerceAtLeast(0f) * size.width, h), CornerRadius(h / 2))
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            pestanas.forEachIndexed { i, p ->
                val sel = i == elegida
                val fuente = remember { MutableInteractionSource() }
                val ancho by animateFloatAsState(if (sel) ANCHO_ELEGIDA else 1f, spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow * 1.4f), label = "ancho")
                val palabra = animateFloatAsState(if (sel) 1f else 0f, tween(if (sel) 240 else 120), label = "palabra")
                Box(
                    Modifier.weight(ancho).fillMaxHeight().pressBounce(fuente, pressedScale = 0.9f)
                        .semantics(mergeDescendants = true) { contentDescription = p.label; role = Role.Tab; selected = sel }
                        .clickable(fuente, null) { Tacto.tic(); alElegir(p) },
                    Alignment.Center,
                ) {
                    val color = lerp(tinta, papel, palabra.value)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (sel) p.activo else p.apagado, null, tint = color, modifier = Modifier.size(22.dp))
                        AnimatedVisibility(sel, enter = fadeIn(tween(200, delayMillis = 60)) + androidx.compose.animation.expandHorizontally(tween(240)), exit = fadeOut(tween(90)) + androidx.compose.animation.shrinkHorizontally(tween(160))) {
                            Text(p.label, style = LectorType.Fila.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold), color = color, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 7.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Lo que se escribió en Buscar: sigue ahí si abres un resultado y vuelves. */
object Busqueda {
    var texto by mutableStateOf("")
    var abierta by mutableStateOf(false)
}

/**
 * Abajo de todo: las pestañas y la lupa. Al tocar la lupa, ella misma se estira hasta ser el campo de búsqueda y los
 * resultados salen encima, sin cambiar de pantalla; tocar fuera o «atrás» la devuelve a su sitio.
 */
@Composable
fun BoxScope.BarraConLupa(pestanas: List<Pestana>, elegida: Pestana, alElegir: (Pestana) -> Unit, abrir: (Capa) -> Unit, dentro: Modifier = Modifier) {
    val busca = Busqueda.abierta
    val abre = remember { Animatable(if (busca) 1f else 0f) }
    val foco = remember { FocusRequester() }
    val focos = LocalFocusManager.current
    LaunchedEffect(busca) {
        if (!busca) focos.clearFocus()
        else launch { runCatching { foco.requestFocus() } }
        if (Mov.reducido) abre.snapTo(if (busca) 1f else 0f) else abre.animateTo(if (busca) 1f else 0f, spring(dampingRatio = .88f, stiffness = if (busca) 320f else 420f, visibilityThreshold = .001f))
    }
    BackHandler(busca) { Busqueda.abierta = false }
    AnimatedVisibility(busca, Modifier.matchParentSize(), enter = fadeIn(tween(240)), exit = fadeOut(tween(200))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .3f)).pointerInput(Unit) { detectTapGestures { Busqueda.abierta = false } })
    }
    VeloAbajo(Modifier.align(Alignment.BottomCenter).entra(4), alto = 104.dp)
    Column(
        Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)).padding(horizontal = BordeFlotante).padding(bottom = BordeBarra).widthIn(max = 520.dp).entra(4),
    ) {
        AnimatedVisibility(
            busca, Modifier.weight(1f, fill = false),
            enter = fadeIn(tween(220)) + slideInVertically(tween(380, easing = EnfasisEasing)) { it / 12 } + scaleIn(tween(380, easing = EnfasisEasing), initialScale = .97f, transformOrigin = TransformOrigin(.9f, 1f)),
            exit = fadeOut(tween(160)) + slideOutVertically(tween(200)) { it / 14 } + scaleOut(tween(200), targetScale = .98f, transformOrigin = TransformOrigin(.9f, 1f)),
        ) {
            Box(Modifier.statusBarsPadding().padding(top = 8.dp, bottom = 10.dp).fillMaxWidth().heightIn(max = 560.dp).papel(28.dp)) {
                PanelBuscar(Modifier.padding(horizontal = 8.dp)) { Busqueda.abierta = false; abrir(it) }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(AltoBarra)) {
            val todo = maxWidth
            if (abre.value < 1f) BarraRutas(pestanas, pestanas.indexOf(elegida), alElegir, Modifier.width(todo - AltoBarra - 8.dp).graphicsLayer { alpha = (1f - abre.value * 2.2f).coerceIn(0f, 1f) }, dentro)
            Lupa({ abre.value }, foco, Modifier.align(Alignment.CenterEnd).width(lerp(AltoBarra.value, todo.value, abre.value.coerceIn(0f, 1f)).dp))
        }
    }
}

/** La lupa de tinta que se vuelve campo: [abre] va de 0 (esfera) a 1 (todo el ancho). */
@Composable
private fun Lupa(abre: () -> Float, foco: FocusRequester, modifier: Modifier) {
    val fuente = remember { MutableInteractionSource() }
    val f = abre().coerceIn(0f, 1f)
    val busca = Busqueda.abierta
    val color = lerp(LectorColors.Bg, LectorColors.Text, f)
    val fondo = lerp(LectorColors.Text, LectorColors.Card, f)
    val focos = LocalFocusManager.current
    Row(
        modifier.fillMaxHeight().then(if (busca) Modifier else Modifier.pressBounce(fuente, pressedScale = 0.92f)).cristalBarra().background(fondo)
            .then(if (busca) Modifier else Modifier.semantics { contentDescription = "Buscar"; role = Role.Button }.clickable(fuente, null) { Tacto.tic(); Busqueda.abierta = true })
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = color, modifier = Modifier.size(22.dp))
        if (busca || f > .3f) {
            BasicTextField(
                Busqueda.texto, { Busqueda.texto = it }, singleLine = true, enabled = busca,
                textStyle = LectorType.Fila.copy(color = LectorColors.Text, fontWeight = FontWeight.Normal), cursorBrush = SolidColor(LectorColors.Acento),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focos.clearFocus() }),
                modifier = Modifier.weight(1f).padding(start = 11.dp).focusRequester(foco).graphicsLayer { alpha = ((abre() - .4f) / .6f).coerceIn(0f, 1f) },
                decorationBox = { dentro ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (Busqueda.texto.isEmpty()) Text("Ruta, paradero o estación", style = LectorType.Fila.copy(fontWeight = FontWeight.Normal), color = LectorColors.Pista, maxLines = 1)
                        dentro()
                    }
                },
            )
            if (busca) Box(Modifier.offset(x = 10.dp).size(44.dp).semantics { role = Role.Button }.pressable { Tacto.tic(); if (Busqueda.texto.isNotEmpty()) Busqueda.texto = "" else Busqueda.abierta = false }, Alignment.Center) {
                Icon(Icons.Rounded.Close, if (Busqueda.texto.isNotEmpty()) "Borrar" else "Cerrar la búsqueda", tint = LectorColors.Muted, modifier = Modifier.size(20.dp))
            }
        }
    }
}
