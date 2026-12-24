package co.saerling.rutas.ui.rutas

import kotlin.math.roundToInt
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.saerling.rutas.data.*
import co.saerling.rutas.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CancellationException
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.Stroke

/** Lo que se abre encima de las pestañas. */
sealed interface Capa {
    /** Con qué nombre se guarda lo que recuerda la página (texto: tiene que caber en el estado de Android). */
    val clave get() = "${this::class.simpleName}-${hashCode()}"
    data class Paradero(val id: String) : Capa
    data class Ruta(val id: String) : Capa
    data class Viaje(val it: Itinerary) : Capa
    data object Personalizacion : Capa
    data object BibliotecaFx : Capa
    data object Tarjeta : Capa
    data object Novedades : Capa
    data object Vias : Capa
    data object Modelo : Capa
    /** No es una página: pide ir a la pestaña Ir con el destino ya puesto. */
    data object IrA : Capa
}

@Composable
private fun BotonEstrella(guardado: Boolean, onClick: () -> Unit) =
    Esfera(if (guardado) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (guardado) "Quitar de guardados" else "Guardar", { Tacto.alternar(!guardado); onClick() },
        tinte = if (guardado) MaterialTheme.colorScheme.primary else LectorColors.Text)

/** Lo último que mostró cada página abierta hace poco. */
private val ultimosVistos = android.util.LruCache<String, Pair<Long, Any>>(6)

/** Pide datos cada [cadaMs] mientras la pantalla está abierta; [intento] reinicia (botón Reintentar). */
@Composable
private fun <T : Any> rememberSondeo(clave: String, intento: Int, cadaMs: Long, vale: Long = 5 * 60_000L, cargar: suspend () -> T): Pair<T?, Boolean> {
    // Empieza con lo último que se vio (al volver de otra página no se pierde el lugar); su edad se dice en pantalla.
    @Suppress("UNCHECKED_CAST")
    var dato by remember(clave) { mutableStateOf(ultimosVistos.get(clave)?.takeIf { System.currentTimeMillis() - it.first < vale }?.second as T?) }
    var error by remember(clave) { mutableStateOf(false) }
    LaunchedEffect(clave, intento) {
        error = false
        while (true) {
            co.saerling.rutas.data.Visible.esperar()
            runCatching { cargar() }.onSuccess { dato = it; error = false; ultimosVistos.put(clave, System.currentTimeMillis() to it) }.onFailure { if (it is CancellationException) throw it; if (dato == null) error = true }
            // Sin nada que mostrar se vuelve a probar pronto, aunque el sondeo normal sea de minutos.
            delay(if (dato == null) minOf(cadaMs, 15_000L) else cadaMs)
        }
    }
    return dato to error
}

// ───────────────────────────────────────── Paradero ─────────────────────────────────────────

@Composable
fun ParaderoScreen(id: String, abrir: (Capa) -> Unit, onBack: () -> Unit) {
    var intento by remember { mutableIntStateOf(0) }
    // Cada 15 s: los reportes de los buses llegan cada 15-20 s, más seguido no trae nada nuevo.
    val (recibido, error) = rememberSondeo("paradero:$id", intento, 15_000, vale = Long.MAX_VALUE) { Api.paradero(id) }
    // Los minutos al día: sin red siguen bajando y los que ya habrían pasado se van.
    val det = recibido?.let { d -> if (d.feed.minutos <= 0) d else d.copy(arrivals = d.arrivals.alDia(d.feed)) }
    // Rutas elegidas en el filtro; vacío es todas. Una ruta que deja de pasar se suelta sola (Paradero #512 y #407).
    var elegidas by remember { mutableStateOf(emptySet<String>()) }
    val codigosVivos = det?.arrivals?.map { it.code }?.toSet().orEmpty()
    val activas = elegidas.filter { it in codigosVivos }.toSet()
    fun muestra(codigo: String?) = activas.isEmpty() || codigo in activas
    var tocado by remember { mutableStateOf<String?>(null) }
    var siguiendo by remember { mutableStateOf(false) }
    val vienen = if (det?.feed?.enVivo == true) det.incoming.filter { muestra(it.code) } else emptyList()
    val bus = vienen.firstOrNull { it.id == tocado }
    LaunchedEffect(bus == null) { if (bus == null) siguiendo = false }
    val pagina = rememberEstadoPagina()
    MapaConPagina(
        titulo = det?.stop?.name,
        estado = pagina,
        onBack = onBack,
        fijo = bus?.let { b -> { TarjetaBus(b, siguiendo, { siguiendo = !siguiendo; Tacto.alternar(siguiendo) }, verRuta = det?.arrivals?.firstOrNull { it.code == b.code }?.routeId?.let { r -> { abrir(Capa.Ruta(r)) } }) { tocado = null } } },
        acciones = { det?.let { x -> BotonEstrella(Guardados.esParadero(x.stop.id)) { val g = Guardados.alternar(x.stop); Avisos.mostrar(if (g) "Paradero guardado" else "Quitado de guardados") } } },
        mapa = { pedido ->
            val s = det?.stop
            Mapa(
                Modifier.fillMaxSize(), centro = s?.let { it.lat to it.lon } ?: Ubicacion.BOGOTA, zoom = 16.0,
                puntos = listOfNotNull(s?.let { PuntoMapa(it.id, it.lat, it.lon, true, estacion = it.kind == "station") }),
                buses = vienen,
                yo = Ubicacion.actual, encuadrar = listOfNotNull(s?.let { it.lat to it.lon }),
                alTocarBus = { tocado = it; Tacto.tic() },
                resaltado = tocado,
                seguir = null, seguirId = if (siguiendo) bus?.id else null, alSoltar = { siguiendo = false },
                pedido = pedido, centrarEn = Ubicacion.actual,
            )
        },
        cabecera = {
            if (det != null) item("titulo") {
                Column(Modifier.padding(horizontal = Margen).padding(bottom = 16.dp)) {
                    Text((if (det.stop.kind == "station") "Estación TransMilenio" else "Paradero SITP").uppercase(), style = LectorType.Eyebrow, color = LectorColors.Acento)
                    Text(det.stop.name, style = LectorType.Display, color = LectorColors.Text, modifier = Modifier.padding(top = 4.dp).semantics { heading() })
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        val n = det.stop.routes.size
                        if (n > 0) Text("$n ${if (n == 1) "ruta para" else "rutas paran"} aquí", style = LectorType.Body, color = LectorColors.Muted)
                        if (det.stop.accessible) { Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.Accessible, null, tint = LectorColors.Muted, modifier = Modifier.size(16.dp)); Text(" Accesible", style = LectorType.Body, color = LectorColors.Muted) }
                    }
                }
            }
        },
        contenido = {
            when {
                error && det == null -> item("e") { Vacio("No pudimos cargar el paradero", "Revisa tu conexión.", "Reintentar") { intento++ } }
                det == null -> item("c") { CargandoFilas(5) }
                else -> {
                    val codigos = det.arrivals.map { it.code }.distinct()
                    if (codigos.size > 1) item("filtro") {
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Margen).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChipSel("Todas", activas.isEmpty()) { elegidas = emptySet() }
                            codigos.forEach { c ->
                                ChipSel(codigoVisible(c), c in activas) {
                                    val nuevas = if (c in activas) activas - c else activas + c
                                    // Elegirlas todas es lo mismo que no elegir ninguna: vuelve a «Todas».
                                    elegidas = if (nuevas.size == codigos.size) emptySet() else nuevas
                                }
                            }
                        }
                    }
                    val lista = det.arrivals.filter { muestra(it.code) }
                    val primero = lista.firstOrNull()
                    if (primero == null) item("nada") { if (det.feed.viejo) Vacio("Los datos ya vencieron", "Se actualizan apenas haya conexión.") else Vacio("Sin buses próximos", "Puede que ya no pasen rutas a esta hora.") }
                    else item("proximo") {
                        val viene = vienen.firstOrNull { b -> b.code == primero.code && !b.nextStop.isNullOrBlank() && b.nextStop != det.stop.name }
                        // A qué distancia viene y a qué velocidad, si su posición está en vivo.
                        val detalle = viene?.let { v ->
                            val m = metrosEntre(v.lat to v.lon, det.stop.lat to det.stop.lon)
                            "Viene " + listOfNotNull(if (m < 1000) "a ${(m / 10).roundToInt() * 10} m" else "a ${"%.1f".format(m / 1000).replace('.', ',')} km",
                                v.kmh?.takeIf { k -> k >= 1 }?.let { k -> "a ${k.roundToInt()} km/h" }).joinToString(" · ")
                        }
                        TarjetaProximo(
                            codigoVisible(primero.code, primero.name), primero.system, primero.name, primero.minutes, det.feed.enVivo && primero.basis != "scheduled",
                            puntualidad(primero, det.feed.enVivo), colorPuntualidad(primero, det.feed.enVivo), Modifier.padding(horizontal = Margen).padding(top = 12.dp), detalle = detalle,
                            accion = { Campana(primero, det.stop.id, det.stop.name) },
                            alTocar = { primero.routeId?.let { abrir(Capa.Ruta(it)) } },
                            // Por dónde viene ese bus: su próxima parada, la línea y tu paradero. Tocarla lo muestra en el mapa.
                            pie = if (viene == null) null else { { LineaViene(viene, primero, det.stop.name) { tocado = viene.id; siguiendo = true; Tacto.tic(); pagina.verMapa() } } },
                        )
                    }
                    // En vivo o no, se dice qué tan reciente es el dato: con mala señal, «en vivo» de hace cuatro minutos ya no lo es.
                    item("feed") { Frescura(det.feed) }
                    det.alerts.forEachIndexed { i, a -> item("al$i") { TarjetaAlerta(a) } }
                    if (lista.size > 1) item("luego") { Parte("Más tarde") }
                    if (lista.size > 1) item("despues") {
                        val siguientes = lista.drop(1).take(12)
                        Column(
                            Modifier.padding(horizontal = Margen)
                                .fillMaxWidth()
                                .clip(SuaveShape(20.dp))
                                .background(LectorColors.Card)
                                .border(1.dp, LectorColors.GlassBorder, SuaveShape(20.dp)),
                        ) {
                            siguientes.forEachIndexed { index, a ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .semantics(mergeDescendants = true) {}
                                        .resaltable { a.routeId?.let { abrir(Capa.Ruta(it)) } }
                                        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.widthIn(min = 56.dp)) { Insignia(codigoVisible(a.code, a.name), a.system) }
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(a.name, style = LectorType.Body, color = LectorColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        EstadoPunto(puntualidad(a, det.feed.enVivo), colorPuntualidad(a, det.feed.enVivo), Modifier.padding(top = 2.dp))
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Minutos(a, det.feed.enVivo)
                                    Campana(a, det.stop.id, det.stop.name)
                                }
                                if (index < siguientes.lastIndex) {
                                    Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(1.dp).background(LectorColors.GlassBorder))
                                }
                            }
                        }
                    }
                    item("rutas-t") { Parte("Rutas que paran aquí") }
                    itemsIndexed(det.stop.routes, key = { i, r -> "r$i-${r.id}" }) { _, r -> FilaRuta(r) { abrir(Capa.Ruta(r.id)) } }
                }
            }
        },
    )
}

/** Verde a tiempo o en vivo, ámbar tarde, gris según horario. */
@Composable
private fun colorPuntualidad(a: Arrival, feedVivo: Boolean): Color = when {
    !feedVivo || a.basis == "scheduled" -> LectorColors.Muted
    (a.delaySeconds ?: 0) > 90 -> LectorColors.Tarde
    else -> LectorColors.Bien
}

private fun puntualidad(a: Arrival, feedVivo: Boolean): String = when {
    // Si TransMilenio dejó de publicar, una llegada «predicha» ya no es en vivo: no se dice que lo sea.
    a.basis == "scheduled" -> "Según horario"
    !feedVivo -> "Último dato, sin conexión en vivo"
    a.delaySeconds == null -> "Estimado en vivo"
    a.delaySeconds > 90 -> "${a.delaySeconds / 60} min tarde"
    a.delaySeconds < -90 -> "${-a.delaySeconds / 60} min antes"
    else -> "A tiempo · en vivo"
}

/**
 * «Dónde viene tu bus»: una línea corta del color de la ruta con la parada por la que va a pasar, el bus en medio y tu
 * paradero al final. Tocarla resalta ese bus en el mapa.
 */
