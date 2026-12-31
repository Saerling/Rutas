package co.saerling.rutas.ui.rutas

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.saerling.rutas.data.*
import co.saerling.rutas.ui.*
import co.saerling.rutas.fx.inclinar
import co.saerling.rutas.ui.mochy.SwipeAction
import co.saerling.rutas.ui.mochy.SwipeActionsBox
import androidx.activity.compose.BackHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalTime

// ───────────────────────────────────────── Cerca ─────────────────────────────────────────

/** Qué se ve en el mapa de Cerca; sobrevive al cambiar de pestaña. */
object CapasMapa {
    var buses by mutableStateOf(true)
    var trafico by mutableStateOf(true)
}

/**
 * Al inicio de cada vuelta de un sondeo de Cerca: si una página tapa la pestaña, espera a que se cierre (no se gastan
 * datos ni batería en lo que no se ve).
 */
private suspend fun esperarSinTapa() {
    co.saerling.rutas.data.Visible.esperar()
    if (TapaMapa.activa) androidx.compose.runtime.snapshotFlow { TapaMapa.activa }.first { !it }
}

/** Lo mismo con la portada delante, para lo que solo se ve en la página. */
private suspend fun esperarSinPortada() { if (PortadaRutas.llena) androidx.compose.runtime.snapshotFlow { PortadaRutas.llena }.first { !it } }

/** Una posición redondeada a una cuadrícula de ~15 m: Cerca no se recompone con cada lectura del GPS. */
private fun aCuadricula(p: Pair<Double, Double>): Pair<Double, Double> {
    val paso = 0.000135
    return Math.round(p.first / paso) * paso to Math.round(p.second / paso) * paso
}

/** Sistemas que se toman en estación o portal (y sus alimentadores), frente al SITP de la calle. */
fun esTransMilenio(sistema: String?) = sistema == "troncal" || sistema == "dual" || sistema == "alimentador" || sistema == "transmicable"

