package co.saerling.rutas.ui.rutas

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import co.saerling.rutas.data.Ubicacion
import co.saerling.rutas.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Medidas de lo que flota (filosofía de diseño): separación de los bordes, esferas de 48 y barra de 52. */
val BordeFlotante = 12.dp
val AltoBarra = 52.dp
/** Dónde empieza lo que va encima de la barra de pestañas. */
val SobreBarra = AltoBarra + BordeFlotante * 2

/** Botón redondo de 48 que flota sobre la página o el mapa, con el ícono de 24. */
@Composable
fun Esfera(icono: ImageVector, descripcion: String, onClick: () -> Unit, modifier: Modifier = Modifier, tinte: Color = LectorColors.Text, sobreLuz: Boolean = false) {
    Box(
        modifier.size(48.dp).clip(CircleShape).background(if (sobreLuz) CristalLuz else LectorColors.Glass).border(1.dp, if (sobreLuz) BordeLuz else LectorColors.GlassBorder, CircleShape)
            .semantics { role = Role.Button }.pressable(onClick),
        Alignment.Center,
    ) { Icon(icono, descripcion, tint = if (sobreLuz) Color.White else tinte, modifier = Modifier.size(24.dp)) }
}

/** El cristal de lo que flota sobre la luz de la portada: blanco muy tenue con su borde. */
val CristalLuz = Color.White.copy(alpha = 0.15f)
val BordeLuz = Color.White.copy(alpha = 0.26f)

/** El signo, arriba a la izquierda de cada pestaña: sube a la portada. */
@Composable
fun SignoArriba(modifier: Modifier = Modifier) {
    Box(
        modifier.size(48.dp).semantics { contentDescription = "Volver a la portada"; role = Role.Button }.pressable { Tacto.tic(); PortadaRutas.pedido = PortadaRutas.Pedido.SUBIR },
        Alignment.Center,
    ) { LogoApp(Modifier.clearAndSetSemantics { }) }
}