@Composable
private fun LineaViene(b: Bus, a: Arrival, aqui: String, alTocar: () -> Unit) {
    val color = colorSistema(a.system)
    Column(Modifier.padding(top = 14.dp).fillMaxWidth().clip(SuaveShape(12.dp)).border(1.dp, LectorColors.Linea, SuaveShape(12.dp))
        .resaltable(radio = 12.dp, margenX = 0.dp, onClick = alTocar).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row {
            Text("Dónde viene tu ${codigoVisible(a.code, a.name)}", style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.weight(1f))
            a.minutes?.let { m -> Text(if (m <= 0) "llegando" else "a $m min", style = LectorType.Label.copy(fontWeight = FontWeight.Medium), color = LectorColors.Muted) }
        }
        Box(Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 4.dp), Alignment.CenterStart) {
            Box(Modifier.fillMaxWidth().height(4.dp).clip(SuaveShape(2.dp)).background(LectorColors.linea(color)))
            Box(Modifier.size(12.dp).clip(CircleShape).background(LectorColors.Bg).border(2.dp, LectorColors.Text, CircleShape))
            Box(Modifier.align(Alignment.Center)) {
                val id = BusesEnMovimiento.SISTEMAS[a.system] ?: BusesEnMovimiento.SISTEMAS.getValue("other")
                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(id), null, Modifier.size(22.dp).rotate(90f))
            }
            Box(Modifier.align(Alignment.CenterEnd).size(14.dp).clip(CircleShape).background(LectorColors.Bg).border(2.5.dp, LectorColors.linea(color), CircleShape))
        }
        Row {
            Text(b.nextStop.orEmpty(), style = LectorType.Label, color = LectorColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(aqui, style = LectorType.Label.copy(fontWeight = FontWeight.Bold), color = LectorColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

@Composable
private fun TarjetaAlerta(a: Alert, destacada: Boolean = false) {
    Tarjeta(Modifier.padding(horizontal = Margen).padding(top = 8.dp), color = if (destacada) LectorColors.CardHigh else LectorColors.Card) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Warning, null, tint = LectorColors.Tarde, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(a.title.ifBlank { "Novedad del servicio" }, style = LectorType.Section, color = LectorColors.Text)
        }
        if (a.detail.isNotBlank()) Text(a.detail, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 6.dp))
        if (a.routes.isNotEmpty()) {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { a.routes.take(10).forEach { Insignia(codigoVisible(it), null) } }
        }
    }
}

// ───────────────────────────────────────── Ruta ─────────────────────────────────────────

@Composable
fun RutaScreen(id: String, abrir: (Capa) -> Unit, onBack: () -> Unit) {
    var intento by remember { mutableIntStateOf(0) }
    // La ruta completa (trazado, paradas y salidas: lo pesado) se trae una vez y se renueva cada 10 minutos; cada 15 s
    // solo lo que cambia (buses, avisos y si hay datos en vivo), que pesa una fracción.
    val (base, error) = rememberSondeo("ruta:$id", intento, 10 * 60_000, vale = Long.MAX_VALUE) { Api.ruta(id) }
    var vivo by remember(id) { mutableStateOf<co.saerling.rutas.data.RutaViva?>(null) }
    LaunchedEffect(id, base != null) {
        if (base == null) return@LaunchedEffect
        while (true) {
            delay(15_000)
            co.saerling.rutas.data.Visible.esperar()
            runCatching { Api.rutaViva(id) }.onSuccess { vivo = it }.onFailure { if (it is CancellationException) throw it }
        }
    }
    // Lo más reciente de las dos: al renovar la completa, sus buses pueden ser más nuevos que los de la última vuelta.
    val det = remember(base, vivo) { base?.let { b -> vivo?.takeIf { v -> v.feed.asOf >= b.feed.asOf || b.feed.live && !v.feed.live }?.let { v -> b.copy(feed = v.feed, buses = v.buses, alerts = v.alerts) } ?: b } }
    var sentido by rememberSaveable(id) { mutableIntStateOf(0) }
    var tocado by remember { mutableStateOf<String?>(null) }
    var siguiendo by remember { mutableStateOf(false) }
    LaunchedEffect(det?.route?.code) { det?.route?.code?.let { MisRutas.usar(it) } }
    val variante = det?.variants?.getOrNull(sentido)
    val paradas = variante?.stops ?: det?.stops.orEmpty()
    val trazo = variante?.path ?: det?.path.orEmpty()
    // Con varios sentidos, solo los buses que van hacia el elegido.
    val buses = if (det?.feed?.enVivo == true) det.buses.filter { b -> det.variants.size < 2 || b.toward == null || b.toward == variante?.toward || det.variants.none { v -> v.toward == b.toward } }.map { it.copy(code = det.route.code, system = det.route.system) } else emptyList()
    val bus = buses.firstOrNull { it.id == tocado }
    LaunchedEffect(bus == null) { if (bus == null) siguiendo = false }
    val pagina = rememberEstadoPagina()
    val tramosRuta = remember(trazo, det?.route?.system) { if (trazo.isEmpty()) emptyList() else listOf(TramoMapa(trazo, colorSistema(det?.route?.system))) }
    MapaConPagina(
        titulo = det?.let { d -> listOfNotNull(codigoVisible(d.route.code), variante?.toward ?: d.route.name.takeIf { it.isNotBlank() }).joinToString(" · ") },
        estado = pagina,
        onBack = onBack,
        acciones = { det?.let { x -> BotonEstrella(Guardados.esRuta(x.route.id)) { val g = Guardados.alternar(x.route); Avisos.mostrar(if (g) "Ruta guardada" else "Quitada de guardados") } } },
        fijo = bus?.let { b -> { TarjetaBus(b, siguiendo, { siguiendo = !siguiendo; Tacto.alternar(siguiendo) }) { tocado = null } } },
        mapa = { pedido ->
            val troncal = det?.route?.system == "troncal" || det?.route?.system == "dual"
            Mapa(
                Modifier.fillMaxSize(), centro = paradas.firstOrNull()?.let { it.lat to it.lon } ?: Ubicacion.BOGOTA, zoom = 12.0,
                puntos = paradas.map { PuntoMapa(it.id, it.lat, it.lon, estacion = troncal) },
                tramos = tramosRuta,
                buses = buses,
                yo = Ubicacion.actual,
                encuadrar = trazo.map { it[1] to it[0] }.let { p -> if (p.size > 2) listOf(p.first(), p[p.size / 4], p[p.size / 2], p[p.size * 3 / 4], p.last()) else p },
                alTocarPunto = { abrir(Capa.Paradero(it)) },
                alTocarBus = { tocado = it; Tacto.tic() },
                resaltado = tocado,
                seguir = null, seguirId = if (siguiendo) bus?.id else null, alSoltar = { siguiendo = false },
                pedido = pedido, centrarEn = Ubicacion.actual,
            )
        },
        cabecera = {
            if (det != null) item("t") {
                Column(Modifier.padding(horizontal = Margen).padding(bottom = 16.dp)) {
                    // La placa con el código, el nombre grande debajo y el sistema en gris.
                    Insignia(codigoVisible(det.route.code), det.route.system, grande = true)
                    Text(variante?.toward ?: det.route.name, style = LectorType.Hero.copy(fontSize = 30.sp, lineHeight = 34.sp), color = LectorColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp).semantics { heading() })
                    Text(listOfNotNull(sistemaLargo(det.route.system), det.route.name.takeIf { n -> variante != null && n.isNotBlank() && n != variante.toward }).joinToString(" · "),
                        style = LectorType.Body, color = LectorColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
        },
        contenido = {
            when {
                error && det == null -> item("e") { Vacio("No pudimos cargar la ruta", "Revisa tu conexión.", "Reintentar") { intento++ } }
                det == null -> item("c") { CargandoFilas(6) }
                else -> {
                    item("datos") {
                        Column(Modifier.padding(horizontal = Margen).padding(top = 12.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Baldosa("Primer bus", det.route.firstDeparture ?: "—", "", Modifier.weight(1f))
                                Baldosa("Último bus", det.route.lastDeparture ?: "—", "", Modifier.weight(1f))
                                Baldosa("En vía", if (det.feed.enVivo) "${buses.size}" else "—", "", Modifier.weight(1f))
                            }
                            // Dos sentidos: un selector partido; con más, etiquetas que se deslizan.
                            if (det.variants.size == 2) SelectorPartido(det.variants.map { v -> "Hacia ${v.toward}" }, sentido, Modifier.padding(top = 12.dp)) { i -> sentido = i; tocado = null }
                        }
                    }
                    item("feed") { Frescura(det.feed) }
                    if (det.variants.size > 2) item("sentidos") {
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Margen), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            det.variants.forEachIndexed { i, v -> ChipSel("Hacia ${v.toward}", sentido == i) { sentido = i; tocado = null } }
                        }
                    }
                    det.alerts.forEachIndexed { i, a -> item("al$i") { TarjetaAlerta(a) } }
                    val salidas = variante?.departures.orEmpty()
                    if (salidas.isNotEmpty()) {
                        item("sal-t") { Parte("Salidas de hoy", "Desde ${paradas.firstOrNull()?.name ?: "la primera parada"}") }
                        item("barras") { BarrasPorHora(salidas) }
                        item("sal") { Salidas(salidas) }
                    }
                    item("pt") { Parte("${paradas.size} paradas", "Toca una para ver sus buses") }
                    val color = colorSistema(det.route.system)
                    // Índice en la clave: las rutas circulares pasan dos veces por la misma parada.
                    itemsIndexed(paradas, key = { i, s -> "p$sentido-$i-${s.id}" }) { i, s ->
                        // Los buses que van llegando a esta parada se dibujan sobre la línea, justo antes de ella.
                        val llegando = buses.filter { b -> b.nextStop == s.name }
                        Column {
                            if (llegando.isNotEmpty()) FilaParada(
                                "${codigoVisible(det.route.code)} · ${if (llegando.size > 1) "${llegando.size} buses llegan" else "llega"} a ${s.name}", null, null, color,
                                if (i == 0) Riel.NADA else Riel.LLENO, Riel.LLENO, Nodo.BUS, det.route.system, apagada = true, alto = 30,
                                alTocar = { tocado = llegando.first().id; siguiendo = true; Tacto.tic(); pagina.verMapa() },
                            )
                            FilaParada(
                                s.name, null, null, color,
                                if (i == 0 && llegando.isEmpty()) Riel.NADA else Riel.LLENO, if (i == paradas.lastIndex) Riel.NADA else Riel.LLENO,
                                if (i == 0) Nodo.INICIO else if (i == paradas.lastIndex) Nodo.DESTINO else Nodo.PARADA, fuerte = i == 0 || i == paradas.lastIndex, alto = 48,
                                alTocar = { abrir(Capa.Paradero(s.id)) },
                            )
                        }
                    }
                }
            }
        },
    )
}

/** El sistema con su nombre completo, bajo el nombre de la ruta. */
private fun sistemaLargo(s: String?) = when (s) { "troncal", "dual" -> "TransMilenio"; "transmicable" -> "TransMiCable"; "alimentador" -> "Alimentador"; null, "other" -> "Ruta"; else -> "SITP ${nombreSistema(s).lowercase()}" }