@Composable
fun CercaScreen(abrir: (Capa) -> Unit) {
    val ctx = LocalContext.current
    val pedir = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Ubicacion.empezar(ctx)
        if (!Ubicacion.tienePermiso(ctx)) Avisos.mostrar("Sin permiso de ubicación: mueve el mapa para ver paraderos")
    }
    LaunchedEffect(Unit) { Ubicacion.empezar(ctx) }
    // La posición, redondeada a ~15 m: cada lectura del GPS ya no recompone la pestaña entera. El punto azul del mapa
    // sí lee la posición exacta, dentro de su propia lambda (solo se recompone el mapa).
    val yo by remember { derivedStateOf { Ubicacion.actual?.let(::aCuadricula) } }
    val punto = yo?.takeIf { Ubicacion.enBogota(it.first, it.second) }
    // Zona elegida moviendo el mapa ("Buscar en esta zona"); si no, donde estás.
    var zona by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var centroMapa by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    val base = zona ?: punto
    val clave = base?.let { "%.3f,%.3f".format(java.util.Locale.US, it.first, it.second) }
    var intento by remember { mutableIntStateOf(0) }
    var cerca by remember { mutableStateOf<List<Stop>?>(null) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(clave, intento) {
        val p = base ?: return@LaunchedEffect
        error = false
        runCatching { Api.cerca(p.first, p.second).stops }.onSuccess { cerca = it }.onFailure { if (it is CancellationException) throw it; error = true }
    }
    var alertasVivo by remember { mutableStateOf<List<Alert>>(emptyList()) }
    var boletines by remember { mutableStateOf<List<Boletin>>(emptyList()) }
    LaunchedEffect(Unit) { while (true) { esperarSinTapa(); val r = runCatching { Api.novedades().alerts }.onSuccess { alertasVivo = it }; delay(if (r.isFailure && alertasVivo.isEmpty()) 15_000 else 5 * 60_000) } }
    LaunchedEffect(Unit) { while (true) { esperarSinTapa(); val r = runCatching { Api.noticias().bulletins }.onSuccess { boletines = it }; delay(if (r.isFailure && boletines.isEmpty()) 15_000 else 15 * 60_000) } }
    val novedades = alertasVivo.size
    // Lo que toca tus rutas o estaciones: en vivo, y boletines de los últimos 4 días. Se recalcula solo cuando cambian
    // las novedades, los boletines o tus rutas (no en cada recomposición).
    val tuyas by remember {
        derivedStateOf {
            val hace4 = java.time.LocalDate.now().minusDays(4).toString()
            alertasVivo.mapNotNull { a -> MisRutas.afectadas(a.routes).takeIf { it.isNotEmpty() }?.let { Triple("a" + a.id, a.title.ifBlank { "Novedad del servicio" }, it) } } +
                boletines.filter { (it.date ?: "") >= hace4 }.mapNotNull { b ->
                    val r = MisRutas.afectadas(b.routes) + MisRutas.estacionesAfectadas(b.stations)
                    if (r.isEmpty()) null else Triple("b" + b.id, b.title, r)
                }
        }
    }
    LaunchedEffect(tuyas.map { it.first }) {
        tuyas.forEach { (id, titulo, rutas) -> MisRutas.avisar(ctx, id, "Afecta ${rutas.take(3).joinToString(", ")}", titulo) }
    }
    // Todos los buses en vía alrededor (del centro del mapa si lo mueves), cada 15 s, con su velocidad.
    val centroBuses = centroMapa?.takeIf { Ubicacion.enBogota(it.first, it.second) } ?: base
    val claveBuses = centroBuses?.let { "%.2f,%.2f".format(java.util.Locale.US, it.first, it.second) }
    var vivos by remember { mutableStateOf<Vehiculos?>(null) }
    LaunchedEffect(claveBuses, CapasMapa.buses || CapasMapa.trafico) {
        val c = centroBuses ?: return@LaunchedEffect
        if (!CapasMapa.buses && !CapasMapa.trafico) { vivos = null; return@LaunchedEffect }
        // Con la portada delante no se ven los buses del mapa: basta la primera lectura.
        while (true) { esperarSinTapa(); if (vivos != null) esperarSinPortada(); runCatching { Api.vehiculos(c.first, c.second, 1800) }.onSuccess { n ->
            // Una instancia nueva del servidor aún no ha medido velocidades: se conserva la última medición.
            val previo = vivos
            vivos = if (n.traffic.level == null && previo?.traffic?.level != null) n.copy(traffic = previo.traffic) else n
        }; delay(20_000) }
    }
    // Tráfico de TomTom (si el servidor tiene la clave): calles coloreadas e incidentes; si no, el de los buses.
    var incid by remember { mutableStateOf<Incidentes?>(null) }
    LaunchedEffect(CapasMapa.trafico) { if (CapasMapa.trafico) while (true) { esperarSinTapa(); runCatching { Api.incidentes() }.onSuccess { incid = it }; delay(if (incid == null) 15_000 else 10 * 60_000) } }
    val tomtom = incid?.source != null
    val incidCerca = remember(incid, base) { base?.let { b -> incid?.incidents.orEmpty().filter { Ubicacion.metros(it.lat to it.lon, b) < 2500 } }.orEmpty() }
    var tocado by remember { mutableStateOf<String?>(null) }
    var siguiendo by remember { mutableStateOf(false) }
    val busesMapa = if (CapasMapa.buses && vivos?.feed?.enVivo == true) vivos!!.buses else emptyList()
    val bus = busesMapa.firstOrNull { it.id == tocado }
    LaunchedEffect(bus == null) { if (bus == null) siguiendo = false }
    // Próximas salidas de los paraderos más cercanos, juntas por ruta (como la app Transit).
    var salidas by remember { mutableStateOf<List<Pair<Stop, Arrival>>?>(null) }
    // El estado del feed en vivo sale de lo que ya se consulta (los buses o los paraderos cercanos); /health solo se
    // pide mientras ninguna de las dos lo trae.
    var feedParaderos by remember { mutableStateOf<Feed?>(null) }
    // Una sola consulta liviana trae las llegadas de los cinco paraderos más cercanos y las de tus guardados.
    var llegadas by remember { mutableStateOf<Map<String, List<Arrival>>>(emptyMap()) }
    var fallaLlegadas by remember { mutableStateOf(false) }
    val pedidos = cerca.orEmpty().take(5).map { it.id }
    val idsGuardados = Guardados.paraderos.map { it.id }
    LaunchedEffect(cerca == null) { if (cerca == null) salidas = null }
    LaunchedEffect(cerca == null, pedidos, idsGuardados) {
        val lista = cerca?.take(5)
        if (lista != null && lista.isEmpty()) salidas = emptyList()
        val ids = (pedidos + idsGuardados).distinct()
        if (ids.isEmpty()) return@LaunchedEffect
        // Los guardados no dependen de saber dónde estás, pero si la ubicación está por llegar se piden juntos.
        if (lista == null && Ubicacion.permiso) delay(4_000)
        while (true) {
            esperarSinTapa()
            runCatching { ids.chunked(20).map { Api.llegadas(it) } }.onFailure { if (it is CancellationException) throw it; fallaLlegadas = true }.onSuccess { r ->
                fallaLlegadas = false
                feedParaderos = r.first().feed
                // Un paradero que ya no existe no viene en la respuesta: queda sin buses, no «cargando».
                val porId = ids.associateWith { emptyList<Arrival>() } + r.flatMap { it.stops }.associate { it.id to it.arrivals }
                llegadas = porId
                if (lista != null) salidas = lista.flatMap { s -> porId[s.id].orEmpty().map { s to it } }.filter { (it.second.minutes ?: 999) <= 60 }.groupBy { it.second.code }.values
                    .map { g -> g.minWith(compareBy({ it.second.minutes ?: 999 }, { it.first.distanceM ?: 9e9 })) }
                    .sortedWith(compareBy({ (it.first.distanceM ?: 0.0) / 80 + (it.second.minutes ?: 99) }))
            }
            delay(if (feedParaderos == null || (lista != null && salidas == null)) 8_000 else 30_000)
        }
    }
    var feedSalud by remember { mutableStateOf<Feed?>(null) }
    val sinFeed = vivos == null && feedParaderos == null
    LaunchedEffect(sinFeed) { if (sinFeed) while (true) { esperarSinTapa(); runCatching { Api.salud().feed }.onSuccess { feedSalud = it }; delay(60_000) } }
    val feed = vivos?.feed ?: feedParaderos ?: feedSalud
    val gpsApagado = Ubicacion.permiso && yo == null && !Ubicacion.gpsEncendido(ctx)
    val saludo = when (LocalTime.now().hour) { in 5..11 -> "Buenos días"; in 12..18 -> "Buenas tardes"; else -> "Buenas noches" }
    // Lo que más importa al abrir: el próximo bus que sale cerca de ti.
    // Con los minutos al día: sin red siguen bajando y los que ya habrían pasado se van.
    val sal = salidas?.let { l -> if ((feedParaderos?.minutos ?: 0) <= 0) l else l.mapNotNull { (s, a) -> a.alDia(feedParaderos)?.let { s to it } } }
    val proximo = sal?.filter { p -> p.second.minutes != null }?.minByOrNull { p -> p.second.minutes!! }
    val feedSalidas = feedParaderos ?: feed
    val lejos = centroMapa.let { c -> c != null && Ubicacion.enBogota(c.first, c.second) && (base == null || Ubicacion.metros(c, base) > 350) }

    val estadoPagina = rememberEstadoPagina()
    // Tocar Cerca estando en Cerca: cierra el mapa o sube al comienzo.
    val vuelve = rememberCoroutineScope()
    AlTocarPestana { if (estadoPagina.mapaGrande) estadoPagina.mapaGrande = false else vuelve.launch { estadoPagina.lista.subir() } }
    SideEffect { MapaAbierto.enCerca = estadoPagina.mapaGrande }
    DisposableEffect(Unit) { onDispose { MapaAbierto.enCerca = false } }
    // Lo que dice la portada, y si ya vale la pena leerla.
    val pideUbicacion = { pedir.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
    val portada = datoPortada(proximo, feedSalidas, zona != null, abrir) ?: when {
        base == null && !Ubicacion.permiso -> DatoPortada(saludo, "activa tu ubicación y te digo qué bus te llega") { pideUbicacion() }
        base == null && gpsApagado -> DatoPortada(saludo, "tu ubicación está apagada")
        base == null && yo != null -> DatoPortada(saludo, "estás fuera de Bogotá")
        error && cerca == null -> DatoPortada(saludo, "no pudimos cargar los paraderos") { intento++ }
        cerca?.isEmpty() == true -> DatoPortada(saludo, "no hay paraderos cerca de aquí")
        sal != null && sal.isEmpty() -> DatoPortada("Sin buses", if (feedSalidas?.viejo == true) "los últimos datos ya vencieron" else if (zona != null) "en la próxima hora en esta zona" else "en la próxima hora cerca de ti")
        sal == null && fallaLlegadas -> DatoPortada(saludo, "no pudimos ver los buses, seguimos intentando")
        else -> null
    }
    SideEffect { PortadaRutas.dato = portada ?: DatoPortada(saludo, "buscando tu próximo bus"); PortadaRutas.listo = portada != null }
    val buscarAqui = { Tacto.alternar(true); zona = centroMapa; cerca = null; centroMapa = null }
    var capas by remember { mutableStateOf(false) }
    val nBuses = vivos?.takeIf { it.feed.enVivo }?.buses?.size ?: 0
    MapaConPagina(
        titulo = if (zona != null) "En esta zona" else "Cerca de ti",
        estado = estadoPagina,
        altoMapa = 190.dp,
        acciones = { BotonCapas(capas, { capas = it }, sobreMapa = true, lejos = lejos, buscarAqui = { buscarAqui() }) { estadoPagina.mapaGrande = false; abrir(Capa.MapaOffline) } },
        finLista = FinLista,
        // Con el mapa abierto la barra se va; lo que flote (el viaje en curso) queda debajo de la tarjeta del mapa.
        margenAbajo = SobreBarraFlota.alto.let { if (it > 0.dp) it + 8.dp else it },
        fijo = bus?.let { b -> { TarjetaBus(b, siguiendo, { siguiendo = !siguiendo; Tacto.alternar(siguiendo) }, verRuta = b.routeId?.let { r -> { abrir(Capa.Ruta(r)) } }) { tocado = null } } },
        mapa = { pedido ->
            // La posición exacta solo aquí: un fix nuevo recompone el mapa, no la pestaña.
            // Volver a donde estás deja de mirar la otra zona: los buses y el tráfico son otra vez los de aquí.
            LaunchedEffect(pedido) { if (pedido > 0) { centroMapa = null; if (zona != null && punto != null) { zona = null; cerca = null; intento++ } } }
            val exacto = Ubicacion.actual?.takeIf { Ubicacion.enBogota(it.first, it.second) }
            Mapa(
                Modifier.fillMaxSize(), principal = true, centro = base ?: Ubicacion.BOGOTA, zoom = if (base != null) 15.5 else 11.5,
                puntos = cerca.orEmpty().take(25).map { PuntoMapa(it.id, it.lat, it.lon, it.kind == "station") }, yo = exacto,
                encuadrar = if (zona != null) emptyList() else listOfNotNull(punto) + cerca.orEmpty().take(6).map { it.lat to it.lon },
                alTocarPunto = { id -> abrir(Capa.Paradero(id)) },
                alMover = { c -> centroMapa = c },
                buses = busesMapa,
                trafico = CapasMapa.trafico && !tomtom && vivos?.feed?.enVivo == true,
                flujo = CapasMapa.trafico && tomtom,
                incidentes = if (CapasMapa.trafico) incid?.incidents.orEmpty() else emptyList(),
                alTocarBus = { tocado = it; Tacto.tic() },
                resaltado = tocado,
                seguir = null, seguirId = if (siguiendo) bus?.id else null, alSoltar = { siguiendo = false },
                pedido = pedido, centrarEn = exacto,
            )
        },
        sobreMapa = { CapasDelMapa(sobreMapa = true, 0) },
        pieMapa = {
            Lista(listOf(
                proximo?.let { (s, a) -> { Fila(a.name.ifBlank { s.name }, s.name, marca = { Insignia(codigoVisible(a.code, a.name), a.system) }, derecha = { Minutos(a, feedSalidas?.enVivo == true) }) { abrir(Capa.Paradero(s.id)) } } },
                { Fila("Buscar en esta zona", if (lejos) "Los paraderos de donde moviste el mapa" else "Mueve el mapa a donde quieras ver", Icons.Rounded.Search, acento = lejos) { if (lejos) buscarAqui() else Avisos.mostrar("Mueve el mapa primero") } },
            ))
        },
        cabecera = {
            item("saludo") {
                Column(Modifier.padding(horizontal = Margen).padding(bottom = 14.dp)) {
                    Row(Modifier.heightIn(min = 48.dp).padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconoPortada()
                        Column(Modifier.weight(1f).padding(horizontal = 11.dp).entra(0)) {
                            Text(saludo.uppercase(), style = LectorType.Eyebrow, color = LectorColors.Etiqueta)
                            EstadoDatos(feed, Modifier.padding(top = 3.dp))
                        }
                        Box(Modifier.entra(0).offset(x = 3.dp)) { BotonCapas(capas && !estadoPagina.mapaGrande, { capas = it }, sobreMapa = false, lejos = lejos, buscarAqui = { buscarAqui() }) { abrir(Capa.MapaOffline) } }
                    }
                    Column(Modifier.entra(1).padding(horizontal = 3.dp)) {
                        if (proximo != null) TituloProximo(proximo.first, proximo.second, vivos?.takeIf { it.feed.enVivo }?.buses.orEmpty(), feedSalidas)
                        else Text(if (zona != null) "Paraderos en esta zona" else "Rutas cerca de ti", style = LectorType.Frase, color = LectorColors.Text, modifier = Modifier.semantics { heading() })
                    }
                }
            }
        },
        bajoMapa = proximo?.let { (s, a) -> {
            val vivo = feedSalidas?.enVivo == true && a.basis != "scheduled"
            BloqueProximo(
                codigoVisible(a.code, a.name), a.system, a.name.ifBlank { s.name }, a.minutes, vivo,
                if (vivo) "En vivo" else if (feedSalidas?.viejo == true) "Último dato, hace ${feedSalidas.minutos} min" else "Según horario", if (vivo) LectorColors.Bien else LectorColors.Muted,
                detalle = s.name, alTocar = { abrir(Capa.Paradero(s.id)) },
            )
        } },
        contenido = {
            item("capas") { Box(Modifier.entra(3).padding(top = 7.dp)) { CapasDelMapa(sobreMapa = false, nBuses) } }
            item("destino") {
                Column(Modifier.entra(4).padding(top = 3.dp)) {
                    // «¿Para dónde vas?»: abre Ir con el destino ya en edición (como la barra de Google Maps o Moovit).
                    BuscadorDestino { Planeador.editarDestino = true; abrir(Capa.IrA) }
                    AccesosDestino(abrir)
                }
            }
            if (Vigia.esperas.isNotEmpty()) item("esperas") { EsperasActivas() }
            item("avisos") {
                val nivel = vivos?.traffic?.level
                Lista(modifier = Modifier.entra(5).padding(top = 10.dp), filas = buildList {
                    if (tuyas.isNotEmpty()) add {
                        Fila("Hay cambios en tus rutas", icono = Icons.Rounded.Campaign, acento = true, bajo = {
                            tuyas.take(3).forEach { (_, titulo, rutas) -> Text("${codigoVisible(rutas.first())}, $titulo", style = LectorType.Label, color = LectorColors.Muted, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp)) }
                        }) { abrir(Capa.Novedades) }
                    }
                    add { FilaAbordaje() }
                    add { val saldo = UltimoSaldo.saldo; Fila("Tarjeta TuLlave", if (saldo != null) "Último saldo ${pesos(saldo)}" else "Acércala al celular para ver el saldo", Icons.Rounded.Contactless) { abrir(Capa.Tarjeta) } }
                    add {
                        val t = vivos?.traffic
                        Fila(
                            when (nivel) { "fluido" -> "Las vías van fluidas"; "moderado" -> "Tráfico moderado cerca"; "lento" -> "Hay trancón cerca"; else -> "Estado de las vías" },
                            if (t?.kmh != null) "Los buses van a ${t.kmh} km/h" + (t.slow.firstOrNull { it.level == "lento" }?.near?.takeIf { it.isNotBlank() }?.let { ", lento en $it" } ?: "") else "Medido con los buses en vivo",
                            Icons.Rounded.Traffic, tinte = if (nivel == null) null else letraTrafico(nivel),
                            bajo = if (incidCerca.isEmpty()) null else { { incidCerca.take(2).forEach { i ->
                                Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(letraIncidente(i.kind, i.magnitude))); Spacer(Modifier.width(7.dp))
                                    Text(textoIncidente(i), style = LectorType.Label, color = LectorColors.Muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                }
                            } } },
                        ) { abrir(Capa.Vias) }
                    }
                    if (novedades > 0) add { Fila("$novedades novedad${if (novedades > 1) "es" else ""} del sistema", "Desvíos y cierres", Icons.Rounded.Warning) { abrir(Capa.Novedades) } }
                })
            }
            if (base != null && cerca?.isNotEmpty() == true) {
                if (sal == null) { item("sal-t") { Seccion("Salen cerca de ti") }; item("sal-c") { CargandoFilas(3) } }
                else if (sal.isEmpty()) { item("sal-t") { Seccion("Salen cerca de ti") }; item("sal-v") { Text(if (feedSalidas?.viejo == true) "Los datos que teníamos ya vencieron. Se actualizan apenas haya conexión." else "No hay salidas en la próxima hora en los paraderos cercanos.", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = Margen + 5.dp)) } }
                else {
                    val (tm, sitp) = sal.partition { esTransMilenio(it.second.system) }
                    if (tm.isNotEmpty()) item("sal-tm") { GrupoSalidas("Salen cerca de ti", "TransMilenio", tm, feedParaderos?.enVivo == true, abrir) }
                    if (sitp.isNotEmpty()) item("sal-sitp") { GrupoSalidas(if (tm.isEmpty()) "Salen cerca de ti" else "SITP", if (tm.isEmpty()) "SITP" else "En la calle", sitp, feedParaderos?.enVivo == true, abrir) }
                }
            }
            if (Guardados.paraderos.isNotEmpty()) {
                item("guardados-t") { Seccion("Tus paraderos") }
                itemsIndexed(Guardados.paraderos, key = { i, g -> "g$i-${g.id}" }) { i, g -> TramoLista(i, Guardados.paraderos.size) { FilaGuardado(g, llegadas[g.id]?.alDia(feedParaderos), feedParaderos) { abrir(Capa.Paradero(g.id)) } } }
            }
            if (zona != null) item("zona") {
                Box(Modifier.padding(horizontal = Margen).padding(top = 14.dp)) { ChipSel("Viendo otra zona, volver a donde estoy", false, Icons.Rounded.MyLocation, accion = true) { zona = null; cerca = null; intento++ } }
            }
            when {
                base == null && !Ubicacion.permiso -> item("permiso") {
                    Tarjeta(Modifier.padding(horizontal = Margen).padding(top = 16.dp)) {
                        CuadroIcono(Icons.Rounded.MyLocation)
                        Spacer(Modifier.height(12.dp))
                        Text("Paraderos cerca de ti", style = LectorType.Fila, color = LectorColors.Text)
                        Text("Usamos tu ubicación solo para esto y sale del teléfono redondeada a una cuadra. También puedes mover el mapa y tocar «Buscar en esta zona».", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
                        BotonExpresivo("Usar mi ubicación", Icons.Rounded.NearMe, { pideUbicacion() }, Modifier.fillMaxWidth(), estilo = EstiloBoton.RELLENO)
                    }
                }
                base == null && gpsApagado -> item("gps") {
                    Vacio("Tu ubicación está apagada", "Enciéndela o mueve el mapa y toca «Buscar en esta zona».", "Abrir ajustes") {
                        runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                    }
                }
                base == null && yo != null -> item("fuera") { Vacio("Estás fuera de Bogotá", "Mueve el mapa a Bogotá o busca en la lupa.") }
                base == null -> item("buscando") { Seccion("Buscando dónde estás…"); CargandoFilas(3) }
                error && cerca == null -> item("error") { Vacio("No pudimos cargar los paraderos", "Revisa tu conexión.", "Reintentar") { intento++ } }
                cerca == null -> item("cargando") { Seccion(if (zona != null) "En esta zona" else "Paraderos cerca"); CargandoFilas() }
                cerca!!.isEmpty() -> item("vacio") { Vacio("No hay paraderos aquí", "Prueba moviendo el mapa.") }
                else -> {
                    item("lista-t") { Seccion(if (zona != null) "Paraderos en esta zona" else "Paraderos cerca") }
                    val lista = cerca.orEmpty()
                    // Sin guardar todavía el de donde estás, se ofrece aquí mismo: así sus buses salen al abrir la app.
                    val masCerca = lista.firstOrNull()?.takeIf { zona == null && !Guardados.esParadero(it.id) }
                    val n = lista.size + (if (masCerca != null) 1 else 0) + 1
                    itemsIndexed(lista, key = { i, x -> "c$i-" + x.id }) { i, s -> TramoLista(i, n, Modifier.revelar("c" + s.id)) { FilaParadero(s, { abrir(Capa.Paradero(s.id)) }) } }
                    if (masCerca != null) item("guardar") { TramoLista(lista.size, n) { Fila("Guardar este paradero", masCerca.name, Icons.Rounded.StarBorder) { Tacto.alternar(true); Guardados.alternar(masCerca); Avisos.mostrar("${masCerca.name} guardado. Lo ves en Tus paraderos.") } } }
                    item("mas-zona") { TramoLista(n - 1, n) { Fila("Buscar en esta zona", "Mueve el mapa a donde quieras ver", Icons.Rounded.CenterFocusStrong) { estadoPagina.verMapa() } } }
                }
            }
        },
    )
}

