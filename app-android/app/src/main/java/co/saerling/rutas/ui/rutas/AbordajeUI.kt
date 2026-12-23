package co.saerling.rutas.ui.rutas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import co.saerling.rutas.data.*
import co.saerling.rutas.ui.*

/**
 * La tarjeta de «¿en qué bus vas?»: si la detección está segura, te dice cuál; si hay varios parecidos, te los
 * muestra para que elijas. Al elegir, te pregunta dónde te bajas y arranca la guía parada a parada.
 */
@Composable
fun TarjetaAbordaje(modifier: Modifier = Modifier, alElegir: (Bus) -> Unit) {
    val estado = Abordaje.estado
    val lista = Abordaje.candidatos
    if ((estado == Abordaje.Estado.PREGUNTA || estado == Abordaje.Estado.SEGURO) && lista.isNotEmpty() && GuiaViaje.viaje == null) {
        val forma = SuaveShape(20.dp)
        Column(
            modifier.padding(horizontal = BordeFlotante).widthIn(max = 520.dp).fillMaxWidth().clip(forma).background(LectorColors.Glass)
                .border(1.dp, LectorColors.GlassBorder, forma).padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.DirectionsBus, null, tint = LectorColors.Text, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                val seguro = estado == Abordaje.Estado.SEGURO
                val b = lista.first().bus
                Text(
                    if (seguro) "Vas en el ${b.code?.let { codigoVisible(it, b.toward) } ?: "bus"}${b.toward?.let { " hacia $it" } ?: ""}" else "¿En cuál bus vas?",
                    style = LectorType.Section.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Text,
                    modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).pressable { Tacto.tic(); Abordaje.descartar() }, Alignment.Center) {
                    Icon(Icons.Rounded.Close, "No voy en ninguno", tint = LectorColors.Muted)
                }
            }
            Text(
                if (estado == Abordaje.Estado.SEGURO) "Tu GPS va pegado a ese bus. Dime dónde te bajas y te aviso."
                else "Vas al ritmo de un bus y estos van contigo. Toca el tuyo.",
                style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (if (estado == Abordaje.Estado.SEGURO) lista.take(1) else lista).forEach { c ->
                    val f = SuaveShape(16.dp)
                    Row(
                        Modifier.clip(f).background(LectorColors.CardHigh).border(1.dp, colorSistema(c.bus.system).copy(alpha = 0.6f), f)
                            .pressable { Tacto.tic(); alElegir(c.bus) }.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Insignia(codigoVisible(c.bus.code, c.bus.toward), c.bus.system)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(c.bus.toward?.let { "hacia $it" } ?: "Sin destino", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Text, maxLines = 1)
                            Text("${(c.prob * 100).toInt()} % · a ${c.distancia.toInt()} m", style = LectorType.Label, color = LectorColors.Muted)
                        }
                    }
                }
            }
        }
    }
}

/**
 * «¿Dónde te bajas?»: las paradas que le quedan a ese bus; al tocar una, arranca la guía. Su estado (qué bus elegiste)
 * vive en RutasApp, fuera de la tarjeta animada: si la detección cambia mientras eliges, el diálogo no desaparece.
 */