/** Selector de dos opciones (filosofía de diseño): pista de 40 con la elegida de 32, rellena e invertida, que se desliza. */
@Composable
fun SelectorPartido(opciones: List<String>, elegida: Int, modifier: Modifier = Modifier, alElegir: (Int) -> Unit) {
    val pos by animateFloatAsState(elegida.toFloat(), if (Mov.reducido) tween(0) else spring(dampingRatio = 0.86f, stiffness = 520f), label = "selector")
    val relleno = LectorColors.Text
    val pista = LectorColors.CardHigh
    // 48 de alto para el dedo; el dibujo es la pista de 40 centrada.
    Row(modifier.fillMaxWidth().height(48.dp).drawWithContent {
        val aire = 4.dp.toPx(); val m = 4.dp.toPx(); val w = (size.width - m * 2) / opciones.size; val h = size.height - (m + aire) * 2
        drawRoundRect(pista, Offset(0f, aire), androidx.compose.ui.geometry.Size(size.width, size.height - aire * 2), androidx.compose.ui.geometry.CornerRadius(size.height / 2))
        drawRoundRect(relleno, Offset(m + w * pos, m + aire), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
        drawContent()
    }.padding(horizontal = 4.dp)) {
        opciones.forEachIndexed { i, t ->
            val sel = i == elegida
            val tinta by animateColorAsState(if (sel) LectorColors.Bg else LectorColors.Muted, tween(160), label = "tinta")
            Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).semantics { selected = sel; role = androidx.compose.ui.semantics.Role.Tab }.pressable { if (!sel) { Tacto.tic(); alElegir(i) } }.padding(horizontal = 12.dp), Alignment.Center) {
                Text(t, style = LectorType.Body.copy(fontWeight = FontWeight.Medium), color = tinta, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
/** Horas de salida en una cuadrícula; las que ya pasaron, apagadas, y la próxima resaltada. */
@Composable
private fun Salidas(horas: List<String>) {
    val ahora = java.time.LocalTime.now(java.time.ZoneId.of("America/Bogota")).let { it.hour * 60 + it.minute }
    fun min(h: String) = h.split(":").let { it[0].toInt() * 60 + it[1].toInt() }
    val proxima = horas.indexOfFirst { min(it) >= ahora }
    var todas by remember { mutableStateOf(false) }
    val desde = if (todas || proxima < 0) 0 else (proxima - 2).coerceAtLeast(0)
    val vista = horas.drop(desde).let { if (todas) it else it.take(16) }
    Column(Modifier.padding(horizontal = Margen)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            vista.forEachIndexed { k, h ->
                val i = desde + k
                val pasada = proxima >= 0 && i < proxima || proxima < 0
                Text(
                    h, style = LectorType.Label.copy(fontWeight = if (i == proxima) FontWeight.Bold else FontWeight.Normal),
                    color = if (i == proxima) rellenoActivo().second else if (pasada) LectorColors.Muted else LectorColors.Text,
                    modifier = Modifier.clip(SuaveShape(10.dp)).background(if (i == proxima) rellenoActivo().first else LectorColors.Card).padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
        if (horas.size > 16) Text(
            if (todas) "Ver menos" else "Ver todas (${horas.size})", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Acento,
            modifier = Modifier.padding(top = 8.dp).clip(SuaveShape(10.dp)).pressable { todas = !todas }.padding(vertical = 6.dp),
        )
    }
}

/** El bus que tocaste en el mapa: su ruta, hacia dónde va, su próxima parada, a qué velocidad va y el botón para seguirlo. */
@Composable
fun TarjetaBus(b: Bus, siguiendo: Boolean, alSeguir: () -> Unit, verRuta: (() -> Unit)? = null, cerrar: () -> Unit) {
    val color = colorSistema(b.system)
    val ctx = LocalContext.current
    val icono = remember(b.system) { IconosMapa.busArriba(ctx, android.graphics.Color.argb(255, (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt()), b.system == "troncal" || b.system == "dual").asImageBitmap() }
    Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp).fillMaxWidth().border(1.dp, LectorColors.GlassBorder, SuaveShape(20.dp)).clip(SuaveShape(20.dp)).background(LectorColors.Glass).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(SuaveShape(14.dp)).background(color.copy(alpha = 0.14f)), Alignment.Center) {
                androidx.compose.foundation.Image(icono, null, Modifier.size(18.dp, 38.dp).graphicsLayer { rotationZ = 35f })
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    b.code?.let { Insignia(codigoVisible(it, b.toward), b.system) ; Spacer(Modifier.width(8.dp)) }
                    Text(b.toward?.let { "hacia $it" } ?: "En vía", style = LectorType.Section, color = LectorColors.Text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                Text(listOfNotNull(b.nextStop?.let { "Próxima: $it" }, b.kmh?.let { "${it.toInt()} km/h" }, b.plate).joinToString(" · "), style = LectorType.Label, color = LectorColors.Muted, maxLines = 2, modifier = Modifier.padding(top = 3.dp))
            }
            Box(Modifier.size(48.dp).clip(CircleShape).pressable(cerrar), Alignment.Center) { Icon(Icons.Rounded.Close, "Cerrar", tint = LectorColors.Muted) }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.heightIn(min = 48.dp).clip(CircleShape).background(if (siguiendo) rellenoActivo().first else LectorColors.PillFill).pressable(alSeguir).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CenterFocusStrong, null, tint = if (siguiendo) rellenoActivo().second else LectorColors.Text, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (siguiendo) "Siguiendo" else "Seguir en el mapa", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = if (siguiendo) rellenoActivo().second else LectorColors.Text)
            }
            if (verRuta != null) Row(Modifier.heightIn(min = 48.dp).clip(CircleShape).background(LectorColors.PillFill).pressable(verRuta).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Route, null, tint = LectorColors.Text, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Ver ruta", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Text)
            }
        }
    }
}

// ───────────────────────────────────────── Viaje ─────────────────────────────────────────

/**
 * [alVerOtras]: «Ver próximas salidas» cuando el bus que tocaba ya salió (vuelve a planear al mismo destino); sin él,
 * vuelve atrás a la lista de opciones.
 */
@Composable
fun ViajeScreen(it: Itinerary, onBack: () -> Unit, alVerOtras: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val guiando = GuiaViaje.guiando(it)
    val guia = if (guiando) GuiaViaje.guia else Guia.Esperando
    val vista = LocalView.current
    // Pantalla encendida solo cuando falta poco (bajarte pronto o a menos de 100 m del transbordo o el destino); el resto
    // del viaje se apaga como siempre y la notificación sigue guiando.
    val despierta = guiando && when (guia) {
        is Guia.EnBus -> guia.bajarYa || guia.faltan <= 2
        is Guia.Caminando -> guia.metros < 100
        else -> false
    }
    DisposableEffect(despierta) { vista.keepScreenOn = despierta; onDispose { vista.keepScreenOn = false } }
    val confeti = co.saerling.rutas.fx.rememberConfeti()
    LaunchedEffect(guia) { if (guia is Guia.Llegaste && co.saerling.rutas.fx.Fx.on("confetti")) { Tacto.alternar(true); confeti.disparar() } }
    LaunchedEffect(Unit) { Ubicacion.empezar(ctx) }
    val permisos = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        if (Ubicacion.tienePermiso(ctx)) { GuiaViaje.empezar(ctx, it); Avisos.mostrar("Te avisamos cuando debas bajarte, aunque bloquees el celular.") }
        else Avisos.mostrar("Sin tu ubicación no podemos avisarte cuándo bajarte")
    }
    fun empezar() {
        Tacto.alternar(true)
        val pedir = buildList {
            if (!Ubicacion.tienePermiso(ctx)) { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION) }
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        it.legs.filter { l -> l.mode == "transit" }.forEach { l -> MisRutas.usar(codigoVisible(l.code, l.headsign), 3) }
        if (pedir.isEmpty()) { GuiaViaje.empezar(ctx, it); Avisos.mostrar("Te avisamos cuando debas bajarte, aunque bloquees el celular.") }
        else permisos.launch(pedir.toTypedArray())
    }
    // El bus que vas a tomar (o en el que vas), en vivo: los de esa ruta cerca de donde lo tomas o de donde estás.
    val tramoBus = (guia as? Guia.EnBus)?.let { g -> it.legs.getOrNull(g.tramo) }
        ?: (guia as? Guia.EnParada)?.let { g -> it.legs.getOrNull(g.tramo) }
        ?: (guia as? Guia.Caminando)?.let { g -> it.legs.drop(g.tramo).firstOrNull { l -> l.mode == "transit" } }
        ?: it.legs.firstOrNull { l -> l.mode == "transit" }
    // Los buses en vivo de TODOS los tramos en bus del viaje (alimentador, troncal, zonal…), no solo del próximo:
    // cada tramo se busca cerca de donde se toma (o de donde vas, si ya vas en él) y se filtra por su ruta.
    var porTramo by remember { mutableStateOf<Map<Int, List<Bus>>>(emptyMap()) }
    val exitoTramo = remember { java.util.concurrent.ConcurrentHashMap<Int, Long>() }
    LaunchedEffect(it.id) {
        val tramosBus = it.legs.withIndex().filter { (_, l) -> l.mode == "transit" }
        while (true) {
            co.saerling.rutas.data.Visible.esperar()
            val antes = porTramo
            // Solo los dos próximos tramos en bus (los que ya hiciste o vienen mucho después no cambian lo que haces),
            // en un radio corto y con los buses más cercanos: menos datos, menos JSON y menos buses animándose.
            val g0 = GuiaViaje.guia
            // Al llegar ya no hace falta ver buses: se deja de consultar.
            if (g0 is Guia.Llegaste && GuiaViaje.guiando(it)) { delay(20_000); continue }
            val desde = if (GuiaViaje.guiando(it)) g0.tramoActual ?: 0 else 0
            val tramos = tramosBus.filter { (i, _) -> i >= desde }.take(2)
            // En paralelo, y el servidor filtra por ruta ANTES de cortar a los 200 más cercanos (si no, las troncales
            // quedaban fuera entre tantos zonales). Si una consulta falla, se quedan los buses que ya había.
            val nuevo = kotlinx.coroutines.coroutineScope {
                tramos.map { (i, l) ->
                    async {
                        val mios = MisRutas.fichas(codigoVisible(l.code, l.headsign)) + MisRutas.fichas(l.code.orEmpty())
                        val g = GuiaViaje.guia
                        val centro = if (g is Guia.EnBus && g.tramo == i) Ubicacion.actual ?: (l.from.lat to l.from.lon) else l.from.lat to l.from.lon
                        // El tramo donde subes mira más lejos (un bus a 3-4 km son 8-10 min); los demás, cerca.
                        val radio = if (i == tramos.first().index) 4000 else if (l.system == "troncal" || l.system == "dual") 3500 else 2500
                        i to (runCatching { Api.vehiculos(centro.first, centro.second, radio, listOf(codigoVisible(l.code, l.headsign))) }.getOrNull()
                            ?.let { r -> if (!r.feed.enVivo) emptyList<Bus>() else r.buses.filter { b -> MisRutas.fichas(b.code.orEmpty()).any { f -> f in mios } }
                                // Primero los que vienen hacia tu parada (no los que ya pasaron o van al otro lado).
                                .sortedWith(compareBy<Bus>({ b -> busQueViene(l, listOf(b))?.second ?: Int.MAX_VALUE }, { b -> metrosEntre(centro, b.lat to b.lon) })).take(8).also { exitoTramo[i] = System.currentTimeMillis() } }
                            // Sin red se quedan los que había, pero no más de tres minutos: después ya no están ahí.
                            ?: antes[i].orEmpty().takeIf { System.currentTimeMillis() - (exitoTramo[i] ?: 0L) < 180_000 }.orEmpty())
                    }
                }.awaitAll().toMap()
            }
            porTramo = nuevo
            delay(20_000)
        }
    }
    val busesViaje = remember(porTramo) { porTramo.values.flatten().distinctBy { b -> b.id } }
    // Las líneas por donde se mueven los buses: fijas en todo el viaje (las del dibujo cambian con tu GPS en la guía).
    val lineasViaje = remember(it.id) { it.legs.filter { l -> l.mode == "transit" && l.path.size > 1 }.map { l -> l.path } }
    val busesTramo = tramoBus?.let { t -> porTramo[it.legs.indexOf(t)] }.orEmpty()
    var tocadoViaje by remember { mutableStateOf<String?>(null) }
    val enTablero = guiando && (guia is Guia.EnBus || guia is Guia.EnParada) && guia.tramoActual?.let { t -> it.legs.getOrNull(t)?.mode == "transit" } == true
    Box {
        MapaConPagina(
            titulo = "${duracion(it.minutes)} · ${hora(it.start)} a ${hora(it.end)}",
            onBack = onBack,
            // Mientras viajas, la guía queda fija arriba, como en Moovit.
            fijoSiempre = guiando,
            mapa = { pedido ->
                val yo = Ubicacion.actual
                Mapa(
                    Modifier.fillMaxSize(), buses = busesViaje, lineasBuses = lineasViaje, ahorro = true, alTocarBus = { b -> tocadoViaje = if (tocadoViaje == b) null else b; Tacto.tic() }, resaltado = tocadoViaje,
                    centro = it.legs.first().from.let { s -> s.lat to s.lon }, zoom = 13.0,
                    puntos = puntosViaje(it, guiando, guia),
                    tramos = if (guiando) remember(it.id, guia.tramoActual, guia is Guia.Llegaste, yo?.let { p -> (p.first * 5000).toInt() to (p.second * 5000).toInt() }) { tramosGuiados(it, guia, yo) } else it.legs.map { l -> TramoMapa(l.path, if (l.mode == "transit") colorSistema(l.system) else LectorColors.APieEnMapa, discontinuo = l.mode != "transit") },
                    yo = yo, encuadrar = it.legs.flatMap { l -> listOf(l.from.lat to l.from.lon, l.to.lat to l.to.lon) },
                    pedido = pedido, centrarEn = yo,
                )
            },
            fijo = {
                if (guiando) TarjetaGuia(it, guia) { Tacto.alternar(false); GuiaViaje.terminar(ctx) }
                // Al tocar un bus: qué bus es, a dónde va, cuánto le falta a tu parada y qué tan reciente es el dato.
                else busesViaje.firstOrNull { b -> b.id == tocadoViaje }?.let { tocado -> TarjetaBusViaje(tocado, it, porTramo, Modifier) { tocadoViaje = null } }
            },
            cabecera = {
                if (!enTablero) item("resumen") { Column(Modifier.padding(horizontal = Margen).padding(bottom = 16.dp)) { ResumenViaje(it, busesTramo.isNotEmpty()) } }
            },
            contenido = {
                // Mientras vas en un bus (o lo esperas), arriba va el tablero parada a parada, como en Moovit.
                if (enTablero) item("tablero") { Box(Modifier.padding(top = 16.dp)) { TableroBus(it, guia) } }
                item("t") {
                    Column(Modifier.padding(horizontal = Margen).padding(top = 8.dp)) {
                        if (!enTablero && busesTramo.isNotEmpty() && tramoBus != null) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            PuntoVivo(7.dp); Spacer(Modifier.width(6.dp))
                            Text("${busesTramo.size} bus${if (busesTramo.size > 1) "es" else ""} ${codigoVisible(tramoBus.code, tramoBus.headsign)} en vía cerca · míralos en el mapa", style = LectorType.Label, color = LectorColors.Text)
                        }
                        if (!enTablero && busesTramo.isEmpty() && tramoBus != null && porTramo.isNotEmpty()) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Schedule, null, tint = LectorColors.Muted, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(6.dp))
                            Text("No vemos el ${codigoVisible(tramoBus.code, tramoBus.headsign)} en vivo cerca · sale ${hora(tramoBus.start)} según horario", style = LectorType.Label, color = LectorColors.Muted)
                        }
                        ProximoBus(it, guia, porTramo, alVerOtras ?: onBack)
                        Spacer(Modifier.height(16.dp))
                        when {
                            !guiando -> BotonExpresivo("Empezar viaje", Icons.Rounded.Navigation, { empezar() }, Modifier.fillMaxWidth(), estilo = EstiloBoton.RELLENO, alto = 54.dp)
                            // Llegaste: se queda a la vista hasta que toques «Listo» (ahí termina el viaje y se limpia todo).
                            guia is Guia.Llegaste -> LlegasteBloque(it.legs.last().to.name) { Tacto.alternar(true); GuiaViaje.terminar(ctx); onBack() }
                            else -> BotonExpresivo("Terminar viaje", Icons.Rounded.Stop, { GuiaViaje.terminar(ctx) }, Modifier.fillMaxWidth(), estilo = EstiloBoton.TONAL, alto = 54.dp)
                        }
                        val salida = runCatching { java.time.OffsetDateTime.parse(it.start).toInstant().toEpochMilli() }.getOrNull()
                        if (!guiando && salida != null && salida - System.currentTimeMillis() > 6 * 60_000) {
                            Spacer(Modifier.height(10.dp))
                            val puesto = Recordatorio.programados[it.id]
                            BotonExpresivo(if (puesto != null) "Aviso a las ${hora(java.time.Instant.ofEpochMilli(puesto.second).atOffset(java.time.ZoneOffset.ofHours(-5)).toString())} · quitar" else "Avísame 5 min antes de salir",
                                if (puesto != null) Icons.Rounded.AlarmOff else Icons.Rounded.Alarm, {
                                if (puesto != null) { Recordatorio.quitar(ctx, it.id); Tacto.alternar(false); Avisos.mostrar("Aviso quitado") }
                                else {
                                    val primero = it.legs.firstOrNull { l -> l.mode == "transit" }
                                    val cuando = Recordatorio.programar(ctx, salida, "Sal ahora para alcanzar el ${codigoVisible(primero?.code, primero?.headsign)}", it.id)
                                    Tacto.alternar(cuando != null)
                                    Avisos.mostrar(if (cuando != null) "Te avisamos a las ${hora(java.time.Instant.ofEpochMilli(cuando).atOffset(java.time.ZoneOffset.ofHours(-5)).toString())}" else "Ya casi sale: mejor empieza el viaje")
                                }
                            }, Modifier.fillMaxWidth(), estilo = EstiloBoton.TONAL)
                        }
                    }
                }
                item("pasos") { Parte("Tu camino") }
                val horasPasos = if (!guiando) emptyList() else {
                    var previa = 0L
                    it.legs.indices.map { i ->
                        val plan = runCatching { java.time.OffsetDateTime.parse(it.legs[i].start).toInstant().toEpochMilli() }.getOrNull() ?: previa
                        val h = maxOf(GuiaViaje.inicioDe(it, i) ?: plan, previa)
                        previa = h; h
                    }
                }
                items(it.legs.size, key = { i -> "paso$i" }) { i ->
                    val actual = guiando && guia.tramoActual == i
                    // A pie entre dos buses = transbordo: se muestra como tal (Transit, Citymapper).
                    val transbordo = it.legs[i].mode != "transit" && it.legs.getOrNull(i - 1)?.mode == "transit" && it.legs.getOrNull(i + 1)?.mode == "transit"
                    // Los tramos ya empezados muestran la hora real en que los empezaste; los que vienen, la del plan
                    // pero nunca antes que la del paso anterior (si vas tarde, la lista no queda desordenada).
                    val real = if (guiando) horasPasos.getOrNull(i)?.let(::horaMs) else null
                    PasoViaje(it.legs[i], if (actual) guia else null, hecho = guiando && ((guia.tramoActual ?: -1) > i || guia is Guia.Llegaste), Modifier.revelar("paso" + it.id + i, i * 40), transbordo, real)
                }
                item("fin") {
                    Row(Modifier.padding(start = Margen - 4.dp, end = Margen, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Mientras viajas, la llegada estimada (con tu avance y el modelo); si no, la del plan.
                        var relojFin by remember { mutableLongStateOf(System.currentTimeMillis()) }
                        if (guiando) LaunchedEffect(Unit) { while (true) { delay(30_000); relojFin = System.currentTimeMillis() } }
                        val etasFin = GuiaViaje.etaParadas
                        val fin = remember(guiando, guia, etasFin, relojFin) { if (guiando) GuiaViaje.llegadaEstimada(it, relojFin)?.let(::horaMs) ?: hora(it.end) else hora(it.end) }
                        Box(Modifier.width(48.dp), Alignment.CenterEnd) { Text(fin, style = LectorType.Label.copy(fontWeight = FontWeight.Medium), color = LectorColors.Muted) }
                        Box(Modifier.width(44.dp), Alignment.Center) {
                            Box(Modifier.size(32.dp).clip(CircleShape).background(LectorColors.Text), Alignment.Center) { Icon(Icons.Rounded.Flag, null, tint = LectorColors.Bg, modifier = Modifier.size(17.dp)) }
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Llegas a ${it.legs.last().to.name}", style = LectorType.Section.copy(fontWeight = FontWeight.Bold), color = LectorColors.Text)
                    }
                }
            },
        )
        co.saerling.rutas.fx.Confeti(confeti, Modifier.matchParentSize())
    }
}