/** El mapa de Cerca llena la pantalla: la barra se quita mientras tanto. */
object MapaAbierto { var enCerca by mutableStateOf(false) }

/** Atiende otro toque en la pestaña donde ya estás. */
@Composable
fun AlTocarPestana(hacer: () -> Unit) {
    val visto = remember { intArrayOf(TocarPestana.otraVez) }
    LaunchedEffect(TocarPestana.otraVez) { if (TocarPestana.otraVez != visto[0]) { visto[0] = TocarPestana.otraVez; hacer() } }
}

/** Sube al comienzo; desde muy abajo, primero salta cerca. */
suspend fun androidx.compose.foundation.lazy.LazyListState.subir() {
    if (firstVisibleItemIndex > 6) scrollToItem(6)
    if (Mov.reducido) scrollToItem(0) else animateScrollToItem(0)
}

/** El botón de capas con su menú: qué se pinta en el mapa, buscar en otra zona y el mapa sin conexión. */
@Composable
private fun BotonCapas(abierto: Boolean, alAbrir: (Boolean) -> Unit, sobreMapa: Boolean, lejos: Boolean, buscarAqui: () -> Unit, sinConexion: () -> Unit) {
    Box {
        Esfera(Icons.Rounded.Layers, "Capas del mapa", { Tacto.tic(); alAbrir(true) }, sobreMapa = sobreMapa)
        MenuShiori(abierto, { alAbrir(false) }) {
            OpcionMenu(Icons.Rounded.DirectionsBus, "Buses en vivo", CapasMapa.buses) { CapasMapa.buses = !CapasMapa.buses }
            OpcionMenu(Icons.Rounded.Traffic, "Tráfico", CapasMapa.trafico) { CapasMapa.trafico = !CapasMapa.trafico }
            Box(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth().height(1.dp).background(LectorColors.Linea))
            if (lejos) OpcionMenu(Icons.Rounded.Search, "Buscar en esta zona") { alAbrir(false); buscarAqui() }
            OpcionMenu(Icons.Rounded.Download, "Mapa sin conexión") { alAbrir(false); sinConexion() }
        }
    }
}

/** Una opción de menú de 48, con visto si está encendida ([marcada] nulo: solo se toca). */
@Composable
fun OpcionMenu(icono: ImageVector, texto: String, marcada: Boolean? = null, onClick: () -> Unit) {
    Row(
        Modifier.widthIn(min = 226.dp).height(48.dp).clip(SuaveShape(18.dp)).background(if (marcada == true) LectorColors.Resalte else Color.Transparent)
            .semantics(mergeDescendants = true) { if (marcada != null) { role = Role.Checkbox; toggleableState = androidx.compose.ui.state.ToggleableState(marcada) } else role = Role.Button }
            .resaltable(radio = 18.dp, margenX = 0.dp) { Tacto.tic(); onClick() }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icono, null, tint = LectorColors.Muted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(texto, style = LectorType.Fila, color = LectorColors.Text, modifier = Modifier.weight(1f, fill = false))
        if (marcada == true) { Spacer(Modifier.weight(.01f)); Spacer(Modifier.width(12.dp)); Icon(Icons.Rounded.Check, null, tint = LectorColors.Text, modifier = Modifier.size(18.dp)) }
    }
}

/** «¿Te subiste a un bus?»: dice que está pendiente, o enciende la detección si estaba apagada en Ajustes. */
@Composable
private fun FilaAbordaje() {
    val ctx = LocalContext.current
    val activo = co.saerling.rutas.data.Abordaje.activo
    Fila("¿Te subiste a un bus?", if (activo) "Apenas vayas en uno te digo cuál y te guío" else "Enciéndelo y te digo en cuál vas", Icons.Rounded.DirectionsBus) {
        if (!activo) { co.saerling.rutas.data.Abordaje.activar(ctx, true); Tacto.alternar(true) }
        Avisos.mostrar("Pendiente: al ir en un bus te pregunto dónde te bajas")
    }
}

/** Lo que la portada dice del próximo bus, con lo que se sabe de él: en vivo no se aclara nada; si es de horario o viejo, sí. */
private fun datoPortada(proximo: Pair<Stop, Arrival>?, feed: Feed?, otraZona: Boolean, abrir: (Capa) -> Unit): DatoPortada? {
    val (s, a) = proximo ?: return null
    val min = a.minutes ?: return null
    val codigo = codigoVisible(a.code, a.name)
    val vivo = feed?.enVivo == true && a.basis != "scheduled"
    val aclara = if (vivo) "" else if (feed?.viejo == true) ", último dato de hace ${feed.minutos} min" else ", según horario"
    val abre = { abrir(Capa.Paradero(s.id)) }
    // «Ya llegó» solo si lo dice el bus en vivo; por horario, apenas «ya llega».
    if (min <= 0) return DatoPortada(if (vivo) "Ya llegó" else "Ya llega", "$codigo, ${s.name}$aclara", llego = vivo, alTocar = abre)
    val hacia = a.name.takeIf { it.isNotBlank() }?.let { "hacia $it" } ?: "en ${s.name}"
    return DatoPortada("$min min", (if (otraZona) "$codigo $hacia, en la zona que miras" else "tu $codigo $hacia") + aclara, alTocar = abre)
}

/**
 * La frase que abre Cerca: qué bus llega y en cuánto, en serif, y debajo hacia dónde va, desde dónde se toma y, si su
 * posición va en vivo, a qué distancia viene y a qué velocidad.
 */
@Composable
private fun TituloProximo(s: Stop, a: Arrival, buses: List<Bus>, feed: Feed?) {
    // Mismo criterio que el paradero: en vivo solo si el feed lo está y la llegada no es de horario.
    val vivo = feed?.enVivo == true && a.basis != "scheduled"
    val bus = if (!vivo) null else buses.filter { b -> b.code == a.code }.minByOrNull { b -> metrosEntre(b.lat to b.lon, s.lat to s.lon) }
        ?.takeIf { b -> metrosEntre(b.lat to b.lon, s.lat to s.lon) < 8000 }
    val min = a.minutes ?: 0
    Text(fraseSerif("Tu ${codigoVisible(a.code, a.name)} llega ", if (min <= 0) "ya" else "en $min min"), style = LectorType.Frase, color = LectorColors.Text,
        maxLines = 2, modifier = Modifier.semantics { heading() })
    val camino = listOfNotNull(a.name.takeIf { it.isNotBlank() }?.let { "Hacia $it" }, s.name, s.distanceM?.let { m -> "${(m / 80).toInt().coerceAtLeast(1)} min a pie" }).joinToString(", ")
    val viene = bus?.let { b ->
        val m = metrosEntre(b.lat to b.lon, s.lat to s.lon)
        val donde = if (m < 1000) "a ${(m / 10).toInt() * 10} m" else "a ${"%.1f".format(m / 1000).replace('.', ',')} km"
        b.kmh?.takeIf { k -> k >= 1 }?.let { k -> "$donde y ${k.toInt()} km/h" } ?: donde
    }
    Text("$camino. ${if (vivo) listOfNotNull("En vivo", viene).joinToString(", ") else if (feed?.viejo == true) "Último dato, hace ${feed.minutos} min" else "Según horario"}.", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 5.dp))
}