/** El título de la página, plegado en una píldora de cristal mate entre las esferas cuando la página se desliza. */
@Composable
fun TituloPlegado(titulo: String, visible: Boolean, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible, modifier,
        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 3 }, exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { it / 3 },
    ) {
        Box(Modifier.height(48.dp).clip(CircleShape).background(LectorColors.Glass).border(1.dp, LectorColors.GlassBorder, CircleShape).padding(horizontal = 18.dp), Alignment.Center) {
            Text(titulo, style = LectorType.Serif.copy(fontSize = 19.sp, lineHeight = 23.sp), color = LectorColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Velo del color del fondo bajo la barra de estado: lo que se desliza no se monta con la hora ni la batería. */
@Composable
fun VeloEstado(visible: Boolean, modifier: Modifier = Modifier, extra: Dp = 14.dp) {
    val alfa = androidx.compose.animation.core.animateFloatAsState(if (visible) 1f else 0f, tween(180), label = "velo")
    val fondo = LectorColors.Bg
    Box(modifier.fillMaxWidth().graphicsLayer { alpha = alfa.value }.background(Brush.verticalGradient(listOf(fondo, fondo.copy(alpha = 0.9f), fondo.copy(alpha = 0f)))).statusBarsPadding().height(extra))
}

/**
 * Lo que el mapa sabe de la página que lo contiene: si se ve (fuera de pantalla su motor se detiene) y si está en su
 * tarjeta pequeña (ahí los buses se mueven a menos cuadros por segundo). [margenAltoPx]: lo que la tarjeta esconde
 * arriba y abajo del mapa, para que el encuadre quepa en ella.
 */
class EntornoMapa(val aLaVista: State<Boolean>, val enTarjeta: State<Boolean>, private val altoPx: Int, private val anchoPx: Int, val chico: State<Boolean>) {
    /** Cuando el mapa ya mide lo que la tarjeta ([chico]) no hay nada escondido. */
    val margenAltoPx get() = if (chico.value) 0 else altoPx
    val margenAnchoPx get() = if (chico.value) 0 else anchoPx
}
val LocalEntornoMapa = staticCompositionLocalOf<EntornoMapa?> { null }

/** El mapa de una página: en su tarjeta o abierto a pantalla completa. */
@Stable
class EstadoPagina(grande: MutableState<Boolean>, val lista: LazyListState) {
    var mapaGrande by grande
    fun verMapa() { mapaGrande = true }
}

@Composable
fun rememberEstadoPagina(conPortada: Boolean = false): EstadoPagina {
    val grande = rememberSaveable { mutableStateOf(ModoPrueba.mapaAbierto) }
    val lista = rememberLazyListState(if (conPortada && ModoPrueba.enPagina) 1 else 0, if (conPortada && ModoPrueba.enPagina) with(LocalDensity.current) { PasaBorde.roundToPx() } else 0)
    return remember(grande, lista) { EstadoPagina(grande, lista) }
}

private const val HUECO_MAPA = "hueco-mapa"
/** Lo que asoma de la página al pie de la portada, y cuánto de su degradado queda por encima del borde al bajar a ella. */
private val AsomaPagina = 40.dp
private val PasaBorde = 30.dp
private val DegradadoPagina = 118.dp
private val AltoTarjetaMapa = 232.dp
private val RadioTarjeta = 20.dp

/**
 * Una página que se desliza, con su mapa en una tarjeta. Tocar la tarjeta la hace crecer ahí mismo hasta llenar la
 * pantalla (es el mismo mapa: conserva el lugar, el zoom y los buses) y la esfera de cerrar o «atrás» la devuelve a su
 * sitio. Con la tarjeta fuera de pantalla el mapa se detiene.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MapaConPagina(
    titulo: String?,
    mapa: @Composable (pedido: Int) -> Unit,
    contenido: LazyListScope.() -> Unit,
    /** Lo que va antes de la tarjeta del mapa. */
    cabecera: LazyListScope.() -> Unit = {},
    estado: EstadoPagina = rememberEstadoPagina(),
    onBack: (() -> Unit)? = null,
    acciones: (@Composable RowScope.() -> Unit)? = null,
    /** Tarjeta sobre el mapa abierto (el bus que tocaste). */
    fijo: (@Composable () -> Unit)? = null,
    /** La tarjeta de [fijo] se queda arriba también en la página (la guía del viaje). */
    fijoSiempre: Boolean = false,
    /** Controles sobre el mapa abierto: capas, buscar en esta zona. */
    sobreMapa: (@Composable ColumnScope.() -> Unit)? = null,
    finLista: Dp = 48.dp,
    /** Lo que tapa la barra de pestañas abajo (en Cerca). */
    margenAbajo: Dp = 0.dp,
    /** La portada de Cerca: llena la pantalla y la página empieza justo debajo. */
    portada: DatoPortada? = null,
) {
    val lista = estado.lista
    /** Los elementos de la lista que van antes de la página. */
    val ini = if (portada != null) 1 else 0
    val grande = estado.mapaGrande
    val densidad = LocalDensity.current
    var pedido by remember { mutableIntStateOf(0) }
    var altoFijo by remember { mutableIntStateOf(0) }
    val abre = remember { Animatable(if (grande) 1f else 0f) }
    // Cerrado, el mapa se dibuja del tamaño de la tarjeta (la cuarta parte de los puntos); solo abierto llena la pantalla.
    val chico = remember { mutableStateOf(!grande) }
    LaunchedEffect(grande) {
        val a = if (grande) 1f else 0f
        if (grande) chico.value = false
        if (Mov.reducido) abre.snapTo(a) else abre.animateTo(a, spring(dampingRatio = 0.9f, stiffness = 360f, visibilityThreshold = 0.001f))
        if (!grande) chico.value = true
    }
    // Solo la página visible: la de Cerca sigue compuesta bajo las demás y no debe ganarles el «atrás».
    BackHandler(grande && (onBack != null || !TapaMapa.activa)) { estado.mapaGrande = false }
    val desplazado by remember(lista, ini) { derivedStateOf { val i = lista.firstVisibleItemIndex - ini; i > 1 || (i == 1 && lista.firstVisibleItemScrollOffset > 40) || (i == 0 && lista.firstVisibleItemScrollOffset > 160) } }

    BoxWithConstraints(Modifier.fillMaxSize().background(LectorColors.Bg)) {
        val anchoPx = constraints.maxWidth
        val altoPx = constraints.maxHeight
        val margenPx = with(densidad) { Margen.roundToPx() }
        val tarjetaPx = with(densidad) { AltoTarjetaMapa.roundToPx() }
        /** Dónde va la tarjeta del mapa dentro de la página; null si quedó fuera de pantalla. */
        val hueco = remember(lista) { derivedStateOf { lista.layoutInfo.visibleItemsInfo.firstOrNull { it.key == HUECO_MAPA }?.offset } }
        val calentando = remember { mutableStateOf(ini > 0) }
        val aLaVista = remember(lista) { derivedStateOf { abre.value > 0f || hueco.value != null || calentando.value || lista.layoutInfo.totalItemsCount == 0 } }
        val enTarjeta = remember { derivedStateOf { abre.value < 0.5f } }
        val altoPortadaPx = altoPx - with(densidad) { AsomaPagina.roundToPx() }
        /** Cuánto ha subido la página sobre la portada, de 0 a 1. */
        val avance = remember(lista, ini, altoPx) { derivedStateOf { if (ini == 0 || lista.firstVisibleItemIndex > 0) 1f else (lista.firstVisibleItemScrollOffset / (altoPx * .78f)).coerceIn(0f, 1f) } }
        // Con la portada delante, el mapa se crea cuando ya se encendió y se deja cargar un momento: al bajar ya está listo.
        var creado by remember { mutableStateOf(ini == 0 || grande) }
        if (ini > 0) LaunchedEffect(Unit) {
            if (!creado) { withTimeoutOrNull(1_600) { snapshotFlow { avance.value > .02f }.first { it } }; creado = true }
            delay(6_000); calentando.value = false
        }
        val entorno = remember(altoPx, anchoPx) { EntornoMapa(aLaVista, enTarjeta, (altoPx - tarjetaPx) / 2, margenPx, chico) }

        if (portada != null) {
            /** La luz llena la pantalla: la barra y los íconos del sistema van en blanco. */
            val sobreLuz by remember(avance) { derivedStateOf { avance.value < .86f } }
            val fijarLuz = sobreLuz && !grande && !TapaMapa.activa
            SideEffect { PortadaRutas.sobreLuz = fijarLuz; PortadaRutas.dato = portada.copy(alTocar = null) }
            DisposableEffect(Unit) { onDispose { PortadaRutas.sobreLuz = false } }
            val viva by remember(avance) { derivedStateOf { avance.value < .6f && !TapaMapa.activa } }
            // Con la página ya encima de toda la pantalla, la portada no se dibuja.
            val cubierta = remember(lista, densidad) { derivedStateOf { lista.firstVisibleItemIndex > 1 || (lista.firstVisibleItemIndex == 1 && lista.firstVisibleItemScrollOffset > with(densidad) { DegradadoPagina.toPx() }) } }
            Portada(portada, { avance.value }, viva && !grande, Modifier.graphicsLayer { alpha = if (cubierta.value) 0f else 1f }, abajo = SobreBarraFlota.alto)
            val fondo = LectorColors.Bg
            // Mientras se enciende no asoma nada: el primer cuadro es igual a la pantalla de inicio del sistema.
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (avance.value > 0f) 1f else ((ArranqueRevelado.valor - .55f) / .45f).coerceIn(0f, 1f) }.drawBehind {
                val y = when (lista.firstVisibleItemIndex) { 0 -> (altoPortadaPx - lista.firstVisibleItemScrollOffset).toFloat(); 1 -> -lista.firstVisibleItemScrollOffset.toFloat(); else -> -size.height }
                val d = DegradadoPagina.toPx()
                if (y + d > 0f) drawRect(Brush.verticalGradient(listOf(fondo.copy(alpha = 0f), fondo), y, y + d), Offset(0f, y), Size(size.width, d))
                val y1 = (y + d).coerceAtLeast(0f)
                if (y1 < size.height) drawRect(fondo, Offset(0f, y1), Size(size.width, size.height - y1))
            })
            Encaje(estado, altoPortadaPx, with(densidad) { PasaBorde.toPx() })
        }

        // Sin el estirón del final de la lista: la tarjeta del mapa va por encima de ella y se separarían.
        CompositionLocalProvider(androidx.compose.foundation.LocalOverscrollConfiguration provides null) {
            val alcance = rememberCoroutineScope()
            LazyColumn(Modifier.fillMaxSize(), state = lista, contentPadding = PaddingValues(bottom = finLista)) {
                if (portada != null) item("portada") {
                    val abajo = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    ToquesPortada(portada, with(densidad) { anchoPx.toDp() }, with(densidad) { altoPx.toDp() }, with(densidad) { altoPortadaPx.toDp() }, { avance.value },
                        { alcance.launch { lista.irAPagina(altoPortadaPx, with(densidad) { PasaBorde.toPx() }) } }, sobreBarra = margenAbajo + BordeFlotante + 4.dp + abajo - AsomaPagina, abajo = SobreBarraFlota.alto)
                }
                item("arriba") {
                    Column {
                        Spacer(Modifier.statusBarsPadding().height(if (portada != null) PasaBorde + 72.dp else if (onBack != null || acciones != null) 48.dp + 24.dp else 24.dp))
                        if (fijoSiempre) Spacer(Modifier.height(with(densidad) { altoFijo.toDp() }))
                    }
                }
                cabecera()
                item(HUECO_MAPA) { Spacer(Modifier.fillMaxWidth().height(AltoTarjetaMapa)) }
                contenido()
                // En pantallas muy altas (tableta) y con poco que mostrar, la página igual alcanza a tapar la portada.
                if (portada != null) item("relleno") { Spacer(Modifier.height((with(densidad) { altoPx.toDp() } - 900.dp).coerceAtLeast(0.dp))) }
            }
        }

        Box(
            Modifier.layout { medible, _ ->
                val f = abre.value.coerceIn(0f, 1f)
                val p = medible.measure(Constraints.fixed(lerp(anchoPx - margenPx * 2, anchoPx, f), lerp(tarjetaPx, altoPx, f)))
                layout(anchoPx, altoPx) { p.place(lerp(margenPx, 0, f), lerp(hueco.value ?: (-tarjetaPx * 2), 0, f)) }
            }.graphicsLayer {
                shape = RoundedCornerShape(RadioTarjeta.toPx() * (1f - abre.value.coerceIn(0f, 1f)))
                clip = true
            },
        ) {
            // El mapa cambia de tamaño una sola vez (al empezar a crecer y al terminar de cerrarse); durante la animación
            // la tarjeta es una ventana a su centro, así que no se rehace en cada cuadro.
            Box(Modifier.layout { medible, c ->
                val w = if (chico.value) anchoPx - margenPx * 2 else anchoPx; val h = if (chico.value) tarjetaPx else altoPx
                val p = medible.measure(Constraints.fixed(w, h))
                layout(c.maxWidth, c.maxHeight) { p.place((c.maxWidth - w) / 2, (c.maxHeight - h) / 2) }
            }) { if (creado || grande) CompositionLocalProvider(LocalEntornoMapa provides entorno) { mapa(pedido) } else Box(Modifier.fillMaxSize().background(LectorColors.CardHigh)) }
            if (!grande) {
                // La tarjeta entera es un botón; deslizar sobre ella mueve la página, no el mapa.
                Box(
                    Modifier.matchParentSize().border(1.dp, LectorColors.GlassBorder, RoundedCornerShape(RadioTarjeta))
                        .scrollable(lista, Orientation.Vertical, reverseDirection = true)
                        .semantics(mergeDescendants = true) { role = Role.Button }
                        .pressableCon(1f) { Tacto.tic(); estado.verMapa() },
                ) {
                    Row(
                        Modifier.align(Alignment.BottomStart).padding(12.dp).height(32.dp).clip(CircleShape).background(LectorColors.Glass)
                            .border(1.dp, LectorColors.GlassBorder, CircleShape).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.OpenInFull, null, tint = LectorColors.Text, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Ver en el mapa", style = LectorType.Label, color = LectorColors.Text)
                    }
                }
            }
        }

        val enPortada = portada != null && PortadaRutas.sobreLuz
        VeloEstado(desplazado && !grande, extra = if (onBack != null || acciones != null) 64.dp else 14.dp)
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.graphicsLayer { if (ini > 0) alpha = ((ArranqueRevelado.valor - .55f) / .45f).coerceIn(0f, 1f) }.statusBarsPadding().padding(horizontal = BordeFlotante).padding(top = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // En la página, volver; con el mapa abierto, cerrarlo. La esfera no cambia de sitio.
                if (grande) Esfera(Icons.Rounded.Close, "Cerrar el mapa", { Tacto.tic(); estado.mapaGrande = false })
                else if (onBack != null) Esfera(Icons.AutoMirrored.Rounded.ArrowBack, "Atrás", onBack)
                else if (portada != null) Box(Modifier.size(48.dp)) {
                    androidx.compose.animation.AnimatedVisibility(!enPortada, enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.6f), exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.6f)) { SignoArriba() }
                }
                Box(Modifier.weight(1f).padding(horizontal = 8.dp), Alignment.Center) {
                    if (titulo != null) TituloPlegado(titulo, desplazado || grande)
                }
                if (acciones != null) acciones() else if (grande || onBack != null) Spacer(Modifier.size(48.dp))
            }
            if (fijo != null && (grande || fijoSiempre)) Box(Modifier.padding(top = 10.dp).onSizeChanged { altoFijo = it.height }) { fijo() }
            AnimatedVisibility(grande && sobreMapa != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(120))) {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) { sobreMapa?.invoke(this) }
            }
        }
        if (Ubicacion.permiso) AnimatedVisibility(
            grande, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = BordeFlotante, bottom = BordeFlotante + margenAbajo),
            enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.8f), exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.8f),
        ) { Esfera(Icons.Rounded.MyLocation, "Ir a mi ubicación", { Tacto.tic(); if (Ubicacion.actual != null) pedido++ else Avisos.mostrar("Todavía no sabemos dónde estás") }) }
    }
}