/** «Llegaste a {destino}» con el botón principal «Listo», que termina el viaje. */
@Composable
private fun LlegasteBloque(destino: String, listo: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(SuaveShape(20.dp)).background(LectorColors.CardHigh).border(1.dp, LectorColors.GlassBorder, SuaveShape(20.dp))
            .padding(16.dp).semantics(mergeDescendants = true) {},
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(LectorColors.Text), Alignment.Center) {
                Icon(Icons.Rounded.Flag, null, tint = LectorColors.Bg, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Llegaste a $destino", style = LectorType.Section.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp), color = LectorColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Buen viaje. Toca «Listo» para cerrar la guía.", style = LectorType.Label, color = LectorColors.Muted)
            }
        }
        Spacer(Modifier.height(14.dp))
        BotonExpresivo("Listo", Icons.Rounded.Check, listo, Modifier.fillMaxWidth(), estilo = EstiloBoton.RELLENO, alto = 54.dp)
    }
}

@Composable
private fun TarjetaGuia(it: Itinerary, guia: Guia, terminar: () -> Unit) {
    val (titulo, detalle) = GuiaViaje.texto(it, guia)
    val urgente = guia is Guia.EnBus && guia.bajarYa
    val tramoActual = guia.tramoActual?.let { t -> it.legs.getOrNull(t) }
    val tramo = tramoActual?.takeIf { l -> l.mode == "transit" }
    // Cuando toca bajarse, la tarjeta se pinta del color de la ruta (rojo troncal, azul zonal…) con letra blanca.
    // Antes usaba el «primary» del tema, que en oscuro es casi blanco: por eso la tarjeta se volvía blanca de golpe.
    val acento = tramo?.let { l -> colorSistema(l.system) } ?: Color(0xFFE53935)
    val tinta = if (urgente) Color.White else LectorColors.Text
    val suave = if (urgente) Color.White.copy(alpha = 0.85f) else LectorColors.Muted
    val fondo by animateColorAsState(if (urgente) acento else LectorColors.Glass, tween(350), label = "guia")
    // Se puede encoger a una sola línea para ver más mapa (tocándola o con la flecha).
    var compacta by rememberSaveable { mutableStateOf(false) }
    val forma = SuaveShape(20.dp)
    // El pulso del borde solo existe cuando urge bajarse, y su valor se lee al DIBUJAR el borde: la tarjeta no se
    // recompone en cada cuadro de la animación.
    val pulso: State<Float>? = if (urgente && !Mov.reducido)
        rememberInfiniteTransition(label = "pulso").animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "brillo")
    else null
    // Los minutos que faltan para llegar al final de este tramo (o del viaje), con un reloj que avanza solo.
    // En el bus, hasta la hora estimada de bajada (avance y modelo); a pie o esperando, hasta el fin del tramo del plan.
    var ahora by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); ahora = System.currentTimeMillis() } }
    val etas = GuiaViaje.etaParadas
    val finMs = remember(guia, etas, ahora, it.id) {
        when (guia) {
            Guia.Llegaste -> null
            is Guia.EnBus -> GuiaViaje.horaParada(it, guia.tramo, it.legs[guia.tramo].paradas().lastIndex, ahora)
            is Guia.EnParada, is Guia.Caminando -> (tramoActual?.end ?: it.end).let { f -> runCatching { java.time.OffsetDateTime.parse(f).toInstant().toEpochMilli() }.getOrNull() }
            else -> GuiaViaje.llegadaEstimada(it, ahora)
        }
    }
    val minutos = finMs?.let { f -> ((f - ahora) / 60_000).toInt().coerceAtLeast(0) }
    Column(
        Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp).fillMaxWidth()
            .then(
                if (pulso != null) Modifier.drawWithContent {
                    drawContent()
                    val w = 2.dp.toPx()
                    val a = 0.25f + 0.45f * pulso.value
                    inset(w / 2f) { drawOutline(forma.createOutline(size, layoutDirection, this), Color.White.copy(alpha = a), style = Stroke(w)) }
                } else Modifier.border(1.dp, LectorColors.GlassBorder, forma),
            )
            .clip(forma).background(fondo)
            .pressable { Tacto.tic(); compacta = !compacta }
            .padding(horizontal = 14.dp, vertical = if (compacta) 10.dp else 14.dp).animateContentSize(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!compacta) { IconoGuia(it, guia, urgente, acento); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                AnimatedContent(titulo, transitionSpec = { (fadeIn() + slideInVertically { h -> h / 3 }) togetherWith fadeOut() }, label = "titulo") { t ->
                    Text(t, style = LectorType.Section.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp), color = tinta, maxLines = if (compacta) 1 else 2, overflow = TextOverflow.Ellipsis)
                }
                if (!compacta) Text(detalle, style = LectorType.Label, color = suave, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (minutos != null) {
                Spacer(Modifier.width(8.dp))
                Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "Faltan $minutos minutos" }, verticalAlignment = Alignment.Bottom) {
                    Text("$minutos", style = LectorType.Hero.copy(fontWeight = FontWeight.SemiBold, fontSize = if (compacta) 20.sp else 28.sp, lineHeight = if (compacta) 22.sp else 30.sp), color = tinta, maxLines = 1)
                    Text(" min", style = LectorType.Label, color = suave, maxLines = 1, modifier = Modifier.padding(bottom = if (compacta) 1.dp else 3.dp))
                }
            }
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(32.dp).clip(SuaveShape(11.dp)).pressable { Tacto.tic(); compacta = !compacta }, Alignment.Center) {
                Icon(if (compacta) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp, if (compacta) "Ver la guía completa" else "Encoger la guía", tint = tinta)
            }
            Spacer(Modifier.width(4.dp))
            Box(Modifier.size(36.dp).clip(SuaveShape(12.dp)).background(tinta.copy(alpha = 0.12f)).pressable(terminar), Alignment.Center) {
                Icon(Icons.Rounded.Close, "Terminar viaje", tint = tinta)
            }
        }
        // Por dónde vas: una pista con cada parada (las pasadas llenas) y el bus deslizándose por ella.
        val paradasTramo = tramo?.paradas()?.lastIndex ?: 0
        val (hecho, total, rotulo) = when (guia) {
            is Guia.EnBus -> Triple(guia.ultima, guia.total, "Parada ${guia.ultima} de ${guia.total} · faltan ${guia.faltan}")
            is Guia.EnParada -> Triple(0, paradasTramo, "Esperando el bus · $paradasTramo paradas")
            is Guia.Caminando -> Triple((guia.progreso * 100).toInt(), 100, "A pie · ${guia.metros} m")
            else -> Triple(0, 0, "")
        }
        if (total > 0) {
            // El avance animado se lee al dibujar la pista (no recompone la tarjeta mientras se desliza).
            val fraccion = animateFloatAsState(hecho.toFloat() / total, spring(dampingRatio = 0.8f, stiffness = 120f), label = "avance")
            Spacer(Modifier.height(if (compacta) 8.dp else 14.dp))
            PistaGuia(
                fraccion = { fraccion.value }, paradas = if (guia is Guia.Caminando || compacta) 0 else total, hechas = hecho,
                acento = if (urgente) Color.White else LectorColors.linea(acento), tinta = tinta, aPie = guia is Guia.Caminando, compacta = compacta,
            )
            if (!compacta) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(rotulo, style = LectorType.Label, color = suave, modifier = Modifier.weight(1f))
                Text(llegadaGuia(it) ?: cualBus(it, guia) ?: "Paso ${(guia.tramoActual ?: 0) + 1} de ${it.legs.size}", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = tinta)
            }
        }
    }
}

/** Gris de lo ya recorrido en el mapa: queda de referencia, pero lo que falta resalta. */
private val Recorrido = Color(0xFF55565C)

/**
 * Los tramos del viaje mientras te guiamos: lo que ya hiciste en gris y lo que falta en su color; el tramo en el que
 * vas se parte justo donde estás, así la línea «se va comiendo» a medida que avanzas.
 */
private fun tramosGuiados(it: Itinerary, guia: Guia, yo: Pair<Double, Double>?): List<TramoMapa> {
    val actual = guia.tramoActual ?: if (guia is Guia.Llegaste) it.legs.size else -1
    return it.legs.flatMapIndexed { i, l ->
        val color = if (l.mode == "transit") colorSistema(l.system) else LectorColors.APieEnMapa
        val pie = l.mode != "transit"
        when {
            i < actual -> listOf(TramoMapa(l.path, Recorrido, pie))
            i > actual || yo == null || l.path.size < 2 -> listOf(TramoMapa(l.path, color, pie))
            else -> {
                val k = l.path.indices.minByOrNull { j -> val p = l.path[j]; if (p.size < 2) Double.MAX_VALUE else metrosEntre(yo, p[1] to p[0]) } ?: 0
                listOf(TramoMapa(l.path.take(k + 1), Recorrido, pie), TramoMapa(l.path.drop(k), color, pie))
            }
        }
    }
}

/**
 * Los puntos del mapa del viaje: dónde subes y te bajas de cada bus (placa con nombre; un transbordo en la misma
 * estación cuenta una sola vez), las paradas intermedias como círculos del color de su tramo y tu destino con bandera.
 */