/** Lo que se pinta sobre el mapa: buses en vivo y tráfico; y cuántos buses hay alrededor. */
@Composable
private fun CapasDelMapa(sobreMapa: Boolean, cuantos: Int) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Margen), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        ChipSel("Buses en vivo", CapasMapa.buses, null, sobreMapa) { CapasMapa.buses = !CapasMapa.buses }
        ChipSel("Tráfico", CapasMapa.trafico, null, sobreMapa) { CapasMapa.trafico = !CapasMapa.trafico }
        if (cuantos > 0) Row(Modifier.height(48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.DirectionsBus, null, tint = LectorColors.Muted, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(6.dp))
            Text("$cuantos buses cerca", style = LectorType.Body, color = LectorColors.Muted, maxLines = 1)
        }
    }
}

/** El campo de Cerca, «¿Para dónde vas?»: al tocarlo abre Ir con el destino en edición. */
@Composable
private fun BuscadorDestino(alTocar: () -> Unit) {
    Row(
        Modifier.padding(horizontal = Margen).fillMaxWidth().height(50.dp).papel(25.dp)
            .semantics(mergeDescendants = true) { role = Role.Button }
            .pressable { Tacto.tic(); alTocar() }.padding(horizontal = 17.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = LectorColors.Muted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(11.dp))
        Text("¿Para dónde vas?", style = LectorType.Fila.copy(fontWeight = FontWeight.Normal), color = LectorColors.Muted, maxLines = 1)
    }
}

/** Casa, Trabajo y los últimos destinos bajo el campo: un toque y ya planea el viaje en Ir. Los que faltan, se agregan ahí. */
@Composable
private fun AccesosDestino(abrir: (Capa) -> Unit) {
    val casa = Guardados.casa
    val trabajo = Guardados.trabajo
    val recientes = Guardados.recientes.filter { r -> r.id != casa?.id && r.id != trabajo?.id }.take(3)
    fun ir(p: Place?, cual: String) { Tacto.tic(); if (p != null) Planeador.hasta = p else Planeador.editar = cual; abrir(Capa.IrA) }
    Row(Modifier.padding(top = 5.dp).horizontalScroll(rememberScrollState()).padding(horizontal = Margen), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        ChipSel("Casa", false, Icons.Rounded.Home, accion = true) { ir(casa, "casa") }
        ChipSel("Trabajo", false, Icons.Rounded.Work, accion = true) { ir(trabajo, "trabajo") }
        recientes.forEach { r -> ChipSel(r.name.let { n -> if (n.length > 24) n.take(23) + "…" else n }, false, Icons.Rounded.History, accion = true) { ir(r, "hasta") } }
    }
}

/** Un grupo de salidas (SITP o TransMilenio): cada ruta una vez, con el paradero donde tomarla y cuánto falta. */
@Composable
private fun GrupoSalidas(titulo: String, detalle: String, lista: List<Pair<Stop, Arrival>>, feedVivo: Boolean, abrir: (Capa) -> Unit) {
    var todas by remember { mutableStateOf(false) }
    Column {
        Seccion(titulo, detalle, accion = if (lista.size > 5) (if (todas) "Ver menos" else "Ver las ${lista.size}") to { todas = !todas } else null)
        Lista((if (todas) lista else lista.take(5)).map { (s, a) -> {
            Fila(
                a.name.ifBlank { a.code }, listOfNotNull(s.name, s.distanceM?.let { "${(it / 80).toInt().coerceAtLeast(1)} min a pie" }).joinToString(", "),
                marca = { Insignia(codigoVisible(a.code, a.name), a.system) }, derecha = { Minutos(a, feedVivo) },
            ) { abrir(Capa.Paradero(s.id)) }
        } }, sangria = 76.dp)
    }
}

/** Los buses que estás esperando (campana): cuánto les falta y cómo quitarlos. */
@Composable
fun EsperasActivas() {
    val ctx = LocalContext.current
    Column {
        Seccion("Te avisamos cuando lleguen")
        Lista(Vigia.esperas.toList().map { e -> {
            Fila(e.nombre, Vigia.faltan[e.clave]?.let { "Llega en $it min, avisamos a los ${e.antes}" } ?: "Consultando…", marca = { Insignia(codigoVisible(e.codigo), e.sistema) }, derecha = {
                Box(Modifier.size(48.dp).offset(x = 6.dp).clip(androidx.compose.foundation.shape.CircleShape).pressable { Tacto.alternar(false); Vigia.quitar(ctx, e.clave); Avisos.mostrar("Ya no te avisamos del ${codigoVisible(e.codigo)}") }, Alignment.Center) {
                    Icon(Icons.Rounded.NotificationsOff, "Ya no me avises del ${codigoVisible(e.codigo)}", tint = LectorColors.Muted, modifier = Modifier.size(20.dp))
                }
            })
        } }, sangria = 76.dp)
    }
}

/** Si los datos van en vivo, bajo el saludo. */
@Composable
private fun EstadoDatos(feed: Feed?, modifier: Modifier = Modifier) {
    Row(modifier.heightIn(min = 17.dp), verticalAlignment = Alignment.CenterVertically) {
        if (feed == null) return@Row
        if (feed.enVivo) PuntoVivo(7.dp) else Icon(Icons.Rounded.Schedule, null, tint = LectorColors.Muted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (feed.enVivo) "En vivo" else if (feed.viejo) "Último dato, hace ${feed.minutos} min" else "Según horario, sin datos en vivo", style = LectorType.Label, color = LectorColors.Muted, maxLines = 1)
    }
}

