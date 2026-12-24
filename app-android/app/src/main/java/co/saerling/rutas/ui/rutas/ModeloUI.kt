package co.saerling.rutas.ui.rutas

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.saerling.rutas.data.Api
import co.saerling.rutas.data.EstadoModelo
import co.saerling.rutas.ui.*
import kotlinx.coroutines.delay

/**
 * «Modelo de tiempos»: si el servidor ya lo está usando, cuánto mejora al horario, con cuántos datos se entrenó,
 * cuánto historial lleva y cuándo es el próximo entrenamiento. Se refresca cada minuto.
 */
@Composable
fun ModeloScreen(onBack: (() -> Unit)?) {
    val ctx = LocalContext.current
    var dato by remember { mutableStateOf<EstadoModelo?>(null) }
    var error by remember { mutableStateOf(false) }
    var intento by remember { mutableIntStateOf(0) }
    LaunchedEffect(intento) {
        while (true) {
            co.saerling.rutas.data.Visible.esperar()
            runCatching { Api.modelo() }.onSuccess { dato = it; error = false }.onFailure { if (dato == null) error = true }
            delay(60_000)
        }
    }
    PaginaPestana("Modelo de tiempos", "Corrige los minutos con lo que tardan los buses de verdad", atras = onBack) {
        val d = dato
        when {
            error && d == null -> item("e") { Vacio("No pudimos ver el modelo", "Revisa tu conexión.", "Reintentar") { intento++ } }
            d == null -> item("c") { CargandoFilas(3) }
            else -> {
                item("estado") { EstadoGrande(d) }
                d.modelo?.let { m ->
                    item("s-m") { Seccion("Qué tan bien va") }
                    item("m") {
                        Tarjeta(Modifier.padding(horizontal = Margen)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Cifra("Horario", "${m.errorHorarioS.toInt()} s", "de error por tramo", Modifier.weight(1f))
                                Cifra("Modelo", "${m.errorModeloS.toInt()} s", "de error por tramo", Modifier.weight(1f), fuerte = true)
                            }
                            Spacer(Modifier.height(12.dp))
                            Text("${if (m.mejoraPct >= 0) "Se equivoca un ${m.mejoraPct.toInt()} % menos" else "Todavía no mejora"} que el horario oficial al decir cuánto tarda un bus entre dos paradas.",
                                style = LectorType.Body, color = LectorColors.Text)
                            Text("Medido con los últimos días del historial, que el modelo no vio al entrenar.", style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    item("s-e") { Seccion("Con qué aprendió") }
                    item("e2") {
                        Tarjeta(Modifier.padding(horizontal = Margen)) {
                            Fila("Tramos medidos", "%,d".format(m.tramos).replace(',', '.'))
                            Fila("Días de historial", "${m.dias}")
                            Fila("Tramos que ya conoce", "%,d".format(m.tramosConocidos).replace(',', '.'))
                            Fila("Árboles del modelo", "${m.arboles}")
                            Fila("Entrenado", m.version)
                        }
                    }
                }
                d.historial?.let { h ->
                    item("s-h") { Seccion("Historial que va juntando") }
                    item("h") {
                        Tarjeta(Modifier.padding(horizontal = Margen)) {
                            Fila("Horas guardadas", "${h.archivos}")
                            Fila("Días distintos", "${h.dias}")
                            Fila("Tamaño", "${h.mb} MB")
                            Fila("Última subida", h.ultimo?.let { "${hora(it)} (${haceCuanto(it)})" } ?: "—")
                        }
                    }
                }
                item("s-a") { Seccion("Lo que tiene en cuenta ahora") }
                item("a") {
                    Tarjeta(Modifier.padding(horizontal = Margen)) {
                        Fila("Hora", d.ahora.hora)
                        Fila("Lluvia en Bogotá", if (d.ahora.lluviaMm > 0.1) "${d.ahora.lluviaMm} mm" else "No está lloviendo")
                        Fila("Festivo", if (d.ahora.festivo) "Sí" else "No")
                        Fila("Próximo entrenamiento", d.proximo?.let { hora(it) } ?: "—")
                    }
                }
                item("mas") {
                    Text("Ver los entrenamientos en GitHub", style = LectorType.Label.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Text,
                        modifier = Modifier.padding(horizontal = Margen, vertical = 16.dp).clip(SuaveShape(10.dp))
                            .clickable { abrirEnlace(ctx, "https://github.com/Saerling/Rutas/actions/workflows/modelo.yml") }.padding(6.dp))
                }
            }
        }
    }
}

@Composable
private fun EstadoGrande(d: EstadoModelo) {
    val (color, titulo, texto) = when (d.estado) {
        "activo" -> Triple(LectorColors.Bien, "En uso", "El servidor ya corrige con el modelo los minutos de llegada, los buses sin GPS y el ritmo de cada bus en el mapa.")
        "esperando" -> Triple(LectorColors.Tarde, "Aprendiendo", "Ya está juntando historial. Se entrena cada hora y se empieza a usar apenas se equivoque menos que el horario.")
        else -> Triple(LectorColors.Muted, "Juntando datos", "Todavía no hay historial: los minutos salen del horario oficial, como antes.")
    }
    Tarjeta(Modifier.padding(horizontal = Margen).padding(top = 6.dp), radio = 20.dp, color = LectorColors.CardHigh) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).clip(SuaveShape(7.dp)).background(color))
            Spacer(Modifier.width(10.dp))
            Text(titulo, style = LectorType.Hero.copy(fontWeight = FontWeight.Bold), color = LectorColors.Text)
        }
        Text(texto, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun Cifra(titulo: String, valor: String, pie: String, modifier: Modifier, fuerte: Boolean = false) {
    Column(modifier.clip(SuaveShape(20.dp)).background(if (fuerte) LectorColors.Bien.copy(alpha = 0.14f) else LectorColors.PillFill).padding(12.dp)) {
        Text(titulo.uppercase(), style = LectorType.Eyebrow, color = LectorColors.Muted)
        Text(valor, style = LectorType.Hero.copy(fontWeight = FontWeight.Bold), color = LectorColors.Text)
        Text(pie, style = LectorType.Label, color = LectorColors.Muted)
    }
}

@Composable
private fun Fila(titulo: String, valor: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(titulo, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.weight(1f))
        Text(valor, style = LectorType.Body.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Text)
    }
}

private fun haceCuanto(iso: String): String = runCatching {
    val min = java.time.Duration.between(java.time.Instant.parse(iso), java.time.Instant.now()).toMinutes()
    when { min < 1 -> "hace un momento"; min < 60 -> "hace $min min"; min < 1440 -> "hace ${min / 60} h"; else -> "hace ${min / 1440} días" }
}.getOrDefault("")