private fun puntosViaje(it: Itinerary, guiando: Boolean, guia: Guia): List<PuntoMapa> {
    val fuertes = mutableListOf<PuntoMapa>()
    it.legs.filter { l -> l.mode == "transit" }.forEachIndexed { k, l ->
        val e = l.system == "troncal" || l.system == "dual"
        for (p in listOf(PuntoMapa("a$k", l.from.lat, l.from.lon, true, e, nombre = l.from.name), PuntoMapa("b$k", l.to.lat, l.to.lon, true, e, nombre = l.to.name)))
            if (fuertes.none { q -> metrosEntre(q.lat to q.lon, p.lat to p.lon) < 40 }) fuertes += p
    }
    val fin = it.legs.last().to
    val destino = PuntoMapa("destino", fin.lat, fin.lon, true, false, nombre = fin.name, destino = true)
    val intermedias = if (guiando && (guia is Guia.EnBus || guia is Guia.EnParada)) paradasIntermedias(it, guia) else todasLasParadas(it)
    return intermedias + fuertes.filter { p -> metrosEntre(p.lat to p.lon, fin.lat to fin.lon) > 40 } + destino
}

/** Antes de empezar: todas las estaciones y paraderos intermedios de cada tramo en bus (las troncales, en su estilo). */
private fun todasLasParadas(it: Itinerary): List<PuntoMapa> = it.legs.withIndex().filter { (_, l) -> l.mode == "transit" }.flatMap { (t, l) ->
    val e = l.system == "troncal" || l.system == "dual"
    l.stops.mapIndexed { k, s -> PuntoMapa("m$t-$k", s.lat, s.lon, estacion = e, nombre = if (e) s.name else null, color = colorSistema(l.system)) }
}

/** Las paradas entre la de subida y la de bajada del bus en el que vas (o que esperas). */
private fun paradasIntermedias(it: Itinerary, guia: Guia): List<PuntoMapa> {
    val t = when (guia) { is Guia.EnBus -> guia.tramo; is Guia.EnParada -> guia.tramo; else -> return emptyList() }
    val l = it.legs.getOrNull(t)?.takeIf { l -> l.mode == "transit" } ?: return emptyList()
    val e = l.system == "troncal" || l.system == "dual"
    // Las que ya pasaste quedan apagadas (l.stops empieza en la parada 1 de Leg.paradas()).
    val pasadas = (guia as? Guia.EnBus)?.ultima ?: 0
    return l.stops.mapIndexed { k, s -> PuntoMapa("m$t-$k", s.lat, s.lon, estacion = e, apagado = k + 1 <= pasadas, nombre = s.name, color = colorSistema(l.system)) }
}

/**
 * Cabecera del viaje elegido, al estilo de Transit y Citymapper: la duración grande con salida → llegada, una cinta
 * con cada tramo del largo de lo que tarda (a pie punteado con el muñequito y los minutos; cada bus en su color con
 * su código adentro) que se dibuja de izquierda a derecha al abrir, y debajo los datos clave en píldoras.
 */
@Composable
private fun ResumenViaje(it: Itinerary, vivo: Boolean) {
    var visto by remember(it.id) { mutableStateOf(false) }
    LaunchedEffect(it.id) { visto = true }
    val crece by animateFloatAsState(if (visto || Mov.reducido) 1f else 0f, tween(700, easing = EnfasisEasing), label = "cinta")
    // Como Plata: la frase en serif y el dato grande (la hora de llegada); debajo cuánto tarda y cuándo sales.
    Text(fraseSerif("Llegas ", "a las"), style = LectorType.Serif, color = LectorColors.Text)
    val (hh, ampm) = hora(it.end).let { h -> h.substringBefore(' ') to h.substringAfter(' ', "") }
    DatoGrande(hh, ampm)
    Text("${duracion(it.minutes)} en total · sales ${hora(it.start)}", style = LectorType.Body, color = LectorColors.Muted)
    Spacer(Modifier.height(12.dp))
    val total = it.legs.sumOf { l -> l.minutes.coerceAtLeast(1) }.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(30.dp).graphicsLayer { scaleX = crece; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) },
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        it.legs.forEach { l ->
            val peso = l.minutes.coerceAtLeast(1).toFloat() / total
            if (l.mode == "transit") {
                Box(Modifier.weight(peso.coerceAtLeast(0.14f)).fillMaxHeight().clip(SuaveShape(10.dp)).background(colorSistema(l.system)), Alignment.Center) {
                    Text(codigoVisible(l.code, l.headsign), color = Color.White, fontWeight = FontWeight.Bold, style = LectorType.Label, maxLines = 1, overflow = TextOverflow.Clip)
                }
            } else {
                Box(Modifier.weight(peso.coerceAtLeast(0.09f)).fillMaxHeight().clip(SuaveShape(10.dp)).background(LectorColors.PillFill), Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.DirectionsWalk, null, tint = LectorColors.Muted, modifier = Modifier.size(15.dp))
                        if (peso > 0.12f) Text("${l.minutes}", style = LectorType.Label, color = LectorColors.Muted, maxLines = 1)
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun Pild(t: String, fuerte: Boolean = false) = Text(t, style = LectorType.Label.copy(fontWeight = if (fuerte) FontWeight.SemiBold else FontWeight.Normal),
            color = LectorColors.Text, modifier = Modifier.clip(SuaveShape(10.dp)).background(LectorColors.PillFill).padding(horizontal = 10.dp, vertical = 6.dp))
        if (vivo || it.live) Row(Modifier.clip(SuaveShape(10.dp)).background(LectorColors.Bien.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            PuntoVivo(6.dp); Spacer(Modifier.width(5.dp)); Text("En vivo", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Text)
        }
        Pild(if (it.transfers == 0) "Directo" else "${it.transfers} transbordo${if (it.transfers > 1) "s" else ""}", fuerte = true)
        Pild("${it.walkMetres} m a pie")
        val p = it.pasaje()
        if (p > 0) Pild("≈ ${pesos(p)}")
    }
}

/** «Llegas 7:09 · 12 min», contando desde ahora; null si ya pasó la hora o no se sabe. */
private fun llegadaGuia(it: Itinerary): String? {
    // Con el corrimiento que llevas en el bus (avance y modelo), no la hora fija del plan.
    val fin = GuiaViaje.llegadaEstimada(it) ?: return null
    val min = (fin - System.currentTimeMillis()) / 60_000
    return if (min < 0) null else "Llegas ${horaMs(fin)} · ${if (min < 1) "ya" else "$min min"}"
}

/**
 * La pista del viaje: línea base, lo recorrido en el color de la ruta, un punto por parada (llenos los que ya pasaste,
 * el destino con anillo) y el bus (o la persona, a pie) en una cápsula que se desliza con resorte y late suave.
 */
@Composable
private fun PistaGuia(fraccion: () -> Float, paradas: Int, hechas: Int, acento: Color, tinta: Color, aPie: Boolean, compacta: Boolean) {
    val icono = androidx.compose.ui.graphics.vector.rememberVectorPainter(if (aPie) Icons.AutoMirrored.Rounded.DirectionsWalk else Icons.Rounded.DirectionsBus)
    // El halo late tres veces tras cada parada nueva (o al empezar a caminar) y se apaga: antes latía sin parar todo el
    // viaje. Su valor se lee al dibujar, así que tampoco recompone.
    val halo = remember { Animatable(1f) }
    LaunchedEffect(if (aPie) -1 else hechas, compacta) {
        if (compacta || Mov.reducido) { halo.snapTo(1f); return@LaunchedEffect }
        repeat(3) { halo.snapTo(0f); halo.animateTo(1f, tween(1400)) }
    }
    val alto = if (compacta) 14.dp else 30.dp
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(alto)) {
        val avance = fraccion()
        val h = halo.value
        val cy = size.height / 2f
        val cap = if (compacta) 10.dp.toPx() else 26.dp.toPx()
        val x0 = cap / 2f; val x1 = size.width - cap / 2f
        val grosor = if (compacta) 3.dp.toPx() else 4.dp.toPx()
        val xa = x0 + (x1 - x0) * avance.coerceIn(0f, 1f)
        val linea = androidx.compose.ui.graphics.StrokeCap.Round
        if (aPie) {
            drawLine(tinta.copy(alpha = 0.22f), Offset(x0, cy), Offset(x1, cy), grosor, linea, androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(1f, grosor * 2.2f)))
            drawLine(acento, Offset(x0, cy), Offset(xa, cy), grosor, linea, androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(1f, grosor * 2.2f)))
        } else {
            drawLine(tinta.copy(alpha = 0.16f), Offset(x0, cy), Offset(x1, cy), grosor, linea)
            drawLine(acento, Offset(x0, cy), Offset(xa, cy), grosor, linea)
        }
        // Paradas: con muchas se dibujan más pequeñas para que no se amontonen.
        if (paradas in 1..40) {
            val r = if (paradas > 18) 2.2.dp.toPx() else 3.2.dp.toPx()
            for (k in 0..paradas) {
                val x = x0 + (x1 - x0) * k / paradas
                if (k == paradas) {
                    drawCircle(tinta, 6.dp.toPx(), Offset(x, cy))
                    drawCircle(acento, 2.6.dp.toPx(), Offset(x, cy))
                } else if (k <= hechas) drawCircle(acento, r, Offset(x, cy))
                else {
                    drawCircle(Color.Black.copy(alpha = 0.35f), r + 1.dp.toPx(), Offset(x, cy))
                    drawCircle(tinta.copy(alpha = 0.55f), r, Offset(x, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(1.4.dp.toPx()))
                }
            }
        }
        // El vehículo: halo que late, cápsula del color de la ruta y el ícono en blanco.
        if (!compacta && !Mov.reducido && h < 1f) drawCircle(acento.copy(alpha = 0.35f * (1f - h)), cap / 2f + 10.dp.toPx() * h, Offset(xa, cy))
        drawRoundRect(acento, Offset(xa - cap / 2f, cy - cap / 2f), androidx.compose.ui.geometry.Size(cap, cap), androidx.compose.ui.geometry.CornerRadius(cap / 2f))
        if (!compacta) {
            val lado = cap * 0.62f
            translate(xa - lado / 2f, cy - lado / 2f) {
                with(icono) { draw(androidx.compose.ui.geometry.Size(lado, lado), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (acento.luminance() > .27f) LectorColors.Bg else Color.White)) }
            }
        }
    }
}

/**
 * El círculo de 40 dp de la guía (maqueta v10): del color de la ruta en bus, de tinta a pie. Adentro, la campana
 * cuando toca bajarse, el bus cuando vas o lo esperas, la flecha del próximo giro a pie o el punto en vivo mientras
 * busca tu ubicación. Cuando urge bajarse (la tarjeta ya es del color de la ruta), el círculo va en blanco.
 */
@Composable
private fun IconoGuia(it: Itinerary, guia: Guia, urgente: Boolean, acento: Color) {
    val enBus = guia is Guia.EnBus || guia is Guia.EnParada
    val fondo = when { urgente -> Color.White; enBus -> acento; else -> LectorColors.Text }
    val tinta = when { urgente -> acento; enBus -> Color.White; else -> LectorColors.Bg }
    Box(Modifier.size(40.dp).clip(CircleShape).background(fondo), Alignment.Center) {
        when (guia) {
            is Guia.Caminando -> {
                val giro = it.legs[guia.tramo].pasosLimpios().getOrNull(guia.paso)?.turn
                if (giro == null) Icon(Icons.AutoMirrored.Rounded.DirectionsWalk, null, tint = tinta, modifier = Modifier.size(22.dp))
                else Icon(Icons.Rounded.ArrowUpward, null, tint = tinta, modifier = Modifier.size(22.dp).rotate(anguloGiro(giro)))
            }
            is Guia.EnBus -> Icon(if (guia.bajarYa || (guia.enParada && guia.faltan == 0)) Icons.Rounded.NotificationsActive else Icons.Rounded.DirectionsBus, null, tint = tinta, modifier = Modifier.size(22.dp))
            is Guia.EnParada -> Icon(Icons.Rounded.DirectionsBus, null, tint = tinta, modifier = Modifier.size(22.dp))
            Guia.Llegaste -> Icon(Icons.Rounded.Flag, null, tint = tinta, modifier = Modifier.size(22.dp))
            else -> PuntoVivo(sobreClaro = true)
        }
    }
}

private fun anguloGiro(t: String) = when (t) {
    "LEFT" -> -90f; "RIGHT" -> 90f; "SLIGHTLY_LEFT" -> -45f; "SLIGHTLY_RIGHT" -> 45f
    "HARD_LEFT" -> -135f; "HARD_RIGHT" -> 135f; "UTURN_LEFT", "UTURN_RIGHT" -> 180f
    "CIRCLE_CLOCKWISE" -> 60f; "CIRCLE_COUNTERCLOCKWISE" -> -60f
    else -> 0f
}

/**
 * Un paso del viaje como línea de tiempo (agenda tipo «Structured»): la hora a la izquierda, un nodo redondo con su
 * ícono sobre el riel, lo que dura encima de la tarjeta y la tarjeta del paso. El paso en curso va invertido (oscuro en
 * tema claro) con su tramo del riel grueso; lo ya hecho se tacha y se apaga. Paradas e indicaciones se pliegan con su
 * contador, como las subtareas.
 */