/** Un paradero guardado en Cerca, con los próximos buses que lo tocan. */
@Composable
private fun FilaGuardado(g: ParaderoGuardado, llegadas: List<Arrival>?, feed: Feed?, onClick: () -> Unit) {
    val proximos = llegadas.orEmpty().take(2)
    Fila(
        g.nombre, if (proximos.isEmpty()) (if (llegadas == null) "Cargando…" else if (feed?.viejo == true) "Datos vencidos, esperando conexión" else "Sin buses próximos") else null,
        if (g.estacion) Icons.Rounded.Train else Icons.Rounded.DirectionsBus, onClick = onClick,
        derecha = proximos.firstOrNull()?.let { a -> { Minutos(a, feed?.enVivo == true) } },
        bajo = if (proximos.isEmpty()) null else { {
            Text(proximos.joinToString(", ") { a -> codigoVisible(a.code, a.name) + (a.minutes?.let { m -> if (m <= 0) " llegando" else " en $m min" } ?: "") }, style = LectorType.Label, color = LectorColors.Muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
        } },
    )
}

// ───────────────────────────────────────── Ir (planeador) ─────────────────────────────────────────

/** Estado del planeador: sobrevive al cambiar de pestaña. */
object Planeador {
    var desde by mutableStateOf<Place?>(null)
    var hasta by mutableStateOf<Place?>(null)
    var dentroDe by mutableIntStateOf(0)
    /** Franja del día elegida (mañana, tarde, noche); null si se eligió ahora o en X min. */
    var franja by mutableStateOf<String?>(null)
    var llegarA by mutableStateOf(false)
    var claveRes: String? = null
    var accesible by mutableStateOf(false)
    var menosTransbordos by mutableStateOf(false)
    var resultado by mutableStateOf<PlanResult?>(null)
    var orden by mutableIntStateOf(0)
    var cargandoMas by mutableStateOf(false)
    /** 0 todas, 1 solo SITP, 2 con TransMilenio. */
    var tipo by mutableIntStateOf(0)
    /** Páginas extra pedidas solas para esta búsqueda. */
    var paginas = 0
    /** Pide abrir Ir con el campo de destino en edición (la píldora «¿Para dónde vas?» de Cerca). */
    var editarDestino by mutableStateOf(false)
    /** Pide abrir Ir buscando la dirección de «casa» o «trabajo» (cuando todavía no la has guardado). */
    var editar by mutableStateOf<String?>(null)
    /** Súbelo para volver a planear con lo mismo (p. ej. «Ver próximas salidas» cuando el bus ya salió). */
    var refrescar by mutableIntStateOf(0)
}

@Composable
fun IrScreen(abrir: (Capa) -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Ubicacion.empezar(ctx) }
    var editando by remember { mutableStateOf<String?>(if (Planeador.hasta == null || Planeador.editarDestino) "hasta" else null) }
    LaunchedEffect(Planeador.editarDestino) { if (Planeador.editarDestino) { editando = "hasta"; Planeador.editarDestino = false } }
    LaunchedEffect(Planeador.editar) { Planeador.editar?.let { editando = it; Planeador.editar = null } }
    var texto by remember { mutableStateOf("") }
    var lugares by remember { mutableStateOf<List<Place>?>(null) }
    var cargando by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    // La posición a ~15 m: cada lectura del GPS ya no recompone la pestaña entera.
    val aqui by remember { derivedStateOf { Ubicacion.actual?.let(::aCuadricula) } }
    val origen = Planeador.desde?.let { it.lat to it.lon } ?: aqui
    val escena = rememberCoroutineScope()

    LaunchedEffect(texto) {
        if (texto.trim().length < 2) { lugares = null; return@LaunchedEffect }
        delay(250)
        lugares = runCatching { Api.lugares(texto.trim(), origen?.first, origen?.second) }.getOrElse { if (it is CancellationException) throw it; null }
    }
    val hasta = Planeador.hasta
    var intento by remember { mutableIntStateOf(0) }
    LaunchedEffect(hasta?.id, Planeador.desde?.id) { val k = "${hasta?.id}|${Planeador.desde?.id}"; if (Planeador.claveRes != k) { Planeador.resultado = null; Planeador.claveRes = k; Planeador.paginas = 0 } }
    LaunchedEffect(origen?.let { "%.3f,%.3f".format(it.first, it.second) }, hasta?.id, Planeador.dentroDe, Planeador.llegarA, Planeador.accesible, Planeador.menosTransbordos, editando, intento, Planeador.refrescar) {
        if (editando != null || hasta == null || origen == null) return@LaunchedEffect
        cargando = true; error = false
        val hora = if (Planeador.dentroDe > 0) java.time.OffsetDateTime.now().plusMinutes(Planeador.dentroDe.toLong()).toString() else null
        try {
            runCatching { Api.plan(origen, hasta.lat to hasta.lon, hora, Planeador.llegarA, Planeador.accesible, Planeador.menosTransbordos) }
                // Una búsqueda cancelada (cambiaste el destino o una opción) no es un error: se relanza y no pinta nada.
                .onFailure { if (it is CancellationException) throw it; error = true }
                .onSuccess { r ->
                    // Por si el destino cambió mientras llegaba la respuesta: no se muestra un plan viejo.
                    if (Planeador.hasta?.id == hasta.id) { Planeador.paginas = 0; Planeador.resultado = nombrar(r, Planeador.desde?.name ?: "Tu ubicación", hasta.name) }
                }
        } finally { if (isActive) cargando = false } // la búsqueda cancelada no apaga el indicador de la nueva
    }

    fun elegir(p: Place, cual: String) {
        Tacto.tic()
        when (cual) {
            "casa" -> { Guardados.ponerCasa(p); Avisos.mostrar("Guardado como casa") }
            "trabajo" -> { Guardados.ponerTrabajo(p); Avisos.mostrar("Guardado como trabajo") }
            "desde" -> { Guardados.recordar(p); Planeador.desde = p }
            else -> { Guardados.recordar(p); Planeador.hasta = p }
        }
        editando = null; texto = ""
    }

    fun cargarMas() {
        val r = Planeador.resultado ?: return
        val o = origen ?: return
        val h = hasta ?: return
        val cursor = r.next ?: return
        val clave = Planeador.claveRes
        Planeador.cargandoMas = true
        escena.launch {
            try {
                runCatching { Api.plan(o, h.lat to h.lon, if (Planeador.dentroDe > 0) java.time.OffsetDateTime.now().plusMinutes(Planeador.dentroDe.toLong()).toString() else null, Planeador.llegarA, cursor = cursor, accesible = Planeador.accesible, menosTransbordos = Planeador.menosTransbordos) }
                    .onSuccess { mas ->
                        // Más opciones de una búsqueda vieja (cambió el destino o el origen): se descartan.
                        val actual = Planeador.resultado
                        if (Planeador.claveRes == clave && actual != null) {
                            val n = nombrar(mas, Planeador.desde?.name ?: "Tu ubicación", h.name)
                            Planeador.resultado = actual.copy(itineraries = (actual.itineraries + n.itineraries).distinctBy { x -> x.id }, next = n.next)
                        }
                    }
                    .onFailure { if (it is CancellationException) throw it; Avisos.mostrar("No pudimos cargar más opciones") }
            } finally { Planeador.cargandoMas = false }
        }
    }

    // Atrás con el buscador de lugares abierto: primero lo cierra.
    BackHandler(editando != null) { editando = null; texto = "" }

    // Se piden solas hasta 3 páginas más, para ver todas las rutas posibles; después, con el botón.
    LaunchedEffect(Planeador.resultado?.next, editando) {
        if (editando == null && Planeador.resultado?.next != null && Planeador.paginas < 3 && !Planeador.cargandoMas) { Planeador.paginas++; cargarMas() }
    }

    val lista = androidx.compose.foundation.lazy.rememberLazyListState()
    AlTocarPestana { escena.launch { lista.subir() } }
    PaginaPestana("Ir", "¿A dónde vas?", estado = lista) {
        item("campos") {
            Box(Modifier.padding(horizontal = Margen)) {
                Column(Modifier.fillMaxWidth().papel().padding(6.dp)) {
                    CampoRuta(Icons.Rounded.MyLocation, "Desde", Planeador.desde?.name ?: "Tu ubicación", editando == "desde") { editando = if (editando == "desde") null else "desde" }
                    Box(Modifier.padding(start = 58.dp, end = 60.dp).fillMaxWidth().height(1.dp).background(LectorColors.Linea))
                    CampoRuta(Icons.Rounded.Place, "Hasta", hasta?.name ?: "Elige el destino", editando == "hasta", acento = true) { editando = if (editando == "hasta") null else "hasta" }
                }
                if (hasta != null) {
                    var vueltas by remember { mutableIntStateOf(0) }
                    val giro by androidx.compose.animation.core.animateFloatAsState(vueltas * 180f, androidx.compose.animation.core.spring(dampingRatio = .7f, stiffness = 300f), label = "giro")
                    Box(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(52.dp).clip(androidx.compose.foundation.shape.CircleShape).background(LectorColors.Card).padding(5.dp).clip(androidx.compose.foundation.shape.CircleShape).background(LectorColors.CardHigh).pressable {
                        Tacto.tic(); vueltas++; val d = Planeador.desde; Planeador.desde = hasta
                        Planeador.hasta = d ?: Ubicacion.actual?.let { Place("yo", "Tu ubicación", null, "place", it.first, it.second) }
                    }, Alignment.Center) { Icon(Icons.Rounded.SwapVert, "Cambiar origen y destino", tint = LectorColors.Text, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = giro }) }
                }
            }
        }
        val e = editando
        if (e != null) {
            item("buscar") {
                Box(Modifier.padding(horizontal = Margen).padding(top = 10.dp)) {
                    CampoBusqueda(texto, { texto = it }, when (e) { "casa" -> "Busca tu casa"; "trabajo" -> "Busca tu trabajo"; else -> "Lugar, dirección o estación" })
                }
            }
            if (texto.trim().length < 2) {
                item("sugeridos") {
                    Lista(modifier = Modifier.padding(top = 10.dp), filas = listOf(
                        if (e == "desde" && aqui != null) { { Fila("Tu ubicación", null, Icons.Rounded.MyLocation) { Planeador.desde = null; editando = null } } } else null,
                        if (e == "desde" || e == "hasta") { { val c = Guardados.casa; Fila("Casa", c?.name ?: "Agrega tu casa", Icons.Rounded.Home) { if (c != null) elegir(c, e) else editando = "casa" } } } else null,
                        if (e == "desde" || e == "hasta") { { val t = Guardados.trabajo; Fila("Trabajo", t?.name ?: "Agrega tu trabajo", Icons.Rounded.Work) { if (t != null) elegir(t, e) else editando = "trabajo" } } } else null,
                    ))
                }
                val rec = Guardados.recientes
                if (rec.isNotEmpty()) item("rec-t") { Seccion("Recientes", accion = "Borrar" to { borrarRecientes() }) }
                itemsIndexed(rec, key = { i, x -> "r$i-" + x.id }) { i, p -> TramoLista(i, rec.size) { Fila(p.name, p.area, Icons.Rounded.History) { elegir(p, e) } } }
            } else when (val l = lugares) {
                null -> item("c") { Spacer(Modifier.height(12.dp)); CargandoFilas(3) }
                else -> if (l.isEmpty()) item("n") { Vacio("Nada para «${texto.trim()}»") }
                    else { item("l-aire") { Spacer(Modifier.height(10.dp)) }; itemsIndexed(l, key = { i, x -> "l$i-" + x.id }) { i, p -> TramoLista(i, l.size, Modifier.revelar("l" + p.id)) { Fila(p.name, p.area, if (p.kind == "stop") Icons.Rounded.Train else Icons.Rounded.Place) { elegir(p, e) } } } }
            }
        } else if (hasta != null) {
            item("opciones") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Margen).padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    ChipSel("Ahora", Planeador.dentroDe == 0) { Planeador.dentroDe = 0; Planeador.franja = null; Planeador.llegarA = false }
                    listOf(15, 30, 60).forEach { m -> ChipSel(if (m < 60) "En $m min" else "En 1 h", Planeador.dentroDe == m && Planeador.franja == null) { Planeador.dentroDe = m; Planeador.franja = null } }
                    // Para planear el regreso o la salida de mañana sin abrir un reloj: mañana, tarde y noche.
                    franjas().forEach { f -> ChipSel(f.texto, Planeador.franja == f.id) { Planeador.franja = f.id; Planeador.dentroDe = f.minutos() } }
                    if (Planeador.dentroDe > 0) ChipSel("Llegar a esa hora", Planeador.llegarA) { Planeador.llegarA = !Planeador.llegarA }
                }
            }
            item("orden") {
                Segmentado(listOf("Mejor", "Rápido", "A pie", "Transbordos"), Planeador.orden, Modifier.padding(horizontal = Margen).padding(top = 5.dp),
                    dichos = listOf("Mejor", "Más rápido", "Menos a pie", "Menos transbordos")) { Planeador.orden = it }
            }
            item("tipo") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Margen).padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    ChipSel("Todas", Planeador.tipo == 0) { Planeador.tipo = 0 }
                    ChipSel("Solo SITP", Planeador.tipo == 1) { Planeador.tipo = 1 }
                    ChipSel("Con TransMilenio", Planeador.tipo == 2) { Planeador.tipo = 2 }
                    ChipSel("Accesible", Planeador.accesible) { Planeador.accesible = !Planeador.accesible }
                    ChipSel("Máximo 1 transbordo", Planeador.menosTransbordos) { Planeador.menosTransbordos = !Planeador.menosTransbordos }
                }
            }
            val r = Planeador.resultado
            when {
                origen == null -> item("sin") { Vacio("¿Desde dónde sales?", "Activa tu ubicación o elige el punto de partida.") }
                error -> item("err") { Vacio("No pudimos planear el viaje", "Revisa tu conexión.", "Reintentar") { error = false; intento++ } }
                r == null -> item("carg") {
                    if (co.saerling.rutas.fx.fxOn("textshimmer")) co.saerling.rutas.fx.TextoBrillo("Buscando todas las rutas…", LectorType.Section, Modifier.padding(horizontal = Margen + 5.dp, vertical = 18.dp))
                    else Seccion("Buscando todas las rutas…")
                    CargandoFilas(3)
                }
                r != null && r.itineraries.isEmpty() && r.walk == null -> item("nada") { Vacio("No encontramos cómo llegar", "Prueba con otra hora o un punto más cerca de una estación.") }
                r != null -> {
                    val todas = ordenar(r.itineraries, Planeador.orden)
                    // Todas las formas de llegar: una tarjeta por combinación de buses, con sus siguientes salidas debajo.
                    val grupos = todas.filter { x ->
                        val sis = x.legs.filter { l -> l.mode == "transit" }.map { l -> l.system }
                        when (Planeador.tipo) { 1 -> sis.isNotEmpty() && sis.none { esTransMilenio(it) }; 2 -> sis.any { esTransMilenio(it) }; else -> true }
                    }.groupBy { cadena(it) }.values.toList()
                    item("res-t") { Seccion(if (cargando) "Actualizando…" else if (grupos.isEmpty()) "Ninguna con ese filtro" else "Todas las rutas", if (grupos.isEmpty()) null else "${grupos.size} forma${if (grupos.size > 1) "s" else ""} de llegar") }
                    val mejor = grupos.firstOrNull()?.first()
                    val etiquetas = fortalezas(grupos.map { g -> g.first() })
                    itemsIndexed(grupos, key = { i, x -> "v$i-" + x.first().id }) { _, g -> TarjetaViaje(g.first(), g.first() == mejor, Modifier.revelar("v" + g.first().id), siguientes = g.drop(1).sortedBy { x -> x.start }.take(3), etiquetas = etiquetas[g.first().id].orEmpty()) { abrir(Capa.Viaje(g.first())) } }
                    r.walk?.let { w -> item("pie") { TarjetaViaje(w, false) { abrir(Capa.Viaje(w)) } } }
                    item("mas") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = Margen).padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (r.next != null) {
                                if (Planeador.cargandoMas) Box(Modifier.weight(1f), Alignment.Center) { IndicadorCarga(color = LectorColors.Text) }
                                else BotonExpresivo("Ver más opciones", null, { cargarMas() }, Modifier.weight(1f), estilo = EstiloBoton.CONTORNO)
                            }
                            (mejor ?: r.walk)?.let { m -> BotonExpresivo("Ver el viaje", null, { abrir(Capa.Viaje(m)) }, Modifier.weight(1f), estilo = EstiloBoton.RELLENO) }
                        }
                    }
                    // Lo que sale primero de cada ruta, SITP y TransMilenio aparte: para salir a tomar el más cercano.
                    val porTomar = todas.mapNotNull { x -> x.legs.firstOrNull { l -> l.mode == "transit" }?.let { l -> l to x } }
                        .filter { (l, _) -> minutosDesdeAhora(l.start) >= -1 }
                        .groupBy { (l, _) -> codigoVisible(l.code, l.headsign) }.values
                        .map { g -> g.minBy { (l, _) -> l.start } }
                        .sortedBy { (l, _) -> l.start }
                    val (tm, sitp) = porTomar.partition { (l, _) -> esTransMilenio(l.system) }
                    if (sitp.isNotEmpty()) {
                        item("cerca-sitp-t") { Seccion("Los que salen primero", "SITP") }
                        item("cerca-sitp") { FilasPorTomar(sitp) { abrir(Capa.Viaje(it)) } }
                    }
                    if (tm.isNotEmpty()) {
                        item("cerca-tm-t") { Seccion(if (sitp.isEmpty()) "Los que salen primero" else "Y en TransMilenio", if (sitp.isEmpty()) "TransMilenio" else null) }
                        item("cerca-tm") { FilasPorTomar(tm) { abrir(Capa.Viaje(it)) } }
                    }
                    item("credito") { Text("Rutas planeadas con Transitous y datos abiertos de TransMilenio.", style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = Margen + 5.dp).padding(top = 16.dp)) }
                }
            }
        }
        // Siempre a la mano, debajo de todo: a dónde has ido y tus lugares.
        if (e == null) {
            val rec = Guardados.recientes.filter { it.id != hasta?.id }.take(5)
            if (rec.isNotEmpty()) item("recientes") {
                Column {
                    Seccion("Recientes", accion = "Borrar" to { borrarRecientes() })
                    Lista(rec.map { p -> { Fila(p.name, p.area, Icons.Rounded.History) { elegir(p, "hasta"); escena.launch { lista.subir() } } } })
                }
            }
            item("lugares") {
                Column {
                    Seccion("Lugares")
                    Lista(listOf(
                        { Fila("Casa", Guardados.casa?.name ?: "Agrega tu casa", Icons.Rounded.Home) { Guardados.casa?.let { Planeador.hasta = it } ?: run { editando = "casa" }; escena.launch { lista.subir() } } },
                        { Fila("Trabajo", Guardados.trabajo?.name ?: "Agrega tu trabajo", Icons.Rounded.Work) { Guardados.trabajo?.let { Planeador.hasta = it } ?: run { editando = "trabajo" }; escena.launch { lista.subir() } } },
                    ))
                }
            }
        }
    }
}