/** Baja de la portada (o de un punto intermedio) al comienzo de la página. */
private suspend fun LazyListState.irAPagina(altoPortada: Int, pasa: Float) {
    if (firstVisibleItemIndex > 0) return animateScrollToItem(1, pasa.toInt())
    val falta = altoPortada + pasa - firstVisibleItemScrollOffset
    if (Mov.reducido) scrollToItem(1, pasa.toInt()) else animateScrollBy(falta, spring(dampingRatio = 1f, stiffness = 170f, visibilityThreshold = .5f))
}

/** Sube a la portada desde donde esté la lista. */
private suspend fun LazyListState.irAPortada() {
    // Desde muy abajo, primero salta cerca: recorrer toda la lista tardaría.
    if (firstVisibleItemIndex > 4) scrollToItem(3)
    if (Mov.reducido) scrollToItem(0) else animateScrollToItem(0)
}

/**
 * La portada y la página encajan: al soltar entre las dos, sigue hacia donde ibas (con un 15 % basta) y nunca se queda a
 * medias. También atiende lo que piden el signo de arriba y la pestaña Cerca.
 */
@Composable
private fun Encaje(estado: EstadoPagina, altoPortada: Int, pasa: Float) {
    val lista = estado.lista
    LaunchedEffect(lista, altoPortada) {
        var enPortada = lista.firstVisibleItemIndex == 0 && lista.firstVisibleItemScrollOffset < altoPortada / 2
        snapshotFlow { lista.isScrollInProgress }.collect { mueve ->
            if (mueve) return@collect
            try {
                val i = lista.firstVisibleItemIndex; val o = lista.firstVisibleItemScrollOffset
                if (i == 0 && !lista.canScrollForward) enPortada = false
                else if (i == 0) {
                    val aPortada = if (enPortada) o < altoPortada * .15f else o < altoPortada * .85f
                    enPortada = aPortada
                    if (aPortada) { if (o > 0) { if (Mov.reducido) lista.scrollToItem(0) else lista.animateScrollToItem(0) } }
                    else lista.irAPagina(altoPortada, pasa)
                } else {
                    enPortada = false
                    if (i == 1 && o < pasa - 1f) lista.irAPagina(altoPortada, pasa)
                }
            } catch (e: CancellationException) {
                // Un dedo sobre la lista interrumpe el encaje, no a quien lo cuida.
                kotlin.coroutines.coroutineContext.ensureActive()
            }
        }
    }
    val pedido = PortadaRutas.pedido
    LaunchedEffect(pedido) {
        if (pedido == null) return@LaunchedEffect
        val enPortada = lista.firstVisibleItemIndex == 0 && lista.firstVisibleItemScrollOffset < altoPortada / 2
        // Con el mapa abierto, tocar Cerca lo cierra y deja la página donde estaba.
        if (estado.mapaGrande && pedido == PortadaRutas.Pedido.ALTERNAR) { estado.mapaGrande = false; PortadaRutas.pedido = null; return@LaunchedEffect }
        try { if (pedido == PortadaRutas.Pedido.ALTERNAR && enPortada) lista.irAPagina(altoPortada, pasa) else lista.irAPortada() } finally { if (PortadaRutas.pedido == pedido) PortadaRutas.pedido = null }
    }
}