@Composable
private fun PasoViaje(l: Leg, guia: Guia?, hecho: Boolean, modifier: Modifier, transbordo: Boolean = false, horaReal: String? = null) {
    val actual = guia != null
    val bus = l.mode == "transit"
    val color = if (bus) colorSistema(l.system) else LectorColors.Muted
    val fondo = if (actual) LectorColors.Text else LectorColors.Card
    val tinta = if (actual) LectorColors.Bg else LectorColors.Text
    val tenue = if (actual) LectorColors.Bg.copy(alpha = 0.7f) else LectorColors.Muted
    val tachado = if (hecho) androidx.compose.ui.text.style.TextDecoration.LineThrough else null
    var abierto by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().padding(start = Margen - 4.dp, end = Margen).height(IntrinsicSize.Min).alpha(if (hecho) 0.5f else 1f)) {
        // Hora del paso, alineada con el nodo.
        Box(Modifier.width(48.dp).padding(top = 30.dp), Alignment.TopEnd) {
            Text(horaReal ?: hora(l.start), style = LectorType.Label.copy(fontWeight = if (actual) FontWeight.Bold else FontWeight.Medium),
                color = if (actual) LectorColors.Text else LectorColors.Muted, maxLines = 1)
        }
        // Riel: hilo fino; el tramo en curso, grueso y del color del bus.
        Box(Modifier.width(44.dp).fillMaxHeight(), Alignment.TopCenter) {
            val grueso = actual
            Box(Modifier.padding(top = 26.dp).width(if (grueso) 4.dp else 2.dp).fillMaxHeight().clip(SuaveShape(2.dp))
                .background(if (grueso) (if (bus) LectorColors.linea(color) else LectorColors.Text) else LectorColors.PillFill))
            Box(Modifier.padding(top = 22.dp).size(32.dp).clip(CircleShape)
                .background(if (actual) LectorColors.Text else if (hecho) color else LectorColors.Card)
                .then(if (actual || hecho) Modifier else Modifier.border(1.dp, LectorColors.PillFill, CircleShape)), Alignment.Center) {
                val ic = when {
                    hecho -> Icons.Rounded.Check
                    bus -> Icons.Rounded.DirectionsBus
                    transbordo -> Icons.Rounded.SwapHoriz
                    else -> Icons.AutoMirrored.Rounded.DirectionsWalk
                }
                Icon(ic, if (hecho) "Hecho" else if (bus) "Bus" else if (transbordo) "Transbordo" else "A pie",
                    tint = if (actual) LectorColors.Bg else if (hecho) (if (bus) Color.White else LectorColors.Bg) else if (bus) LectorColors.linea(color) else LectorColors.Text, modifier = Modifier.size(17.dp))
            }
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f).padding(bottom = 10.dp)) {
            // Lo que dura, encima de la tarjeta (el «⏱ 1 hour» del screen).
            Row(Modifier.height(22.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Schedule, null, tint = LectorColors.Muted, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(5.dp))
                val extra = if (bus) "${l.stops.size + 1} paradas" else "${(l.metres ?: 0.0).toInt()} m"
                Text("${duracion(l.minutes)} · $extra", style = LectorType.Label, color = LectorColors.Muted, maxLines = 1)
            }
            Spacer(Modifier.height(4.dp))
            Column(Modifier.fillMaxWidth().clip(SuaveShape(20.dp)).background(fondo)
                .then(if (actual) Modifier else Modifier.border(1.dp, LectorColors.GlassBorder, SuaveShape(20.dp)))
                .padding(horizontal = 16.dp, vertical = 14.dp).animateContentSize()) {
                if (actual) Text("AHORA", style = LectorType.Label.copy(fontWeight = FontWeight.Bold), color = if (bus) androidx.compose.ui.graphics.lerp(color, Color.Black, .3f) else tenue, modifier = Modifier.padding(bottom = 2.dp))
                val titulo = when {
                    bus -> "Toma el ${codigoVisible(l.code, l.headsign)}"
                    transbordo -> "Transbordo en ${l.from.name}"
                    else -> "Camina hasta ${l.to.name}"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(titulo, style = LectorType.Section.copy(fontWeight = FontWeight.Bold, textDecoration = tachado), color = tinta, modifier = Modifier.weight(1f, fill = false))
                    if (bus) { Spacer(Modifier.width(8.dp)); Insignia(codigoVisible(l.code, l.headsign), l.system) }
                }
                if (bus) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                        if (l.live) { PuntoVivo(7.dp, sobreClaro = actual); Spacer(Modifier.width(6.dp)) }
                        Text("${destinoVisible(l)?.let { "Hacia $it · " } ?: ""}en ${l.from.name} · ${if (l.live) "en vivo" else "según horario"}",
                            style = LectorType.Label, color = tenue)
                    }
                } else if (transbordo) {
                    Text("Camina hasta ${l.to.name}", style = LectorType.Label, color = tenue, modifier = Modifier.padding(top = 3.dp))
                }
                if (bus && (guia is Guia.EnBus || guia is Guia.EnParada)) {
                    val faltan = (guia as? Guia.EnBus)?.faltan ?: l.paradas().lastIndex
                    Text("Faltan $faltan parada${if (faltan == 1) "" else "s"} · bájate en ${l.to.name} · míralo parada a parada arriba",
                        style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = tinta, modifier = Modifier.padding(top = 8.dp))
                }
                else {
                    val pasos = if (bus) emptyList() else l.pasosLimpios()
                    val cuantos = if (bus) l.stops.size else pasos.size
                    if (cuantos > 0 && !(actual && !bus)) Row(Modifier.padding(top = 8.dp).clip(SuaveShape(10.dp)).pressable { abierto = !abierto }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        val giro by animateFloatAsState(if (abierto) 90f else 0f, label = "chevron")
                        Icon(Icons.Rounded.ChevronRight, if (abierto) "Ocultar" else "Ver", tint = tinta, modifier = Modifier.size(18.dp).rotate(giro))
                        Spacer(Modifier.width(4.dp))
                        Text(if (bus) "Paradas" else "Indicaciones", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = tinta)
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.clip(CircleShape).background(if (actual) LectorColors.Bg.copy(alpha = 0.18f) else LectorColors.PillFill).padding(horizontal = 8.dp, vertical = 1.dp)) {
                            Text("$cuantos", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = tinta)
                        }
                    }
                    AnimatedVisibility(abierto || (actual && !bus)) {
                        Column(Modifier.padding(top = 4.dp)) {
                            if (bus) l.stops.forEach { p ->
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                                    Box(Modifier.size(10.dp).clip(CircleShape).border(2.dp, if (actual) color else LectorColors.linea(color), CircleShape))
                                    Spacer(Modifier.width(10.dp))
                                    Text(p.name, style = LectorType.Label, color = tinta, maxLines = 2, modifier = Modifier.weight(1f))
                                    p.at?.let { Text(hora(it), style = LectorType.Label, color = tenue) }
                                }
                            } else {
                                val ahora = (guia as? Guia.Caminando)?.paso ?: -2
                                pasos.forEachIndexed { j, s ->
                                    val g = GIROS_GUIA[s.turn] ?: "Sigue derecho"
                                    val estePaso = j == ahora
                                    val pasado = actual && ((ahora >= 0 && j < ahora - 1) || (ahora == -1 && j < pasos.lastIndex))
                                    Row(Modifier.padding(vertical = 3.dp).alpha(if (pasado) 0.5f else 1f), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(20.dp).clip(SuaveShape(6.dp)).background(if (estePaso) tinta else Color.Transparent)
                                            .border(1.5.dp, tinta.copy(alpha = if (estePaso) 1f else 0.5f), SuaveShape(6.dp)), Alignment.Center) {
                                            Icon(Icons.Rounded.ArrowUpward, null, tint = if (estePaso) fondo else tinta, modifier = Modifier.size(13.dp).rotate(anguloGiro(s.turn)))
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Text(if (s.street.isNotBlank()) "$g por ${s.street} · ${s.metres} m" else "$g · ${s.metres} m",
                                            style = LectorType.Label.copy(fontWeight = if (estePaso) FontWeight.SemiBold else FontWeight.Normal,
                                                textDecoration = if (pasado) androidx.compose.ui.text.style.TextDecoration.LineThrough else null), color = tinta)
                                    }
                                }
                            }
                        }
                    }
                    if (bus) Text("Bájate en ${l.to.name}", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold, textDecoration = tachado), color = tinta, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

// ───────────────────────────── Viaje en vivo: tablero y parada a parada (diseño v10) ─────────────────────────────

/** Minutos que faltan desde ahora hasta [iso]; null si no se sabe. Nunca negativo. */
private fun minutosRestantes(iso: String?): Int? = runCatching {
    java.time.Duration.between(java.time.Instant.now(), java.time.OffsetDateTime.parse(iso).toInstant()).toMinutes().toInt().coerceAtLeast(0)
}.getOrNull()