/** Borra los destinos recientes, con «Deshacer» un momento. */
private fun borrarRecientes() {
    val antes = Guardados.recientes
    Tacto.tic(); Guardados.ponerRecientes(emptyList()); Avisos.mostrar("Recientes borrados", "Deshacer") { Guardados.ponerRecientes(antes) }
}

/** Orden como en Moovit. «Mejor» pesa lo que tarda, lo que caminas y los transbordos; las otras ordenan por una sola cosa. */
private fun ordenar(lista: List<Itinerary>, modo: Int): List<Itinerary> = when (modo) {
    1 -> lista.sortedBy { it.end }
    2 -> lista.sortedWith(compareBy({ it.walkMetres }, { it.end }))
    3 -> lista.sortedWith(compareBy({ it.transfers }, { it.end }))
    else -> lista.sortedBy { it.minutes + it.walkMetres / 120 + it.transfers * 6 + runCatching { java.time.Duration.between(java.time.OffsetDateTime.now(), java.time.OffsetDateTime.parse(it.start)).toMinutes().coerceAtLeast(0) / 2 }.getOrDefault(0L) }
}

/** Una parte del día para planear: hoy si todavía no llega, si no mañana. */
private class Franja(val id: String, val texto: String, val a: java.time.ZonedDateTime) {
    fun minutos(): Int = java.time.Duration.between(java.time.ZonedDateTime.now(a.zone), a).toMinutes().toInt().coerceAtLeast(1)
}

private fun franjas(): List<Franja> {
    val zona = java.time.ZoneId.of("America/Bogota")
    val ahora = java.time.ZonedDateTime.now(zona)
    return listOf(Triple("manana", 7, "mañana"), Triple("tarde", 13, "tarde"), Triple("noche", 18, "noche")).map { (id, h, nombre) ->
        var a = ahora.withHour(h).withMinute(0).withSecond(0).withNano(0)
        val manana = !a.isAfter(ahora.plusMinutes(15))
        if (manana) a = a.plusDays(1)
        val parte = if (manana) when (id) { "manana" -> "Mañana temprano"; else -> "Mañana en la $nombre" } else when (id) { "manana" -> "Esta mañana"; else -> "Esta $nombre" }
        Franja(id, "$parte · $h:00", a)
    }
}

/**
 * En qué es mejor cada opción frente a las demás, como las etiquetas de Vía: solo una diferencia real gana etiqueta
 * (si todas empatan o dos comparten el primer puesto, nadie la lleva).
 */
private fun fortalezas(lista: List<Itinerary>): Map<String, List<String>> {
    val out = lista.associate { it.id to mutableListOf<String>() }
    if (lista.size < 2) return out
    fun mejor(etiqueta: String, valor: (Itinerary) -> Long) {
        val valores = lista.map(valor)
        val min = valores.min()
        if (valores.all { it == min }) return
        lista.filter { valor(it) == min }.singleOrNull()?.let { out.getValue(it.id).add(etiqueta) }
    }
    mejor("Más rápida") { runCatching { java.time.OffsetDateTime.parse(it.end).toEpochSecond() }.getOrDefault(Long.MAX_VALUE) }
    mejor("Menos transbordos") { it.transfers.toLong() }
    mejor("Menos caminata") { (it.walkMetres / 100).toLong() }
    return out
}

/** La combinación de buses de un viaje (K309 › 1), para agrupar las salidas de la misma ruta. */
private fun cadena(i: Itinerary) = i.legs.filter { it.mode == "transit" }.joinToString(">") { codigoVisible(it.code, it.headsign) }.ifEmpty { "pie" }

private fun nombrar(r: PlanResult, desde: String, hasta: String): PlanResult {
    fun n(s: String) = when (s) { "START" -> desde; "END" -> hasta; else -> s }
    fun f(i: Itinerary) = i.copy(legs = i.legs.map { l -> l.copy(from = l.from.copy(name = n(l.from.name)), to = l.to.copy(name = n(l.to.name))) })
    return PlanResult(r.itineraries.map(::f), r.walk?.let(::f), r.next)
}

@Composable
private fun CampoRuta(icono: ImageVector, etiqueta: String, valor: String, activo: Boolean, acento: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().resaltable(radio = 20.dp, margenX = 0.dp, onClick = onClick).heightIn(min = 60.dp).padding(start = 8.dp, end = 64.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CuadroIcono(icono, acento = acento || activo)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(valor, style = LectorType.Fila, color = LectorColors.Text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(if (activo) "$etiqueta, escribiendo" else etiqueta, style = LectorType.Label, color = if (activo) LectorColors.Acento else LectorColors.Muted, modifier = Modifier.padding(top = 1.dp))
        }
    }
}

fun minutosDesdeAhora(iso: String): Long = runCatching { java.time.Duration.between(java.time.OffsetDateTime.now(), java.time.OffsetDateTime.parse(iso)).toMinutes() }.getOrDefault(0L)

/** El próximo bus de cada ruta: cuándo sale, desde dónde y a qué hora llegas. */
@Composable
private fun FilasPorTomar(lista: List<Pair<Leg, Itinerary>>, abrir: (Itinerary) -> Unit) {
    Lista(lista.take(10).map { (l, x) -> {
        val faltan = minutosHasta(l.start)
        val caminar = x.legs.takeWhile { it.mode != "transit" }.sumOf { it.minutes }
        Fila(
            l.from.name, listOfNotNull(if (caminar > 0) "$caminar min a pie" else null, "llegas ${hora(x.end)}").joinToString(", "), marca = { Insignia(codigoVisible(l.code, l.headsign), l.system) },
            derecha = { if (faltan <= 0) Text("Sale ya", style = LectorType.Fila.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Text) else if (faltan < 60) Minutos(faltan, l.live) else Text(hora(l.start), style = LectorType.Min, color = LectorColors.Text) },
            bajo = if (caminar > 0 && faltan in 0 until caminar) { { Text("Puede que no alcances", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Error, modifier = Modifier.padding(top = 1.dp)) } } else null,
        ) { abrir(x) }
    } }, sangria = 76.dp)
}

/** La barra del viaje (como Citymapper y Google Maps): cada tramo del largo de lo que tarda, en su color. */
@Composable
fun BarraViaje(it: Itinerary, modifier: Modifier = Modifier) {
    val total = it.legs.sumOf { l -> l.minutes.coerceAtLeast(1) }.coerceAtLeast(1)
    Row(modifier.fillMaxWidth().height(9.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        it.legs.forEach { l ->
            val pie = l.mode != "transit"
            Box(Modifier.weight(l.minutes.coerceAtLeast(1).toFloat() / total).fillMaxHeight().clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (pie) LectorColors.PillFill else LectorColors.linea(colorSistema(l.system))))
        }
    }
}

/** Minutos hasta una hora ISO, con un reloj que avanza solo cada 30 s. */
@Composable
fun minutosHasta(iso: String): Int {
    var ahora by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); ahora = System.currentTimeMillis() } }
    return runCatching { ((java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() - ahora) / 60_000).toInt() }.getOrDefault(0)
}

