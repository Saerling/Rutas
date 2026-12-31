package co.saerling.rutas.ui.rutas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.saerling.rutas.data.*
import co.saerling.rutas.ui.*
import kotlinx.coroutines.delay

/** Efectos de las novedades que afectan las vías (no los cambios de horario). */
private val VIALES = setOf("detour", "no_service", "significant_delays", "stop_moved", "reduced_service", "modified_service")

/**
 * Estado de las vías, como el tráfico de Waze/Google Maps pero con lo que hay abierto: la velocidad real de los buses
 * SITP en vivo (los troncales van por su carril y no cuentan), por zonas de toda Bogotá, más los desvíos y cierres.
 */
@Composable
fun ViasScreen(abrir: (Capa) -> Unit, onBack: () -> Unit) {
    var dato by remember { mutableStateOf<Trafico?>(null) }
    var error by remember { mutableStateOf(false) }
    var intento by remember { mutableIntStateOf(0) }
    LaunchedEffect(intento) {
        error = false
        // La primera consulta a veces no tiene velocidades aún (se miden entre dos reportes): se vuelve a pedir pronto.
        var espera = 8_000L
        var medidas = System.currentTimeMillis()
        while (true) {
            // Las últimas zonas medidas valen cinco minutos; después, si no hay nuevas, se dice que se está midiendo.
            runCatching { Api.trafico() }.onSuccess { n -> val previo = dato; dato = if (n.cells.isNotEmpty() || previo == null || !n.feed.live || System.currentTimeMillis() - medidas > 5 * 60_000) n else previo.copy(feed = n.feed); if (n.cells.isNotEmpty()) medidas = System.currentTimeMillis(); error = false }.onFailure { if (dato == null) error = true }
            delay(if (dato?.cells.isNullOrEmpty()) espera.also { espera = 20_000L } else 30_000L)
        }
    }
    var novedades by remember { mutableStateOf<List<Alert>?>(null) }
    LaunchedEffect(Unit) { while (true) { runCatching { Api.novedades().alerts }.onSuccess { novedades = it }; delay(120_000) } }
    var foco by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var incid by remember { mutableStateOf<Incidentes?>(null) }
    LaunchedEffect(Unit) { while (true) { runCatching { Api.incidentes() }.onSuccess { incid = it }; delay(if (incid == null) 15_000 else 10 * 60_000) } }
    val tomtom = incid?.source != null

    var vez by remember { mutableIntStateOf(0) }
    val pagina = rememberEstadoPagina()
    MapaConPagina(
        titulo = "Estado de las vías",
        estado = pagina,
        onBack = onBack,
        mapa = { pedido ->
            Mapa(
                Modifier.fillMaxSize(), centro = Ubicacion.BOGOTA, zoom = if (foco != null) 14.5 else 11.2,
                zonas = if (tomtom) emptyList() else dato?.cells.orEmpty(), yo = Ubicacion.actual,
                flujo = tomtom, incidentes = incid?.incidents.orEmpty(),
                encuadrar = listOfNotNull(foco), vezEncuadre = vez,
                pedido = pedido, centrarEn = Ubicacion.actual,
            )
        },
        cabecera = {
            item("t") { TituloPagina("Estado de las vías", detalle = if (tomtom) "Calles e incidentes de TomTom, y la velocidad de los buses en vivo." else "La velocidad de los buses SITP, en vivo. Los troncales no cuentan: van por su carril.") }
        },
        // El resumen de la ciudad, unido al mapa.
        bajoMapa = dato?.takeIf { d -> !d.feed.viejo && d.feed.live && d.cells.isNotEmpty() }?.let { d -> {
            val lentas = d.cells.count { it.level == "lento" }; val moderadas = d.cells.count { it.level == "moderado" }; val fluidas = d.cells.count { it.level == "fluido" }
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 13.dp, bottom = 10.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${d.kmh ?: "—"}", style = LectorType.Numero.copy(fontSize = 46.sp, lineHeight = 48.sp), color = LectorColors.Text)
                    Text("km/h", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(start = 6.dp, bottom = 7.dp))
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.padding(bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) { PuntoVivo(7.dp); Spacer(Modifier.width(7.dp)); Text("${"%,d".format(d.n).replace(',', '.')} buses", style = LectorType.Label, color = LectorColors.Muted) }
                }
                Text(when (d.kmh?.let { nivelTrafico(it) }) { "fluido" -> "Bogotá se mueve bien"; "moderado" -> "Bogotá va a media marcha"; "lento" -> "Bogotá está trancada"; else -> "Velocidad promedio de los buses" },
                    style = LectorType.Fila, color = LectorColors.Text, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                BarraNiveles(fluidas, moderadas, lentas)
                Row(Modifier.fillMaxWidth().padding(top = 9.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Leyenda(fluidas, "fluidas"); Leyenda(moderadas, "a media"); Leyenda(lentas, "trancadas")
                }
            }
        } },
        pie = { BotonExpresivo("Ver en el mapa", Icons.Rounded.OpenInFull, { Tacto.tic(); pagina.verMapa() }, Modifier.weight(1f), estilo = EstiloBoton.RELLENO, alto = 50.dp) },
        contenido = {
            val d = dato
            when {
                error && d == null -> item("e") { Vacio("No pudimos medir el tráfico", "Revisa tu conexión.", "Reintentar") { intento++ } }
                d == null -> item("c") { CargandoFilas(3) }
                d.feed.viejo -> item("viejo") { Vacio("Los datos ya vencieron", "Se actualizan apenas haya conexión.") }
                !d.feed.live -> item("nv") { Vacio("Sin datos en vivo ahora", "TransMilenio no está publicando la posición de los buses.") }
                d.cells.isEmpty() -> item("mid") { Vacio("Midiendo…", "Comparamos dos reportes seguidos de cada bus; en unos segundos aparece.") }
                else -> {
                    val lentas = d.cells.filter { it.level == "lento" }.sortedBy { it.kmh }
                    if (lentas.isNotEmpty()) {
                        item("l-t") { Seccion("Dónde está más lento", "km/h") }
                        val lista = lentas.take(12)
                        items(lista.size) { i ->
                            val z = lista[i]
                            TramoLista(i, lista.size) {
                                Fila(z.near.ifBlank { "Zona sin nombre" }, "${z.n} buses medidos", marca = {
                                    Box(Modifier.size(44.dp).clip(SuaveShape(14.dp)).background(LectorColors.CardHigh).semantics(mergeDescendants = true) { contentDescription = "${z.kmh} km/h" }, Alignment.Center) {
                                        Text("${z.kmh}", style = LectorType.NumeroMedio.copy(fontSize = 18.sp, lineHeight = 22.sp), color = letraTrafico(z.level))
                                    }
                                }, derecha = { VerAhi() }, flecha = false) { foco = z.lat to z.lon; vez++; pagina.verMapa() }
                            }
                        }
                    }
                }
            }
            val inc = incid?.incidents.orEmpty()
            if (inc.isNotEmpty()) {
                item("i-t") { Seccion("Trancones y cierres") }
                val lista = inc.take(15)
                items(lista.size) { k ->
                    val i = lista[k]
                    TramoLista(k, lista.size) {
                        Fila(textoIncidente(i), i.title.takeIf { t -> t.isNotBlank() }, when (i.kind) { "accidente" -> Icons.Rounded.CarCrash; "cierre" -> Icons.Rounded.Block; "obra" -> Icons.Rounded.Construction; "trancon" -> Icons.Rounded.Traffic; else -> Icons.Rounded.Warning },
                            tinte = letraIncidente(i.kind, i.magnitude), largo = true, derecha = { VerAhi() }, flecha = false) { foco = i.lat to i.lon; vez++; pagina.verMapa() }
                    }
                }
            }
            val viales = novedades.orEmpty().filter { it.effect in VIALES }
            if (viales.isNotEmpty()) {
                item("n-t") { Seccion("Desvíos y cierres") }
                val lista = viales.take(15)
                items(lista.size) { i ->
                    val a = lista[i]
                    TramoLista(i, lista.size) {
                        Fila(a.title.ifBlank { "Novedad del servicio" }, a.detail, when (a.effect) { "detour" -> Icons.Rounded.AltRoute; "no_service" -> Icons.Rounded.Block; "stop_moved" -> Icons.Rounded.WrongLocation; else -> Icons.Rounded.Warning }, tinte = LectorColors.Tarde, largo = true)
                    }
                }
            }
            item("n-m") { Lista(listOf { Fila("Ver todas las novedades", icono = Icons.Rounded.Campaign) { abrir(Capa.Novedades) } }, Modifier.padding(top = 10.dp)) }
        },
    )
}

/** El blanco del mapa, a la derecha de lo que se puede ver en él. */
@Composable
private fun VerAhi() = Icon(Icons.Rounded.CenterFocusStrong, "Ver en el mapa", tint = LectorColors.Tenue, modifier = Modifier.size(19.dp))

@Composable
private fun BarraNiveles(fluidas: Int, moderadas: Int, lentas: Int) {
    val total = (fluidas + moderadas + lentas).coerceAtLeast(1).toFloat()
    Row(Modifier.fillMaxWidth().height(9.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        listOf("fluido" to fluidas, "moderado" to moderadas, "lento" to lentas).filter { it.second > 0 }.forEach { (n, v) ->
            Box(Modifier.weight((v / total).coerceAtLeast(.02f)).fillMaxHeight().clip(androidx.compose.foundation.shape.CircleShape).background(colorTrafico(n)))
        }
    }
}

@Composable
private fun Leyenda(cuantas: Int, texto: String) = Text(androidx.compose.ui.text.buildAnnotatedString {
    pushStyle(androidx.compose.ui.text.SpanStyle(color = LectorColors.Text, fontWeight = FontWeight.SemiBold)); append("$cuantas"); pop(); append(" $texto")
}, style = LectorType.Label, color = LectorColors.Muted)