/** Un dato del tablero: etiqueta en Geist Mono arriba y la cifra grande, con su unidad pequeña. */
@Composable
private fun Baldosa(etiqueta: String, valor: String, unidad: String, modifier: Modifier) {
    Column(modifier.clip(SuaveShape(20.dp)).background(LectorColors.Card).border(1.dp, LectorColors.Linea, SuaveShape(20.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(etiqueta.uppercase(), style = LectorType.Eyebrow.copy(fontSize = 10.sp), color = LectorColors.Muted, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(valor, style = LectorType.NumeroMedio.copy(fontSize = 24.sp, lineHeight = 27.sp), color = LectorColors.Text, maxLines = 1)
            if (unidad.isNotEmpty()) Text(unidad, style = LectorType.Label, color = LectorColors.Muted, maxLines = 1, modifier = Modifier.padding(start = 2.dp, bottom = 1.dp))
        }
    }
}

/**
 * Lo que ves en la hoja mientras vas en un bus (o lo esperas), como en Moovit: la ruta con su código y destino, tres
 * datos (a qué hora te bajas, cuánto falta y cuántas paradas), la barra de avance y debajo la línea parada a parada.
 */
@Composable
private fun TableroBus(it: Itinerary, guia: Guia) {
    val t = guia.tramoActual ?: return
    val l = it.legs.getOrNull(t)?.takeIf { x -> x.mode == "transit" } ?: return
    val ps = l.paradas()
    val total = ps.lastIndex.coerceAtLeast(1)
    val ultima = (guia as? Guia.EnBus)?.ultima ?: 0
    val faltan = (guia as? Guia.EnBus)?.faltan ?: total
    // Se recalcula cada medio minuto, así «faltan» baja solo aunque no cambie la parada.
    var reloj by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); reloj = System.currentTimeMillis() } }
    // Horas recalculadas con tu avance y el modelo del servidor (GuiaViaje.horaParada), no las fijas del plan.
    val etas = GuiaViaje.etaParadas
    val horas = remember(reloj, guia, etas, it.id, t) {
        val crudas = ps.indices.map { k -> GuiaViaje.horaParada(it, t, k, reloj) }
        // Nunca desordenadas: cada parada a la misma hora o después de la anterior.
        val ordenadas = crudas.toMutableList()
        for (k in 1 until ordenadas.size) { val a = ordenadas[k - 1]; val b = ordenadas[k]; if (a != null && b != null && b < a) ordenadas[k] = a }
        ordenadas.toList()
    }
    val bajada = horas.lastOrNull()
    val minutos = bajada?.let { ms -> ((ms - System.currentTimeMillis()) / 60_000).toInt().coerceAtLeast(0) } ?: minutosRestantes(l.end)
    val llegadaMs = remember(reloj, guia, etas, it.id) { GuiaViaje.llegadaEstimada(it, reloj) }
    val llegada = llegadaMs?.let(::horaMs) ?: hora(it.end)
    // Cómo vas frente al plan: la llegada que se espera ahora contra la del viaje que elegiste.
    val desfase = remember(llegadaMs, it.id) {
        val plan = runCatching { java.time.OffsetDateTime.parse(it.end).toInstant().toEpochMilli() }.getOrNull()
        // Solo con el bus en marcha y datos en vivo: si no, llegadaEstimada devuelve el plan y diría «A tiempo» sin saberlo.
        if (guia !is Guia.EnBus || !l.live) null
        else if (llegadaMs != null && plan != null) ((llegadaMs - plan) / 60_000.0).roundToInt() else null
    }
    Column { // una sola raíz: en la lista, varias raíces en un mismo item se encimarían
    Column(Modifier.padding(horizontal = Margen)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Insignia(codigoVisible(l.code, l.headsign), l.system)
            Spacer(Modifier.width(8.dp))
            Text("A ${destinoVisible(l) ?: l.to.name}".uppercase(), style = LectorType.Eyebrow, color = LectorColors.Acento, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (l.live) Row(verticalAlignment = Alignment.CenterVertically) {
                PuntoVivo(7.dp); Spacer(Modifier.width(5.dp)); Text("En vivo", style = LectorType.Label.copy(fontWeight = FontWeight.Medium), color = LectorColors.Text)
            }
        }
        Text(fraseSerif("${if (guia is Guia.EnBus) "Bájate" else "Te bajas"} en ", l.to.name), style = LectorType.Serif.copy(fontSize = 30.sp, lineHeight = 33.sp), color = LectorColors.Text,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text("En $faltan ${if (faltan == 1) "parada" else "paradas"}", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Baldosa("Te bajas", bajada?.let(::horaMs) ?: hora(l.end), "", Modifier.weight(1f))
            Baldosa("Faltan", minutos?.toString() ?: "—", if (minutos != null) " min" else "", Modifier.weight(1f))
            Baldosa("Paradas", "$faltan", "", Modifier.weight(1f))
        }
        val fraccion by animateFloatAsState(ultima.toFloat() / total, spring(dampingRatio = 0.8f, stiffness = 120f), label = "avanceBus")
        // Medidor de Basil: la aguja es lo que llevas del tramo; el color dice si vas a tiempo.
        val tarde = (desfase ?: 0) > 1
        val (estado, detalle) = when {
            desfase == null -> "En camino" to "Llevas $ultima de $total paradas."
            desfase > 1 -> "Con retraso" to "$desfase min después de lo planeado. Llevas $ultima de $total paradas."
            desfase < -1 -> "Adelantado" to "${-desfase} min antes de lo planeado. Llevas $ultima de $total paradas."
            else -> "A tiempo" to "Llevas $ultima de $total paradas."
        }
        Row(
            Modifier.padding(top = 10.dp).fillMaxWidth().clip(SuaveShape(18.dp)).background(LectorColors.Card).border(1.dp, LectorColors.Linea, SuaveShape(18.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Medidor(fraccion, fraccion, if (tarde) LectorColors.Tarde else LectorColors.Bien, Modifier.size(120.dp, 72.dp), descripcion = "$estado. $detalle")
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("CÓMO VAS", style = LectorType.Eyebrow, color = LectorColors.Acento)
                Text(fraseSerif("", estado), style = LectorType.Serif.copy(fontSize = 24.sp, lineHeight = 26.sp), color = LectorColors.Text)
                Text(detalle, style = LectorType.Label, color = LectorColors.Muted)
            }
        }
    }
    Parte("Parada a parada")
    ParadaAParada(it, t, guia, horas.map { h -> h?.let(::horaMs) }, llegada)
    }
}

/** Qué viene después de bajarte: a pie hasta otro bus, otro bus directo, o caminar hasta el destino. */
private fun despuesDeBajar(it: Itinerary, t: Int, llegada: String = hora(it.end)): Pair<String, String>? {
    val sig = it.legs.getOrNull(t + 1) ?: return null
    val luego = if (sig.mode == "transit") sig else it.legs.getOrNull(t + 2)?.takeIf { x -> x.mode == "transit" }
    return when {
        sig.mode == "transit" -> "Luego toma el ${codigoVisible(sig.code, sig.headsign)}" to "En ${sig.from.name} · sale ${hora(sig.start)}"
        luego != null -> "Camina ${sig.minutes.coerceAtLeast(1)} min · luego toma el ${codigoVisible(luego.code, luego.headsign)}" to
            "${luego.from.name} · sale ${hora(luego.start)} · llegas $llegada"
        else -> "Camina ${sig.minutes.coerceAtLeast(1)} min hasta ${sig.to.name}" to "Llegas $llegada"
    }
}

/** Cómo se pinta cada mitad del riel junto a una parada. */
private enum class Riel { NADA, LLENO, PUNTEADO }

/** Nodo de la línea de paradas. */
private enum class Nodo { INICIO, PASADA, PARADA, PEQUENA, DESTINO, BUS }

/**
 * Una fila de la línea de paradas (como en la maqueta v10): el riel del color de la ruta con su nodo, el nombre, una
 * nota y la hora a la derecha. [resaltada] le pone un fondo suave del color de la ruta (dónde vas y dónde te bajas).
 */
@Composable
private fun FilaParada(
    nombre: String, nota: String?, hora: String?, color: Color, arriba: Riel, abajo: Riel, nodo: Nodo,
    sistema: String? = null, resaltada: Boolean = false, apagada: Boolean = false, fuerte: Boolean = false, alto: Int = 40,
    alTocar: (() -> Unit)? = null,
) {
    val gris = LectorColors.Muted
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Margen - 8.dp).heightIn(min = alto.dp).height(IntrinsicSize.Min)
            .clip(SuaveShape(12.dp)).background(if (resaltada) color.copy(alpha = 0.09f) else Color.Transparent)
            .then(if (alTocar != null) Modifier.resaltable(radio = 12.dp, margenX = 0.dp, onClick = alTocar) else Modifier).padding(horizontal = 8.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(28.dp).fillMaxHeight(), Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                val x = size.width / 2f; val cy = size.height / 2f; val linea = LectorColors.linea(color)
                fun tramo(r: Riel, y0: Float, y1: Float) {
                    when (r) {
                        Riel.LLENO -> drawLine(linea, Offset(x, y0), Offset(x, y1), 4.dp.toPx())
                        Riel.PUNTEADO -> drawLine(gris, Offset(x, y0), Offset(x, y1), 3.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round,
                            androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(0.1f, 6.dp.toPx())))
                        Riel.NADA -> Unit
                    }
                }
                tramo(arriba, 0f, cy); tramo(abajo, cy, size.height)
            }
            when (nodo) {
                Nodo.INICIO -> Box(Modifier.size(16.dp).clip(CircleShape).background(LectorColors.Text))
                Nodo.PASADA -> Box(Modifier.size(11.dp).clip(CircleShape).background(LectorColors.Linea).border(2.dp, gris.copy(alpha = 0.45f), CircleShape))
                Nodo.PARADA -> Box(Modifier.size(14.dp).clip(CircleShape).background(LectorColors.Bg).border(2.5.dp, LectorColors.Text, CircleShape))
                Nodo.PEQUENA -> Box(Modifier.size(9.dp).clip(CircleShape).background(LectorColors.Bg).border(2.dp, gris, CircleShape))
                Nodo.DESTINO -> Box(Modifier.size(22.dp).clip(CircleShape).background(color).padding(2.dp).clip(CircleShape).background(Color.White).padding(3.dp).clip(CircleShape).background(color))
                Nodo.BUS -> {
                    val id = BusesEnMovimiento.SISTEMAS[sistema ?: "other"] ?: BusesEnMovimiento.SISTEMAS.getValue("other")
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(id), null, Modifier.size(24.dp).rotate(180f))
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(nombre, style = if (nodo == Nodo.BUS || nodo == Nodo.PEQUENA) LectorType.Body else LectorType.Serif.copy(fontSize = if (fuerte) 20.sp else 18.sp, lineHeight = 22.sp),
                color = if (apagada) LectorColors.Muted else LectorColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!nota.isNullOrBlank()) Text(nota, style = LectorType.Label, color = LectorColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (hora != null) { Spacer(Modifier.width(8.dp)); Text(hora, style = LectorType.Label.copy(fontWeight = FontWeight.Medium), color = LectorColors.Muted, maxLines = 1) }
    }
}

/**
 * Las paradas del bus en el que vas, de la de subida a la de bajada: las pasadas en gris (resumidas si son muchas),
 * «Vas aquí» con tu bus entre dos paradas o en la que estás, las que faltan con su hora, «Bájate aquí» resaltada y,
 * punteado, lo que sigue después (caminar, otro bus o tu destino).
 */
@Composable
private fun ParadaAParada(it: Itinerary, t: Int, guia: Guia, horas: List<String?> = emptyList(), llegada: String = hora(it.end)) {
    val l = it.legs[t]
    val ps = l.paradas()
    if (ps.size < 2) return
    val color = colorSistema(l.system)
    val enBus = guia as? Guia.EnBus
    val ultima = enBus?.ultima ?: 0
    // Esperando en la parada cuenta como «detenido» en la primera.
    val detenido = enBus?.enParada ?: true
    val esperando = guia is Guia.EnParada
    val fin = ps.lastIndex
    val despues = despuesDeBajar(it, t, llegada)
    // Todas salen de GuiaViaje.horaParada: las pasadas con la hora real (o corrida, nunca futura), las que faltan
    // con la estimada (avance y modelo); la del plan solo si no hay guía.
    fun horaEn(k: Int): String? = horas.getOrNull(k) ?: it.legs[t].paradas()[k].at?.let { a -> hora(a) }
    Column(Modifier.padding(bottom = 4.dp)) {
        // La de subida siempre se ve; si quedaron muchas atrás, se resumen en una línea.
        val ocultas = (ultima - 2).takeIf { n -> n >= 2 } ?: 0
        for (k in 0..fin) {
            if (k in 1..ocultas) {
                if (k == 1) FilaParada("$ocultas parada${if (ocultas > 1) "s" else ""} recorrida${if (ocultas > 1) "s" else ""}", null, null, color,
                    Riel.LLENO, Riel.LLENO, Nodo.PEQUENA, apagada = true, alto = 30)
                continue
            }
            val pasada = k < ultima || (k == ultima && !detenido)
            val aqui = k == ultima && detenido && !esperando
            val destino = k == fin
            val arriba = if (k == 0) Riel.NADA else Riel.LLENO
            val abajo = if (destino) (if (despues != null) Riel.PUNTEADO else Riel.NADA) else Riel.LLENO
            when {
                k == 0 && esperando -> FilaParada(ps[0].name, "Esperas el bus aquí", hora(ps[0].at ?: l.start), color, arriba, abajo, Nodo.BUS, l.system, resaltada = true, fuerte = true, alto = 44)
                destino -> FilaParada(ps[k].name, if (aqui) "Bájate aquí · ya llegaste" else "Bájate aquí", horaEn(k) ?: hora(l.end), color, arriba, abajo,
                    if (aqui) Nodo.BUS else Nodo.DESTINO, l.system, resaltada = true, fuerte = true, alto = 46)
                aqui -> FilaParada(ps[k].name, "Vas aquí", horaEn(k), color, arriba, abajo, Nodo.BUS, l.system, resaltada = true, fuerte = true, alto = 42)
                else -> FilaParada(ps[k].name, if (k == 0) "Subiste aquí" else null, horaEn(k), color, arriba, abajo,
                    if (pasada) Nodo.PASADA else Nodo.PARADA, apagada = pasada, alto = if (k == 0) 40 else 36)
            }
            // En marcha entre dos paradas: tu bus va en medio, con «Vas aquí».
            if (enBus != null && !detenido && k == ultima && k < fin)
                FilaParada("Vas aquí", "Entre ${ps[k].name} y ${ps[k + 1].name}", null, color, Riel.LLENO, Riel.LLENO, Nodo.BUS, l.system, resaltada = true, fuerte = true, alto = 42)
        }
        if (despues != null) FilaParada(despues.first, despues.second, null, color, Riel.PUNTEADO, Riel.NADA, Nodo.PEQUENA, apagada = true, alto = 40)
    }
}

// ───────────────────────────────────────── Novedades ─────────────────────────────────────────

/**
 * Novedades: lo que TransMilenio reporta en vivo (GTFS Realtime) y sus boletines oficiales (la misma información que
 * publica en WhatsApp y X, leída de transmilenio.gov.co). Arriba, lo que toca tus rutas o tus estaciones.
 */
@Composable
fun NovedadesScreen(abrir: (Capa) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var intento by remember { mutableIntStateOf(0) }
    val (dato, error) = rememberSondeo("novedades", intento, 120_000) { Api.novedades() }
    val (noticias, errorBoletines) = rememberSondeo("boletines", intento, 15 * 60_000) { Api.noticias() }
    var filtro by remember { mutableStateOf("") }
    val q = filtro.trim().lowercase()
    val alertas = dato?.alerts.orEmpty().filter { a -> q.isEmpty() || a.routes.any { it.lowercase().contains(q) } || a.title.lowercase().contains(q) || a.detail.lowercase().contains(q) }
    val boletines = noticias?.bulletins.orEmpty().filter { b -> q.isEmpty() || b.routes.any { it.lowercase().contains(q) } || b.title.lowercase().contains(q) || b.summary.lowercase().contains(q) }
    val tuyas = alertas.filter { MisRutas.afectadas(it.routes).isNotEmpty() }
    val tuyosB = boletines.filter { MisRutas.afectadas(it.routes).isNotEmpty() || MisRutas.estacionesAfectadas(it.stations).isNotEmpty() }
    PaginaPestana("Novedades", "Desvíos, cierres y cambios del servicio", atras = onBack) {
        item("f") { Box(Modifier.padding(horizontal = Margen).padding(bottom = 8.dp)) { CampoBusqueda(filtro, { filtro = it }, "Filtrar por ruta, estación o lugar") } }
        if (tuyas.isNotEmpty() || tuyosB.isNotEmpty()) {
            item("t-t") { Seccion("Afectan tus rutas") }
            tuyas.forEachIndexed { k, a -> item("ta$k" + a.id) { TarjetaAlerta(a, destacada = true) } }
            tuyosB.forEachIndexed { k, b -> item("tb$k" + b.id) { TarjetaBoletin(b, destacada = true) { abrirEnlace(ctx, b.url) } } }
        }
        item("v-t") { Seccion("En vivo, del sistema") }
        when {
            error && dato == null -> item("e") { Vacio("No pudimos cargar las novedades", "Revisa tu conexión.", "Reintentar") { intento++ } }
            dato == null -> item("c") { CargandoFilas(3) }
            alertas.isEmpty() -> item("v") { Text(if (q.isEmpty()) "TransMilenio no reporta desvíos ni cierres en vivo en este momento." else "Nada en vivo con «$filtro».", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = Margen)) }
            else -> items(alertas.size, key = { "n$it" + alertas[it].id }) { i -> TarjetaAlerta(alertas[i]) }
        }
        item("b-t") { Seccion("Boletines de TransMilenio") }
        when {
            errorBoletines && noticias == null -> item("be") { Vacio("No pudimos cargar los boletines", "Revisa tu conexión.", "Reintentar") { intento++ } }
            noticias == null -> item("bc") { CargandoFilas(3) }
            boletines.isEmpty() -> item("bv") { Text("No hay boletines recientes.", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = Margen)) }
            else -> items(boletines.size, key = { "b$it" + boletines[it].id }) { i -> val b = boletines[i]; TarjetaBoletin(b) { abrirEnlace(ctx, b.url) } }
        }
        item("fuente") {
            Text("Los boletines salen de transmilenio.gov.co, donde TransMilenio publica lo mismo que en su canal de WhatsApp y en X. Algunos avisos de última hora pueden salir primero allá.",
                style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = Margen, vertical = 16.dp))
        }
    }
}

fun abrirEnlace(ctx: android.content.Context, url: String) {
    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
}

