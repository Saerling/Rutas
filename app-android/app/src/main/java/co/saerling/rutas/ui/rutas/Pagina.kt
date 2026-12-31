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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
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
import kotlinx.coroutines.flow.first

/** Medidas de lo que flota: 14 de los bordes, barra de 54 y esferas de 42 que se tocan en 48. */
val BordeFlotante = 14.dp
val AltoBarra = 54.dp
val BordeBarra = 18.dp
/** Dónde empieza lo que va encima de la barra de pestañas. */
val SobreBarra = AltoBarra + BordeBarra + 10.dp

/** Botón redondo de 42 (se toca en 48) con el ícono de 20. [sobreMapa]: de cristal, encima del mapa. */
@Composable
fun Esfera(icono: ImageVector, descripcion: String, onClick: () -> Unit, modifier: Modifier = Modifier, tinte: Color = LectorColors.Text, sobreMapa: Boolean = false) {
    Box(modifier.size(48.dp).semantics { role = Role.Button }.pressable(onClick), Alignment.Center) {
        Box(
            Modifier.size(42.dp).clip(CircleShape).background(if (sobreMapa) LectorColors.Glass else LectorColors.Card).border(1.dp, LectorColors.GlassBorder, CircleShape),
            Alignment.Center,
        ) { Icon(icono, descripcion, tint = tinte, modifier = Modifier.size(20.dp)) }
    }
}

/** El ícono con su luz, arriba a la izquierda de Cerca: ahí se guarda la portada al entrar, y tocarlo la vuelve a abrir. */
@Composable
fun IconoPortada(modifier: Modifier = Modifier) {
    DisposableEffect(Unit) { onDispose { PortadaRutas.icono = null } }
    Box(
        modifier.size(42.dp).onGloballyPositioned { c -> PortadaRutas.icono = c.boundsInRoot().takeIf { it.height > 0f && it.width > 0f } }
            .semantics { contentDescription = "Volver a la portada"; role = Role.Button }.pressable { Tacto.tic(); PortadaRutas.abrir(PortadaRutas.Motivo.SIGNO) },
        Alignment.Center,
    ) { LogoApp(Modifier.clearAndSetSemantics { }) }
}