/** Una forma de llegar: en qué es la mejor, cuánto tarda, la cadena de buses, la hora y el pasaje. La primera lleva un anillo de tinta. */
@Composable
fun TarjetaViaje(it: Itinerary, rapida: Boolean, modifier: Modifier = Modifier, siguientes: List<Itinerary> = emptyList(), etiquetas: List<String> = emptyList(), onClick: () -> Unit) {
    val primero = it.legs.firstOrNull { l -> l.mode == "transit" }
    val forma = SuaveShape(26.dp)
    Column(
        modifier.padding(horizontal = Margen).padding(bottom = 10.dp).then(if (co.saerling.rutas.fx.fxOn("tilt")) Modifier.inclinar(4f) else Modifier).fillMaxWidth()
            .clip(forma).background(LectorColors.Card).border(if (rapida) 2.dp else 1.dp, if (rapida) LectorColors.Text else LectorColors.GlassBorder, forma).pressable { Tacto.tic(); onClick() }.padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (primero == null) "Caminando" else etiquetas.joinToString(", ").ifEmpty { if (rapida) "La mejor" else if (it.transfers == 0) "Directo" else "${it.transfers} transbordo${if (it.transfers > 1) "s" else ""}" },
                style = LectorType.Body.copy(fontWeight = FontWeight.Medium), color = LectorColors.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text("${hora(it.start)} a ${hora(it.end)}", style = LectorType.Body, color = LectorColors.Muted)
        }
        Row(Modifier.padding(top = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
            if (it.minutes < 60) DatoGrande("${it.minutes}", "min", Modifier.weight(1f), tam = 44.sp)
            else Text(duracion(it.minutes), style = LectorType.NumeroMedio.copy(fontSize = 34.sp, lineHeight = 44.sp), color = LectorColors.Text, modifier = Modifier.weight(1f))
            val p = it.pasaje()
            if (p > 0) Text("≈ ${pesos(p)}", style = LectorType.Fila.copy(fontWeight = FontWeight.Normal, fontSize = 15.sp), color = LectorColors.Muted, modifier = Modifier.padding(bottom = 7.dp))
        }
        BarraViaje(it)
        Row(Modifier.padding(top = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                it.legs.forEachIndexed { i, l ->
                    if (i > 0) Icon(Icons.Rounded.ChevronRight, null, tint = LectorColors.Tenue, modifier = Modifier.size(16.dp))
                    if (l.mode == "transit") Insignia(codigoVisible(l.code, l.headsign), l.system, corta = true)
                    else Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.DirectionsWalk, null, tint = LectorColors.Muted, modifier = Modifier.size(17.dp))
                        Text(" ${l.minutes}", style = LectorType.Body, color = LectorColors.Muted)
                    }
                }
            }
            Text("${it.walkMetres} m a pie", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(start = 8.dp), maxLines = 1)
        }
        if (primero != null) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (it.live) { PuntoVivo(7.dp); Spacer(Modifier.width(7.dp)) }
            val faltan = minutosHasta(primero.start)
            Text((if (faltan <= 0) "Sale ya" else if (faltan < 60) "Sale en $faltan min" else "Sale ${hora(primero.start)}") + ", ${if (it.live) "en vivo" else "según horario"}", style = LectorType.Body, color = LectorColors.Muted)
        }
        if (siguientes.isNotEmpty()) {
            val primeros = siguientes.mapNotNull { x -> x.legs.firstOrNull { l -> l.mode == "transit" }?.start?.let { hora(it) } }
            if (primeros.isNotEmpty()) Text("También sale a las ${primeros.joinToString(", ")}", style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.padding(top = 5.dp))
        }
    }
}

// ───────────────────────────────────────── Buscar ─────────────────────────────────────────

/** Lo que sale sobre la lupa: recientes y sugerencias mientras no escribes, y luego el mejor resultado, rutas y paraderos. */
@Composable
fun PanelBuscar(modifier: Modifier = Modifier, abrir: (Capa) -> Unit) {
    val texto = Busqueda.texto
    var res by remember { mutableStateOf<SearchResult?>(null) }
    var error by remember { mutableStateOf(false) }
    var intento by remember { mutableIntStateOf(0) }
    LaunchedEffect(texto, intento) {
        if (texto.trim().length < 2) { res = null; return@LaunchedEffect }
        delay(250); error = false
        runCatching { Api.buscar(texto.trim()) }.onSuccess { res = it }.onFailure { if (it is CancellationException) throw it; error = true }
    }
    fun ir(c: Capa) { Guardados.recordarBusqueda(texto); abrir(c) }
    androidx.compose.foundation.lazy.LazyColumn(modifier, contentPadding = PaddingValues(vertical = 8.dp)) {
        val r = res
        when {
            texto.trim().length < 2 -> item("ej") {
                Column {
                    if (Guardados.busquedas.isNotEmpty()) {
                        TituloPanel("Recientes", "Borrar" to { Guardados.borrarBusquedas() })
                        FilaChips(Guardados.busquedas) { Busqueda.texto = it }
                    }
                    TituloPanel("Prueba con")
                    FilaChips(listOf("K635", "B10", "Portal Norte", "Calle 72", "H710", "TransMiCable")) { Busqueda.texto = it }
                    Text("Las rutas SITP en pareja (como K635 y H635) aparecen con el código que lleva el bus.", style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp))
                }
            }
            error -> item("e") { Vacio("No pudimos buscar", "Revisa tu conexión.", "Reintentar") { error = false; res = null; intento++ } }
            r == null -> item("c") { CargandoFilas(4) }
            r.routes.isEmpty() && r.stops.isEmpty() -> item("n") { Vacio("Nada para «${texto.trim()}»", "Prueba con el código del bus o el nombre de la estación.") }
            else -> {
                // El primero es el mejor resultado: su placa va en tinta.
                if (r.routes.isNotEmpty()) item("rt") { TituloPanel("Rutas", detalle = "${r.routes.size}") }
                itemsIndexed(r.routes, key = { i, x -> "r$i-" + x.id }) { i, ro -> FilaRuta(ro, Modifier.revelar("br" + ro.id), mejor = i == 0) { ir(Capa.Ruta(ro.id)) } }
                if (r.stops.isNotEmpty()) item("st") { TituloPanel("Paraderos y estaciones", detalle = "${r.stops.size}") }
                itemsIndexed(r.stops, key = { i, x -> "s$i-" + x.id }) { _, s -> FilaParadero(s, { ir(Capa.Paradero(s.id)) }, Modifier.revelar("bs" + s.id)) }
            }
        }
    }
}

@Composable
private fun TituloPanel(texto: String, accion: Pair<String, () -> Unit>? = null, detalle: String? = null) = Seccion(texto, detalle, accion = accion, margen = 10.dp, arriba = 12.dp)

@Composable
private fun FilaChips(textos: List<String>, alTocar: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        textos.forEach { t -> Box(Modifier.height(48.dp).semantics { role = Role.Button }.pressable { Tacto.tic(); alTocar(t) }, Alignment.Center) {
            Text(t, style = LectorType.Fila.copy(fontSize = 14.5.sp), color = LectorColors.Text, maxLines = 1, modifier = Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(LectorColors.CardHigh).padding(horizontal = 15.dp, vertical = 9.dp))
        } }
    }
}

/** Una ruta: su placa, hacia dónde va y de qué sistema es. */
@Composable
fun FilaRuta(r: RouteRef, modifier: Modifier = Modifier, mejor: Boolean = false, onClick: () -> Unit) =
    Fila(r.name, nombreSistema(r.system) + (r.variant?.let { ", $it" } ?: "") + if (mejor) ", el mejor resultado" else "", modifier = modifier, marca = { Insignia(codigoVisible(r.code), r.system) }, largo = true, onClick = onClick)

fun nombreSistema(s: String?) = when (s) {
    "troncal" -> "Troncal"; "dual" -> "Dual"; "zonal_urbano" -> "Zonal"; "alimentador" -> "Alimentador"
    "zonal_complementario" -> "Complementario"; "zonal_especial" -> "Especial"; "transmicable" -> "TransMiCable"; else -> "Ruta"
}

// ───────────────────────────────────────── Guardados ─────────────────────────────────────────

@Composable
fun GuardadosScreen(abrir: (Capa) -> Unit) {
    // Una consulta liviana para todos los paraderos guardados, no una completa por cada uno.
    val ids = Guardados.paraderos.map { it.id }
    var llegadas by remember { mutableStateOf<Llegadas?>(null) }
    LaunchedEffect(ids) {
        if (ids.isEmpty()) return@LaunchedEffect
        while (true) {
            esperarSinTapa()
            runCatching { ids.chunked(20).map { Api.llegadas(it) } }.onFailure { if (it is CancellationException) throw it }
                .onSuccess { r -> llegadas = Llegadas(r.first().feed, r.flatMap { it.stops }) }
            delay(30_000)
        }
    }
    val lista = androidx.compose.foundation.lazy.rememberLazyListState()
    val escena = rememberCoroutineScope()
    AlTocarPestana { escena.launch { lista.subir() } }
    PaginaPestana("Guardados", "Lo que usas, con sus minutos", estado = lista) {
        if (Guardados.paraderos.isEmpty() && Guardados.rutas.isEmpty()) {
            item("vacio") { Vacio("Aún no guardas nada", "Toca la estrella en un paradero o una ruta y aparecerá aquí, con sus próximos buses.") }
        }
        if (Guardados.paraderos.isNotEmpty()) item("pt") { Seccion("Paraderos", "Próximos buses", arriba = 6.dp) }
        itemsIndexed(Guardados.paraderos, key = { i, x -> "p$i-" + x.id }) { _, g ->
            ParaderoConBuses(g, llegadas?.let { l -> l.stops.firstOrNull { it.id == g.id }?.arrivals.orEmpty().alDia(l.feed) }, llegadas?.feed, Modifier.revelar("gp" + g.id), { abrir(Capa.Paradero(g.id)) }) {
                Guardados.quitarParadero(g.id); Avisos.mostrar("Quitado de guardados", "Deshacer") { Guardados.devolver(g) }
            }
        }
        if (Guardados.rutas.isNotEmpty()) item("rt") { Seccion("Rutas") }
        itemsIndexed(Guardados.rutas, key = { i, x -> "r$i-" + x.id }) { i, g ->
            TramoLista(i, Guardados.rutas.size, Modifier.revelar("gr" + g.id), sangria = 76.dp) {
                Quitable(alQuitar = { Guardados.quitarRuta(g.id); Avisos.mostrar("Ruta quitada", "Deshacer") { Guardados.devolver(g) } }) {
                    FilaRuta(RouteRef(g.id, code = g.codigo, name = g.nombre, system = g.sistema)) { abrir(Capa.Ruta(g.id)) }
                }
            }
        }
        item("lugares") {
            fun ir(p: Place?, cual: String) { if (p != null) Planeador.hasta = p else Planeador.editar = cual; abrir(Capa.IrA) }
            Column {
                Seccion("Lugares")
                Lista(listOf(
                    { LugarQuitable(Icons.Rounded.Home, "casa", Guardados.casa, { ir(it, "casa") }) { c -> Guardados.ponerCasa(null); Avisos.mostrar("Casa quitada", "Deshacer") { Guardados.ponerCasa(c) } } },
                    { LugarQuitable(Icons.Rounded.Work, "trabajo", Guardados.trabajo, { ir(it, "trabajo") }) { t -> Guardados.ponerTrabajo(null); Avisos.mostrar("Trabajo quitado", "Deshacer") { Guardados.ponerTrabajo(t) } } },
                ))
            }
        }
        if (Guardados.paraderos.isNotEmpty() || Guardados.rutas.isNotEmpty() || Guardados.casa != null || Guardados.trabajo != null) item("deslizar-ayuda") {
            Text("Desliza una fila a la izquierda para quitarla.", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = Margen + 5.dp).padding(top = 14.dp))
        }
    }
}