@Composable
fun DondeTeBajas(b: Bus, cerrar: () -> Unit) {
    val ctx = LocalContext.current
    var paradas by remember(b.id) { mutableStateOf<Pair<Variante, Int>?>(null) }
    var error by remember(b.id) { mutableStateOf(false) }
    LaunchedEffect(b.id) {
        val id = b.routeId ?: run { error = true; return@LaunchedEffect }
        runCatching { Api.ruta(id) }.onSuccess { r ->
            val yo = Ubicacion.actual ?: (b.lat to b.lon)
            // El sentido en que va el bus, y la parada que acaba de dejar atrás.
            val v = r.variants.firstOrNull { it.toward == b.toward && it.stops.size > 1 }
                ?: r.variants.filter { it.stops.size > 1 }.minByOrNull { vv -> vv.stops.minOf { metrosEntre(yo, it.lat to it.lon) } }
            if (v == null) { error = true; return@onSuccess }
            val cerca = v.stops.indices.minBy { metrosEntre(yo, v.stops[it].lat to v.stops[it].lon) }
            val atras = if (cerca > 0 && cerca + 1 < v.stops.size &&
                metrosEntre(yo, v.stops[cerca + 1].lat to v.stops[cerca + 1].lon) < metrosEntre(v.stops[cerca].lat to v.stops[cerca].lon, v.stops[cerca + 1].lat to v.stops[cerca + 1].lon)) cerca else (cerca - 1).coerceAtLeast(0)
            paradas = v to atras
        }.onFailure { error = true }
    }
    Dialog(onDismissRequest = cerrar) {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).clip(SuaveShape(28.dp)).background(LectorColors.Hoja).padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Insignia(codigoVisible(b.code, b.toward), b.system, grande = true)
                Spacer(Modifier.width(10.dp))
                Text("¿Dónde te bajas?", style = LectorType.Serif, color = LectorColors.Text)
            }
            Spacer(Modifier.height(10.dp))
            val p = paradas
            when {
                error -> Text("No pude cargar las paradas de esta ruta.", style = LectorType.Body, color = LectorColors.Muted)
                p != null && p.second + 1 >= p.first.stops.size -> Text("Este bus ya va llegando a su última parada.", style = LectorType.Body, color = LectorColors.Muted)
                p == null -> Text("Cargando paradas…", style = LectorType.Body, color = LectorColors.Muted)
                else -> {
                    val (v, desde) = p
                    LazyColumn {
                        itemsIndexed(v.stops.drop(desde + 1)) { k, s ->
                            Text(
                                s.name, style = LectorType.Section, color = LectorColors.Text,
                                modifier = Modifier.fillMaxWidth().clip(SuaveShape(12.dp)).resaltable {
                                    Tacto.alternar(true)
                                    GuiaViaje.empezar(ctx, viajeEnBus(b, v, desde, desde + 1 + k))
                                    Abordaje.listo(); cerrar()
                                }.padding(horizontal = 8.dp, vertical = 12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Un viaje de un solo tramo en el bus en que ya vas, desde la parada que dejaste atrás hasta la que elegiste, para la
 * guía. La hora de llegada sale del ritmo que el modelo espera para ese bus (o 15 km/h si no lo sabe).
 */
private fun viajeEnBus(b: Bus, v: Variante, desde: Int, hasta: Int): Itinerary {
    val tramo = v.stops.subList(desde, hasta + 1)
    val metros = tramo.zipWithNext().sumOf { (a, c) -> metrosEntre(a.lat to a.lon, c.lat to c.lon) }
    val kmh = (b.kmh?.takeIf { it > 3 } ?: b.expectedKmh ?: 15.0).coerceIn(8.0, 45.0)
    val min = (metros / 1000 / kmh * 60).toInt().coerceAtLeast(1)
    val ahora = java.time.OffsetDateTime.now(java.time.ZoneOffset.ofHours(-5))
    val ls = { s: RouteStop -> LegStop(s.name, s.lat, s.lon) }
    // El trazo de la ruta entre esas dos paradas (lo más cerca de cada una).
    val camino = v.path.filter { it.size >= 2 }
    val i0 = camino.indices.minByOrNull { metrosEntre(tramo.first().lat to tramo.first().lon, camino[it][1] to camino[it][0]) } ?: 0
    val i1 = camino.indices.minByOrNull { metrosEntre(tramo.last().lat to tramo.last().lon, camino[it][1] to camino[it][0]) } ?: 0
    val leg = Leg(
        mode = "transit", from = ls(tramo.first()), to = ls(tramo.last()), start = ahora.toString(), end = ahora.plusMinutes(min.toLong()).toString(),
        live = true, minutes = min, metres = metros, code = b.code, system = b.system, headsign = v.toward,
        stops = tramo.drop(1).dropLast(1).map(ls), path = if (i1 > i0) camino.subList(i0, i1 + 1) else emptyList(),
    )
    return Itinerary("abordaje-${b.id}-${System.currentTimeMillis()}", leg.start, leg.end, min, 0, 0, live = true, legs = listOf(leg))
}