/** El título de la página, al centro entre las esferas cuando la página se desliza. Con el mapa abierto, en su píldora de cristal. */
@Composable
fun TituloPlegado(titulo: String, visible: Boolean, modifier: Modifier = Modifier, enPildora: Boolean = false) {
    AnimatedVisibility(visible, modifier, enter = fadeIn(tween(200)), exit = fadeOut(tween(140))) {
        Box((if (enPildora) Modifier.clip(CircleShape).background(LectorColors.Glass).border(1.dp, LectorColors.GlassBorder, CircleShape).padding(horizontal = 18.dp) else Modifier).height(42.dp), Alignment.Center) {
            Text(titulo, style = LectorType.Fila.copy(fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = LectorColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Arriba, lo que se desliza se deshace en el fondo: no se monta con la hora ni la batería. */
@Composable
fun VeloEstado(visible: Boolean, modifier: Modifier = Modifier, extra: Dp = 14.dp) {
    val alfa = androidx.compose.animation.core.animateFloatAsState(if (visible) 1f else 0f, tween(180), label = "velo")
    val fondo = LectorColors.Bg
    Box(modifier.fillMaxWidth().graphicsLayer { alpha = alfa.value }.background(Brush.verticalGradient(0f to fondo, .72f to fondo.copy(alpha = .94f), 1f to fondo.copy(alpha = 0f))).statusBarsPadding().height(extra))
}

/** Abajo, el fondo sube tras lo que flota (la barra o los botones de la página). */
@Composable
fun VeloAbajo(modifier: Modifier = Modifier, alto: Dp = 100.dp) {
    val fondo = LectorColors.Bg
    Box(modifier.fillMaxWidth().background(Brush.verticalGradient(0f to fondo.copy(alpha = 0f), .74f to fondo.copy(alpha = .96f), 1f to fondo)).navigationBarsPadding().height(alto))
}

/** Los botones de una página, siempre a la mano abajo (en vez de una hoja que sube). */
@Composable
fun BoxScope.PieDePagina(contenido: @Composable RowScope.() -> Unit) {
    VeloAbajo(Modifier.align(Alignment.BottomCenter))
    Row(
        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = Margen).padding(bottom = 18.dp).widthIn(max = 520.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = contenido,
    )
}
/** Lo que ocupa [PieDePagina] al final de la lista. */
val FinPie = 104.dp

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
fun rememberEstadoPagina(): EstadoPagina {
    val grande = rememberSaveable { mutableStateOf(ModoPrueba.mapaAbierto) }
    val lista = rememberLazyListState()
    return remember(grande, lista) { EstadoPagina(grande, lista) }
}

private const val HUECO_MAPA = "hueco-mapa"
private val RadioMapa = 22.dp
/** El aire entre la tarjeta y su mapa. */
private val MarcoMapa = 6.dp

/**
 * Una página que se desliza, con su mapa en una tarjeta y, unido a él, lo más importante ([bajoMapa]). Tocar el mapa lo
 * hace crecer ahí mismo hasta llenar la pantalla (es el mismo mapa: conserva el lugar, el zoom y los buses) y la esfera
 * de cerrar o «atrás» lo devuelve a su sitio. Con la tarjeta fuera de pantalla el mapa se detiene.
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
    /** Lo que va unido al mapa, en su misma tarjeta. */
    bajoMapa: (@Composable ColumnScope.() -> Unit)? = null,
    altoMapa: Dp = 186.dp,
    /** Los botones de la página, fijos abajo. */
    pie: (@Composable RowScope.() -> Unit)? = null,
    /** Tarjeta sobre el mapa abierto (el bus que tocaste, la guía del viaje). */
    fijo: (@Composable () -> Unit)? = null,
    /** Controles sobre el mapa abierto: capas, buscar en esta zona. */
    sobreMapa: (@Composable ColumnScope.() -> Unit)? = null,
    /** Al pie del mapa abierto: lo que sigue a la mano. */
    pieMapa: (@Composable () -> Unit)? = null,
    finLista: Dp = 48.dp,
    /** Lo que tapa la barra de pestañas abajo (en Cerca). */
    margenAbajo: Dp = 0.dp,
) {
    val lista = estado.lista
    val grande = estado.mapaGrande
    val densidad = LocalDensity.current
    var pedido by remember { mutableIntStateOf(0) }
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
    val desplazado by remember(lista) { derivedStateOf { lista.firstVisibleItemIndex > 0 || lista.firstVisibleItemScrollOffset > 46 * densidad.density } }

    BoxWithConstraints(Modifier.fillMaxSize().then(if (onBack != null) Modifier.background(LectorColors.Bg) else Modifier)) {
        val anchoPx = constraints.maxWidth
        val altoPx = constraints.maxHeight
        val margenPx = with(densidad) { (Margen + MarcoMapa).roundToPx() }
        val marcoPx = with(densidad) { MarcoMapa.roundToPx() }
        val tarjetaPx = with(densidad) { altoMapa.roundToPx() }
        /** Dónde va el mapa dentro de la página; null si su tarjeta quedó fuera de pantalla. */
        val hueco = remember(lista) { derivedStateOf { lista.layoutInfo.visibleItemsInfo.firstOrNull { it.key == HUECO_MAPA }?.let { it.offset + marcoPx } } }
        val aLaVista = remember(lista, tarjetaPx) { derivedStateOf { abre.value > 0f || hueco.value?.let { it + tarjetaPx > 0 } == true || lista.layoutInfo.totalItemsCount == 0 } }
        val enTarjeta = remember { derivedStateOf { abre.value < 0.5f } }
        // Al abrir la app, el mapa se crea cuando la luz ya se encendió: así no le quita cuadros.
        var creado by remember { mutableStateOf(!PortadaRutas.llena || grande) }
        if (!creado) LaunchedEffect(Unit) { snapshotFlow { ArranqueRevelado.valor >= 1f }.first { it }; creado = true }
        val entorno = remember(altoPx, anchoPx, tarjetaPx) { EntornoMapa(aLaVista, enTarjeta, (altoPx - tarjetaPx) / 2, margenPx, chico) }

        // Sin el estirón del final de la lista: el mapa va por encima de ella y se separarían.
        CompositionLocalProvider(androidx.compose.foundation.LocalOverscrollConfiguration provides null) {
            LazyColumn(Modifier.fillMaxSize(), state = lista, contentPadding = PaddingValues(bottom = if (pie != null) FinPie + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else finLista)) {
                item("arriba") { Spacer(Modifier.statusBarsPadding().height(if (onBack != null) 58.dp else 10.dp)) }
                cabecera()
                item(HUECO_MAPA) {
                    Column(Modifier.entra(2).padding(horizontal = Margen).fillMaxWidth().papel(28.dp).padding(MarcoMapa)) {
                        Spacer(Modifier.height(altoMapa))
                        bajoMapa?.invoke(this)
                    }
                }
                contenido()
            }
        }

        Box(
            Modifier.entra(2).layout { medible, _ ->
                val f = abre.value.coerceIn(0f, 1f)
                val p = medible.measure(Constraints.fixed(lerp(anchoPx - margenPx * 2, anchoPx, f), lerp(tarjetaPx, altoPx, f)))
                layout(anchoPx, altoPx) { p.place(lerp(margenPx, 0, f), lerp(hueco.value ?: (-tarjetaPx * 2), 0, f)) }
            }.graphicsLayer {
                shape = RoundedCornerShape(RadioMapa.toPx() * (1f - abre.value.coerceIn(0f, 1f)))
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
                // El mapa entero es un botón; deslizar sobre él mueve la página, no el mapa.
                Box(
                    Modifier.matchParentSize().scrollable(lista, Orientation.Vertical, reverseDirection = true)
                        .semantics(mergeDescendants = true) { role = Role.Button }
                        .pressableCon(1f) { Tacto.tic(); estado.verMapa() },
                ) {
                    Row(
                        Modifier.align(Alignment.BottomStart).padding(10.dp).height(36.dp).clip(CircleShape).background(LectorColors.Glass)
                            .border(1.dp, LectorColors.GlassBorder, CircleShape).padding(start = 12.dp, end = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.OpenInFull, null, tint = LectorColors.Text, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Ver en el mapa", style = LectorType.Fila.copy(fontSize = 14.sp), color = LectorColors.Text)
                    }
                }
            }
        }

        // La barra sube tras el contenido de Cerca en RutasApp; en una página, su pie.
        if (pie != null) AnimatedVisibility(!grande, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(200)), exit = fadeOut(tween(120))) { Box(Modifier.fillMaxWidth()) { PieDePagina(pie) } }
        VeloEstado(!grande && (desplazado || onBack != null), extra = if (onBack != null) 62.dp else 12.dp)
        Column(Modifier.fillMaxWidth()) {
            if (onBack != null || grande) Row(Modifier.statusBarsPadding().padding(horizontal = Margen - 3.dp).padding(top = 4.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // En la página, volver; con el mapa abierto, cerrarlo. La esfera no cambia de sitio.
                if (grande) Esfera(Icons.Rounded.Close, "Cerrar el mapa", { Tacto.tic(); estado.mapaGrande = false }, sobreMapa = true)
                else if (onBack != null) Esfera(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", onBack)
                Box(Modifier.weight(1f).padding(horizontal = 8.dp), Alignment.Center) {
                    if (titulo != null) TituloPlegado(titulo, desplazado || grande, enPildora = grande)
                }
                if (acciones != null) acciones() else Spacer(Modifier.size(48.dp))
            }
            if (fijo != null && grande) Box(Modifier.padding(top = 8.dp)) { fijo() }
            AnimatedVisibility(grande && sobreMapa != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(120))) {
                Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) { sobreMapa?.invoke(this) }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp + margenAbajo).fillMaxWidth(), horizontalAlignment = Alignment.End) {
            if (Ubicacion.permiso) AnimatedVisibility(
                grande, Modifier.padding(end = Margen - 3.dp, bottom = 6.dp),
                enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.8f), exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.8f),
            ) { Esfera(Icons.Rounded.MyLocation, "Ir a mi ubicación", { Tacto.tic(); if (Ubicacion.actual != null) pedido++ else Avisos.mostrar("Todavía no sabemos dónde estás") }, sobreMapa = true) }
            if (pieMapa != null) AnimatedVisibility(grande, enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 3 }, exit = fadeOut(tween(120))) { pieMapa() }
        }
    }
}