@Composable
private fun Quitable(alQuitar: () -> Unit, modifier: Modifier = Modifier, slab: Boolean = false, contenido: @Composable () -> Unit) {
    SwipeActionsBox(
        modifier = modifier.semantics { customActions = listOf(CustomAccessibilityAction("Quitar") { alQuitar(); true }) },
        end = { SwipeAction(Icons.Rounded.Delete, if (TemaActual.oscuro) Color(0xFFFF453A) else Color(0xFFA8392B), "Quitar", alQuitar) },
        slab = slab,
        content = contenido,
    )
}

/** Casa o trabajo: con su dirección (y se puede quitar), o para agregarla. */
@Composable
private fun LugarQuitable(icono: ImageVector, cual: String, p: Place?, ir: (Place?) -> Unit, alQuitar: (Place) -> Unit) {
    if (p == null) Fila("Agrega tu $cual", icono = icono) { ir(null) }
    else Quitable({ alQuitar(p) }) { Fila(cual.replaceFirstChar { it.uppercase() }, p.name, icono) { ir(p) } }
}

/** Paradero guardado con sus próximos buses en vivo (se actualiza cada 30 s mientras se ve): el paradero y, debajo, cada bus. */
@Composable
private fun ParaderoConBuses(g: ParaderoGuardado, llegadas: List<Arrival>?, feed: Feed?, modifier: Modifier, onClick: () -> Unit, alQuitar: () -> Unit) {
    val proximos = llegadas.orEmpty().distinctBy { it.code }.take(4)
    Quitable(alQuitar = alQuitar, modifier = modifier.padding(bottom = 10.dp)) {
        Lista(buildList {
            add { Fila(g.nombre, if (proximos.isEmpty()) (if (llegadas == null) "Cargando…" else if (feed?.viejo == true) "Datos vencidos, esperando conexión" else "Sin buses próximos") else if (g.estacion) "Estación" else "Paradero SITP", if (g.estacion) Icons.Rounded.Train else Icons.Rounded.DirectionsBus, onClick = onClick) }
            proximos.forEach { a -> add { Fila(a.name.ifBlank { a.code }, null, marca = { Insignia(codigoVisible(a.code, a.name), a.system) }, derecha = { Minutos(a, feed?.enVivo == true) }, onClick = onClick) } }
        }, sangria = 76.dp)
    }
}

@Composable
fun AjustesScreen(abrir: (Capa) -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { MapaOffline.revisar(ctx) }
    // Con el permiso de actividad concedido, se registra el aviso de «te subiste a un vehículo».
    val permisoMovimiento = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) co.saerling.rutas.data.Movimiento.registrar(ctx)
    }
    var q by remember { mutableStateOf("") }
    // Sin tildes ni mayúsculas: «ubicacion» encuentra «ubicación».
    fun plano(x: String) = java.text.Normalizer.normalize(x, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()
    val buscado = plano(q.trim())
    fun ve(vararg palabras: String) = buscado.isEmpty() || palabras.any { plano(it).contains(buscado) }
    val verTransporte = ve("Transporte", "Tarjeta TuLlave saldo movimientos NFC recarga", "Saber en qué bus vas detectar subir", "Estado de las vías tráfico", "Novedades del sistema desvíos cierres", "Modelo de tiempos predicción minutos")
    val verApariencia = ve("Apariencia", "Personalización tema acento cristal esquinas animaciones", "Biblioteca de animaciones y funciones")
    val verOffline = ve("Mapa sin conexión descargar túneles datos")
    val verApp = ve("La app", "Buscar actualizaciones versión", "Código fuente GitHub")
    val lista = androidx.compose.foundation.lazy.rememberLazyListState()
    val escena = rememberCoroutineScope()
    AlTocarPestana { escena.launch { lista.subir() } }
    PaginaPestana("Ajustes", estado = lista) {
        item("buscar") { Box(Modifier.padding(horizontal = Margen)) { CampoBusqueda(q, { q = it }, "Buscar en ajustes") } }
        if (!verTransporte && !verApariencia && !verOffline && !verApp) item("nada") { Vacio("Ningún ajuste con «${q.trim()}»") }
        if (verTransporte) item("tr") { Seccion("Transporte") }
        if (verTransporte) item("transporte") {
            GrupoAjustes(listOf(
                itemAjuste(Icons.Rounded.Contactless, "Tarjeta TuLlave", "Leer saldo y movimientos con NFC") { abrir(Capa.Tarjeta) },
                run {
                    val on = co.saerling.rutas.data.Abordaje.activo
                    val conPermiso = co.saerling.rutas.data.Movimiento.permiso(ctx)
                    // Un interruptor que siempre se puede apagar; el permiso de actividad se pide solo al encenderlo.
                    val cambiar: (Boolean) -> Unit = { si ->
                        co.saerling.rutas.data.Abordaje.activar(ctx, si); Tacto.alternar(si)
                        if (si && !co.saerling.rutas.data.Movimiento.permiso(ctx) && android.os.Build.VERSION.SDK_INT >= 29) permisoMovimiento.launch(android.Manifest.permission.ACTIVITY_RECOGNITION)
                    }
                    co.saerling.rutas.ui.mochy.SettingsItem(
                        icon = androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Rounded.DirectionsBus),
                        title = { Text("Saber en qué bus vas") },
                        descriptionText = when {
                            !on -> "Desactivado"
                            !conPermiso -> "Activado con la app abierta · para avisarte con la app cerrada, apágalo y enciéndelo y acepta el permiso"
                            else -> "Activado · te avisa al subirte y te dice (o te pregunta) en cuál vas"
                        },
                        trailingContent = { Interruptor(on, cambiar) },
                        onClick = { cambiar(!on) },
                    )
                },
                itemAjuste(Icons.Rounded.Traffic, "Estado de las vías", "Tráfico de Bogotá medido con los buses en vivo") { abrir(Capa.Vias) },
                itemAjuste(Icons.Rounded.Campaign, "Novedades del sistema", "Desvíos, cierres y cambios de TransMilenio") { abrir(Capa.Novedades) },
                itemAjuste(Icons.Rounded.Insights, "Modelo de tiempos", "Cómo va el modelo que corrige los minutos y si ya se está usando") { abrir(Capa.Modelo) },
            ))
        }
        if (verApariencia) item("p") { Seccion("Apariencia") }
        if (verApariencia) item("apariencia") {
            GrupoAjustes(listOf(
                itemAjuste(Icons.Rounded.Palette, "Personalización", "Tema, acento, cristal, esquinas, animaciones y más") { abrir(Capa.Personalizacion) },
                itemAjuste(Icons.Rounded.AutoAwesome, "Biblioteca de animaciones y funciones", "${co.saerling.rutas.fx.Fx.count(IdsCatalogoFx)} de ${IdsCatalogoFx.size} activas · Magic UI, NumberFlow, coss ui, Motion Primitives") { abrir(Capa.BibliotecaFx) },
            ))
        }
        if (verOffline) item("m") { Seccion("Mapa sin conexión") }
        if (verOffline) item("offline") { TarjetaOffline() }
        if (verApp) item("a") { Seccion("La app") }
        if (verApp) item("app") {
            GrupoAjustes(listOf(
                itemAjuste(Icons.Rounded.SystemUpdate, "Buscar actualizaciones", "Tienes la ${co.saerling.rutas.NuevaVersion.nombreActual(ctx)}") {
                    co.saerling.rutas.NuevaVersion.buscarAhora(ctx)
                },
                itemAjuste(Icons.Rounded.Code, "Código fuente", "github.com/Saerling/Rutas") {
                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/Saerling/Rutas"))) }
                        .onFailure { Avisos.mostrar("No hay una app para abrir el enlace") }
                },
            ))
        }
        item("cred") {
            Text(
                "Basada en Paradero de Croma (MIT) y en el diseño de Mochy Music (GPL-3.0). Datos de TransMilenio, rutas con Transitous, mapas © OpenStreetMap y CARTO.",
                style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = Margen + 5.dp, vertical = 18.dp),
            )
        }
    }
}

/** Descargar, seguir o borrar el mapa sin conexión. */
@Composable
private fun TarjetaOffline() {
    val ctx = LocalContext.current
    Tarjeta(Modifier.padding(horizontal = Margen)) {
        Text("Descarga el mapa de Bogotá para verlo en túneles, estaciones o cuando se acaba el plan.", style = LectorType.Body.copy(fontSize = 15.sp, lineHeight = 21.sp), color = LectorColors.Text)
        Spacer(Modifier.height(12.dp))
        when (val e = MapaOffline.estado) {
            is MapaOffline.Estado.Nada -> BotonExpresivo("Descargar mapa de Bogotá", Icons.Rounded.Download, { MapaOffline.descargar(ctx) }, Modifier.fillMaxWidth(), estilo = EstiloBoton.RELLENO)
            is MapaOffline.Estado.Bajando -> {
                DeslizadorProgreso(e.porcentaje)
                Text("Descargando… ${e.porcentaje} %", style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.padding(top = 8.dp))
            }
            is MapaOffline.Estado.Listo -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = LectorColors.Bien)
                Spacer(Modifier.width(8.dp))
                Text("Listo, ${(e.bytes / 1_048_576).coerceAtLeast(1)} MB", style = LectorType.Fila, color = LectorColors.Text, modifier = Modifier.weight(1f))
                BotonExpresivo("Borrar", null, { MapaOffline.borrar(ctx) }, estilo = EstiloBoton.TEXTO)
            }
            is MapaOffline.Estado.Fallo -> {
                Text("No se pudo descargar: ${e.motivo}", style = LectorType.Label, color = LectorColors.Error)
                Spacer(Modifier.height(10.dp))
                BotonExpresivo("Reintentar", Icons.Rounded.Refresh, { MapaOffline.reintentar(ctx) }, Modifier.fillMaxWidth())
            }
        }
    }
}

/** El mapa sin conexión en su página: se llega desde las capas del mapa. */
@Composable
fun MapaOfflineScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { MapaOffline.revisar(ctx) }
    PaginaPestana("Mapa sin conexión", "Toda Bogotá, guardada en el celular", atras = onBack) { item("offline") { TarjetaOffline() } }
}

@Composable
private fun DeslizadorProgreso(p: Int) {
    val acento = androidx.compose.material3.MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth().height(8.dp).clip(SuaveShape(4.dp)).background(LectorColors.PillFill)) {
        Box(Modifier.fillMaxWidth(p.coerceIn(2, 100) / 100f).fillMaxHeight().clip(SuaveShape(4.dp)).background(acento))
    }
}

/** «Trancón en Av. Boyacá · 12 min», en palabras de calle. */
fun textoIncidente(i: Incidente): String {
    val tipo = when (i.kind) { "trancon" -> "Trancón"; "accidente" -> "Accidente"; "cierre" -> "Vía cerrada"; "obra" -> "Obras"; "peligro" -> "Peligro en la vía"; else -> i.title.ifBlank { "Incidente" } }
    val donde = listOfNotNull(i.from, i.to).filter { it.isNotBlank() }.distinct().joinToString(" → ")
    return listOfNotNull(tipo + if (donde.isNotBlank()) " en $donde" else "", i.delay?.takeIf { it >= 60 }?.let { "+${it / 60} min" }).joinToString(", ")
}
