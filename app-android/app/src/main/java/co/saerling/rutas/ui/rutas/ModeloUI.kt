package co.saerling.rutas.ui.rutas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    // En la pestaña, corto como los demás títulos.
    PaginaPestana(if (onBack == null) "Modelo" else "Modelo de tiempos", atras = onBack, bajoTitulo = dato?.let { d -> { EstadoCorto(d) } }) {
        val d = dato
        when {
            error && d == null -> item("e") { Vacio("No pudimos ver el modelo", "Revisa tu conexión.", "Reintentar") { intento++ } }
            d == null -> item("c") { CargandoFilas(3) }
            else -> {
                item("estado") { Text(textoEstado(d.estado).third, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = Margen + 3.dp).padding(bottom = 14.dp)) }
                d.modelo?.let { m ->
                    item("m") {
                        Tarjeta(Modifier.padding(horizontal = Margen)) {
                            Text(if (m.mejoraPct >= 0) "SE EQUIVOCA" else "TODAVÍA NO MEJORA", style = LectorType.Eyebrow, color = LectorColors.Etiqueta)
                            Text(fraseSerif("", "${kotlin.math.abs(m.mejoraPct.toInt())} % ${if (m.mejoraPct >= 0) "menos" else "más"}"), style = LectorType.Frase.copy(fontSize = 44.sp, lineHeight = 47.sp), color = LectorColors.Text, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                            val mayor = maxOf(m.errorHorarioS, m.errorModeloS).coerceAtLeast(.1)
                            Barra("Horario", m.errorHorarioS, mayor, LectorColors.Tenue)
                            Spacer(Modifier.height(11.dp))
                            Barra("Modelo", m.errorModeloS, mayor, LectorColors.Acento)
                            Text("Error por tramo entre dos paradas, frente al horario oficial. Medido con los últimos días, que el modelo no vio al entrenar.", style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.padding(top = 13.dp))
                        }
                    }
                    item("s-e") { Seccion("Con qué aprendió") }
                    item("e2") {
                        Datos("Tramos medidos" to miles(m.tramos), "Días de historial" to "${m.dias}", "Tramos que ya conoce" to miles(m.tramosConocidos), "Árboles del modelo" to "${m.arboles}", "Entrenado" to m.version)
                    }
                }
                d.historial?.let { h ->
                    item("s-h") { Seccion("Historial que va juntando") }
                    item("h") { Datos("Horas guardadas" to "${h.archivos}", "Días distintos" to "${h.dias}", "Tamaño" to "${h.mb} MB", "Última subida" to (h.ultimo?.let { "${hora(it)}, ${haceCuanto(it)}" } ?: "—")) }
                }
                item("s-a") { Seccion("Lo que tiene en cuenta ahora") }
                item("a") {
                    Lista(listOf(
                        { Dato("Hora", d.ahora.hora, Icons.Rounded.Schedule) },
                        { Dato("Lluvia en Bogotá", if (d.ahora.lluviaMm > 0.1) "${d.ahora.lluviaMm} mm" else "No está lloviendo", Icons.Rounded.WaterDrop) },
                        { Dato("Festivo", if (d.ahora.festivo) "Sí" else "No", Icons.Rounded.CalendarMonth) },
                        { Dato("Próximo entrenamiento", d.proximo?.let { hora(it) } ?: "—", Icons.Rounded.Autorenew) },
                    ))
                }
                item("mas") {
                    BotonExpresivo("Ver los entrenamientos en GitHub", Icons.Rounded.OpenInNew, { abrirEnlace(ctx, "https://github.com/Saerling/Rutas/actions/workflows/modelo.yml") },
                        Modifier.padding(horizontal = Margen).padding(top = 12.dp).fillMaxWidth(), estilo = EstiloBoton.CONTORNO)
                }
            }
        }
    }
}

private fun miles(n: Int) = "%,d".format(n).replace(',', '.')

/** El color, el nombre y lo que quiere decir cada estado del modelo. */
@Composable
private fun textoEstado(estado: String): Triple<Color, String, String> = when (estado) {
    "activo" -> Triple(LectorColors.Bien, "En uso", "Corrige los minutos con lo que tardan los buses de verdad: las llegadas, los buses sin GPS y el ritmo de cada bus en el mapa.")
    "esperando" -> Triple(LectorColors.Tarde, "Aprendiendo", "Ya está juntando historial. Se entrena cada hora y se empieza a usar apenas se equivoque menos que el horario.")
    else -> Triple(LectorColors.Muted, "Juntando datos", "Todavía no hay historial: los minutos salen del horario oficial, como antes.")
}

@Composable
private fun EstadoCorto(d: EstadoModelo) { val (color, titulo, _) = textoEstado(d.estado); EstadoPunto(titulo, color, vivo = d.estado == "activo") }

/** Una barra con su nombre y los segundos de error. */
@Composable
private fun Barra(nombre: String, segundos: Double, mayor: Double, color: Color) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Text(nombre, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.width(72.dp))
        Box(Modifier.weight(1f).height(12.dp).clip(SuaveShape(6.dp)).background(LectorColors.CardHigh)) { Box(Modifier.fillMaxWidth((segundos / mayor).toFloat().coerceIn(.02f, 1f)).fillMaxHeight().clip(SuaveShape(6.dp)).background(color)) }
        Text("${segundos.toInt()} s", style = LectorType.Fila.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold), color = LectorColors.Text, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.widthIn(min = 54.dp))
    }
}

@Composable
private fun Datos(vararg filas: Pair<String, String>) = Lista(filas.map { (t, v) -> { Dato(t, v) } }, sangria = 12.dp)

@Composable
private fun Dato(titulo: String, valor: String, icono: androidx.compose.ui.graphics.vector.ImageVector? = null) =
    Fila(titulo, icono = icono, modifier = Modifier.semantics(mergeDescendants = true) {}, derecha = { Text(valor, style = LectorType.Body.copy(fontFeatureSettings = "tnum"), color = LectorColors.Muted, maxLines = 1) })

private fun haceCuanto(iso: String): String = runCatching {
    val min = java.time.Duration.between(java.time.Instant.parse(iso), java.time.Instant.now()).toMinutes()
    when { min < 1 -> "hace un momento"; min < 60 -> "hace $min min"; min < 1440 -> "hace ${min / 60} h"; else -> "hace ${min / 1440} días" }
}.getOrDefault("")