private val MESES_CORTOS = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
fun fechaCorta(iso: String?): String? = iso?.let { runCatching { "${it.substring(8, 10).trimStart('0')} ${MESES_CORTOS[it.substring(5, 7).toInt() - 1]}" }.getOrNull() }

@Composable
fun TarjetaBoletin(b: Boletin, destacada: Boolean = false, onClick: () -> Unit) {
    Tarjeta(Modifier.padding(horizontal = Margen).padding(bottom = 10.dp), radio = 20.dp, color = if (destacada) LectorColors.CardHigh else LectorColors.Card, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Campaign, null, tint = if (destacada) MaterialTheme.colorScheme.primary else LectorColors.Muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(listOfNotNull("TransMilenio", fechaCorta(b.date)).joinToString(" · "), style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.OpenInNew, "Abrir boletín", tint = LectorColors.Muted, modifier = Modifier.size(16.dp))
        }
        Text(b.title, style = LectorType.Section, color = LectorColors.Text, modifier = Modifier.padding(top = 6.dp))
        if (b.summary.isNotBlank()) Text(b.summary, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 4.dp), maxLines = 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (b.routes.isNotEmpty() || b.stations.isNotEmpty()) {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                b.routes.take(8).forEach { Insignia(codigoVisible(it), null) }
                b.stations.take(4).forEach { e ->
                    Text(e, style = LectorType.Label, color = LectorColors.Text, modifier = Modifier.clip(SuaveShape(8.dp)).background(LectorColors.PillFill).padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
        }
    }
}

/**
 * Campana de Moovit, en vivo: el Vigía consulta cada 20 s cuánto le falta a esa ruta en este paradero y avisa
 * cuando está a 3 min. Tocarla otra vez la quita. El estado sale del Vigía, así no se pierde cuando la lista se refresca.
 */
@Composable
private fun Campana(a: Arrival, paraderoId: String, paradero: String) {
    val ctx = LocalContext.current
    val puesta = Vigia.esperando(paraderoId, a.code)
    val m = a.minutes
    if (!puesta && (m == null || m <= 3)) { Spacer(Modifier.width(48.dp)); return }
    val codigo = codigoVisible(a.code, a.name)
    fun alternar() {
        val ahora = Vigia.alternar(ctx, Espera(paraderoId, paradero, a.code, a.system))
        if (ahora) MisRutas.usar(a.code, 2)
        Tacto.alternar(ahora)
        Avisos.mostrar(if (ahora) "Te avisamos cuando al $codigo le falten 3 min" else "Ya no te avisamos del $codigo")
    }
    // La espera solo se activa si de verdad podemos avisar: sin permiso de notificaciones no se pone.
    val permiso = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok && androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()) alternar()
        else { Tacto.rechazar(); Avisos.mostrar("Activa las notificaciones para que te avisemos") }
    }
    Box(Modifier.size(48.dp).padding(6.dp).clip(CircleShape).background(if (puesta) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent).pressable {
        val concedido = Build.VERSION.SDK_INT < 33 || androidx.core.content.ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        when {
            puesta -> alternar()
            !concedido -> permiso.launch(Manifest.permission.POST_NOTIFICATIONS)
            !androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled() -> { Tacto.rechazar(); Avisos.mostrar("Activa las notificaciones para que te avisemos") }
            else -> alternar()
        }
    }, Alignment.Center) {
        Icon(if (puesta) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationAdd, if (puesta) "Quitar aviso del $codigo" else "Avísame cuando llegue el $codigo",
            tint = if (puesta) MaterialTheme.colorScheme.primary else LectorColors.Muted, modifier = Modifier.size(20.dp))
    }
}


/** «En vivo · actualizado hace 2 min» o «Según horario · sin datos en vivo desde las 6:40 p. m.». Se refresca sola cada 15 s. */
@Composable
private fun Frescura(feed: Feed) {
    val desde = runCatching { java.time.Instant.parse(feed.asOf).toEpochMilli() }.getOrNull()
    val min = desde?.let { ((co.saerling.rutas.data.Reloj.ahora - it) / 60_000).coerceAtLeast(0) }
        // Sin datos en vivo y con «ahora» de fecha, el servidor nunca tuvo un dato: no hay un «último dato» que citar.
        ?.takeIf { feed.live || it >= 5 }
    val edad = when { min == null -> null; min < 1 -> "hace un momento"; min < 60 -> "hace $min min"; else -> "a las ${hora(feed.asOf)}" }
    Row(Modifier.padding(horizontal = Margen, vertical = 10.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        if (feed.enVivo) { PuntoVivo(7.dp); Spacer(Modifier.width(6.dp)) }
        Text(
            if (feed.viejo) "Último dato, hace ${feed.minutos} min" else if (feed.live) "En vivo${edad?.let { " · actualizado $it" } ?: ""}" else "Según horario · TransMilenio no está publicando en vivo${edad?.let { " (último dato $it)" } ?: ""}",
            style = LectorType.Label, color = if (feed.enVivo) LectorColors.Text else LectorColors.Muted,
        )
    }
}

/**
 * Cuándo sale cada ruta según el horario de hoy, una barra por hora; la más seguida en sólido y la hora de ahora marcada.
 * TalkBack oye una sola frase con la hora pico en vez de una fila de barras.
 */
@Composable
private fun BarrasPorHora(horas: List<String>) {
    val cuenta = horas.mapNotNull { it.substringBefore(":").toIntOrNull() }.groupingBy { it }.eachCount()
    if (cuenta.size < 2) return
    val desde = cuenta.keys.min(); val hasta = cuenta.keys.max()
    val barras = (desde..hasta).map { h -> h to (cuenta[h] ?: 0) }
    val max = barras.maxOf { it.second }.coerceAtLeast(1)
    val pico = barras.first { it.second == max }.first
    val ahora = java.time.LocalTime.now(java.time.ZoneId.of("America/Bogota")).hour
    fun hh(h: Int) = "%02d:00".format(h)
    val frase = "Sale más seguido a las ${hh(pico)}, con $max salidas en esa hora"
    Column(Modifier.padding(horizontal = Margen).padding(bottom = 12.dp).semantics(mergeDescendants = true) { contentDescription = frase }) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            barras.forEach { (h, n) ->
                val alto by animateFloatAsState(n.toFloat() / max, tween(if (Mov.reducido) 0 else 500), label = "barra")
                Box(
                    Modifier.weight(1f).fillMaxHeight(alto.coerceAtLeast(0.04f)).clip(SuaveShape(3.dp))
                        .background(if (h == pico) LectorColors.Text else if (h == ahora) LectorColors.Muted else LectorColors.PillFill),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(hh(desde), style = LectorType.Label, color = LectorColors.Muted)
            Spacer(Modifier.weight(1f))
            Text("Pico ${hh(pico)} · $max salidas", style = LectorType.Label, color = LectorColors.Text)
            Spacer(Modifier.weight(1f))
            Text(hh(hasta), style = LectorType.Label, color = LectorColors.Muted)
        }
    }
}

/** El bus que te toca tomar: cuál, de qué paradero sale y en cuántos minutos, en vivo o según horario. */
@Composable
private fun ProximoBus(it: Itinerary, guia: Guia, porTramo: Map<Int, List<Bus>> = emptyMap(), alVerOtras: (() -> Unit)? = null) {
    val actual = guia.tramoActual ?: -1
    val enBus = guia is Guia.EnBus
    val (indice, l) = it.legs.withIndex().firstOrNull { (i, x) -> x.mode == "transit" && i >= actual && !(enBus && i == actual) } ?: return
    if (guia is Guia.Llegaste) return
    // El bus real que viene a tu parada (por su camino, a su velocidad): manda sobre el horario del plan.
    val vivo = remember(porTramo, indice) { busQueViene(l, porTramo[indice].orEmpty()) }
    val faltan = vivo?.first ?: minutosHasta(l.start)
    val codigo = codigoVisible(l.code, l.headsign)
    val cuando = if (faltan < -1) "ya salió (mira la siguiente opción)" else if (faltan <= 0) "sale ya" else if (faltan < 60) "sale en $faltan min" else "sale a las ${hora(l.start)}"
    Column {
    val enVivo = l.live || vivo != null
    val estado = when {
        faltan < -1 -> "Ya salió"
        vivo != null -> "En vivo · el bus va a ${if (vivo.second >= 1000) "%.1f km".format(vivo.second / 1000.0).replace('.', ',') else "${vivo.second} m"}"
        else -> "${if (l.live) "En vivo" else "Según horario"} · sale ${hora(l.start)}"
    }
    TarjetaProximo(
        codigo, l.system, destinoVisible(l) ?: l.to.name, faltan.takeIf { f -> f in -1..59 }, enVivo, estado, if (enVivo && faltan >= -1) LectorColors.Bien else LectorColors.Muted,
        Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) { contentDescription = "Tu próximo bus: $codigo, $cuando desde ${l.from.name}. ${if (enVivo) "En vivo" else "Según horario"}." },
        detalle = "Sale de ${l.from.name}", rotulo = "Tu próximo bus",
    )
    // Ya salió: un atajo para ver las siguientes salidas al mismo destino.
    if (faltan < -1 && alVerOtras != null) BotonExpresivo("Ver próximas salidas", Icons.Rounded.Schedule, { Tacto.tic(); alVerOtras() },
        Modifier.padding(top = 8.dp).fillMaxWidth(), estilo = EstiloBoton.TONAL)
    }
}

@Composable
private fun TarjetaBusViaje(b: Bus, it: Itinerary, porTramo: Map<Int, List<Bus>>, modifier: Modifier, cerrar: () -> Unit) {
    val i = porTramo.entries.firstOrNull { (_, l) -> l.any { x -> x.id == b.id } }?.key
    val l = i?.let { k -> it.legs.getOrNull(k) }
    val llega = l?.let { leg -> busQueViene(leg, listOf(b)) }
    val edad = b.reportedAt?.let { r -> runCatching { java.time.Duration.between(java.time.Instant.parse(r), java.time.Instant.now()).seconds }.getOrNull() }
    val forma = SuaveShape(20.dp)
    Row(
        modifier.padding(horizontal = 12.dp).widthIn(max = 520.dp).fillMaxWidth().clip(forma).background(LectorColors.Glass)
            .border(1.dp, colorSistema(b.system).copy(alpha = 0.6f), forma).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Insignia(codigoVisible(b.code, b.toward), b.system, grande = true)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(b.toward?.let { t -> "Hacia $t" } ?: "En vía", style = LectorType.Section.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(
                llega?.let { (m, d) -> "llega a ${l!!.from.name} en ${if (m < 1) "menos de 1 min" else "$m min"} (${if (d >= 1000) "%.1f km".format(d / 1000.0) else "$d m"})" },
                b.kmh?.takeIf { k -> k > 1 }?.let { k -> "${k.toInt()} km/h" },
                b.plate,
                edad?.let { e -> "visto hace ${if (e < 60) "$e s" else "${e / 60} min"}" },
            ).joinToString(" · "), style = LectorType.Label, color = LectorColors.Muted, maxLines = 3)
        }
        Box(Modifier.size(48.dp).clip(CircleShape).pressable { Tacto.tic(); cerrar() }, Alignment.Center) {
            Icon(Icons.Rounded.Close, "Cerrar", tint = LectorColors.Muted)
        }
    }
}

/** El bus en vivo más próximo que viene a la parada de subida de [l]: (minutos, metros) por su camino; null si ninguno. */
private fun busQueViene(l: Leg, buses: List<Bus>): Pair<Int, Int>? = buses.mapNotNull { b ->
    val c = b.camino?.filter { p -> p.size >= 2 }?.takeIf { c -> c.size >= 2 } ?: return@mapNotNull null
    val linea = Linea(c.map { p -> doubleArrayOf(p[0], p[1]) })
    val (rp, dp) = linea.proyectar(doubleArrayOf(l.from.lon, l.from.lat)) ?: return@mapNotNull null
    val (rb, _) = linea.proyectar(doubleArrayOf(b.lon, b.lat)) ?: return@mapNotNull null
    if (dp > 80 || rp <= rb + 20) return@mapNotNull null
    val v = (b.kmh?.takeIf { k -> k > 3 } ?: b.expectedKmh ?: 15.0).coerceIn(6.0, 45.0) / 3.6
    // El reporte tiene 1-2 min: el bus ya avanzó eso. Si con eso ya pasó la parada, no cuenta.
    val edad = b.reportedAt?.let { r -> runCatching { java.time.Duration.between(java.time.Instant.parse(r), java.time.Instant.now()).seconds.toDouble() }.getOrNull() } ?: 0.0
    val m = rp - rb - v * edad.coerceIn(0.0, 150.0)
    if (m < -50) return@mapNotNull null
    // Al menos 1 min y hacia arriba en este caso: decir «menos de 1» con un dato tan viejo prometería de más.
    kotlin.math.ceil(m.coerceAtLeast(0.0) / v / 60).toInt().coerceAtLeast(1) to m.coerceAtLeast(0.0).toInt()
}.minByOrNull { it.first }

/** «Bus 1 de 2» o «Hacia el bus 2 de 2» cuando el viaje tiene más de un bus; si tiene uno, null. */
private fun cualBus(it: Itinerary, guia: Guia): String? {
    val buses = it.legs.withIndex().filter { (_, l) -> l.mode == "transit" }.map { it.index }
    if (buses.size < 2) return null
    val tramo = guia.tramoActual ?: return null
    val n = (buses.count { it < tramo } + 1).coerceAtMost(buses.size)
    return if (it.legs.getOrNull(tramo)?.mode == "transit") "Bus $n de ${buses.size}" else "Hacia el bus $n de ${buses.size}"
}
