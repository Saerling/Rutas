package co.saerling.rutas.ui.rutas

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.layout
import co.saerling.rutas.data.PASAJE_COP
import co.saerling.rutas.data.TuLlave
import co.saerling.rutas.ui.*

/** El último saldo leído, para verlo en Cerca sin acercar la tarjeta. Solo en el teléfono; el número no se guarda. */
object UltimoSaldo {
    var saldo by mutableStateOf<Int?>(null); private set
    var cuando by mutableLongStateOf(0L); private set
    fun iniciar(c: Context) {
        val p = c.getSharedPreferences("tullave", Context.MODE_PRIVATE)
        saldo = p.getInt("saldo", -1).takeIf { it >= 0 }; cuando = p.getLong("cuando", 0)
    }
    fun guardar(c: Context, valor: Int) {
        saldo = valor; cuando = System.currentTimeMillis()
        c.getSharedPreferences("tullave", Context.MODE_PRIVATE).edit().putInt("saldo", valor).putLong("cuando", cuando).apply()
    }
    fun hace(): String {
        val m = ((System.currentTimeMillis() - cuando) / 60_000).toInt()
        return when { m < 1 -> "ahora"; m < 60 -> "hace $m min"; m < 1440 -> "hace ${m / 60} h"; else -> "hace ${m / 1440} d" }
    }
}

/** Solo para las capturas de prueba: una tarjeta ya leída. */
object TarjetaPrueba { var dato: TuLlave.Tarjeta? = null }

/**
 * TuLlave, como en Paradero: se lee sola al abrir, muestra el saldo grande con la hora de lectura, si quedó debiendo,
 * el número y los movimientos por mes. Además: cuántos pasajes te alcanzan, el resumen del mes y la tarjeta dibujada.
 */
@Composable
fun TarjetaScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val actividad = ctx as? Activity
    var intento by remember { mutableIntStateOf(0) }
    var estado by remember { mutableStateOf<TuLlave.Lectura?>(null) }
    var leidaA by remember { mutableStateOf<String?>(null) }
    var sinTarjeta by remember { mutableStateOf(false) }
    val conNfc = actividad != null && TuLlave.tieneNfc(actividad)
    // El NFC se puede encender desde los ajustes rápidos sin salir: Android avisa cada cambio (sin sondear cada segundo).
    val activo by remember(ctx) { TuLlave.nfcActivo(ctx) }.collectAsState(initial = actividad != null && TuLlave.disponible(actividad))
    LaunchedEffect(intento, activo) {
        if (actividad == null || !activo) return@LaunchedEffect
        estado = null; sinTarjeta = false
        val r = kotlinx.coroutines.withTimeoutOrNull(60_000) { TuLlave.leer(actividad) }
        if (r == null) { sinTarjeta = true; return@LaunchedEffect }
        estado = r
        when (r) {
            is TuLlave.Lectura.Ok -> {
                Tacto.alternar(true); UltimoSaldo.guardar(ctx, r.t.saldo)
                leidaA = java.time.LocalTime.now().let { "%d:%02d".format(it.hour, it.minute) }
            }
            else -> Tacto.rechazar()
        }
    }
    TarjetaPrueba.dato?.let { d -> LaunchedEffect(d) { estado = TuLlave.Lectura.Ok(d); leidaA = "7:45" } }
    // Por tipo, nunca por el nombre de la clase: en el APK final R8 renombra las clases y el nombre deja de ser «Ok».
    val clave = when {
        estado is TuLlave.Lectura.Ok -> "Ok"
        !conNfc -> "sin"; !activo -> "apagado"; sinTarjeta -> "Tiempo"
        estado is TuLlave.Lectura.NoEsTuLlave -> "NoEsTuLlave"
        estado is TuLlave.Lectura.SeSolto -> "SeSolto"
        else -> "esperando"
    }

    // «Leer otra vez» queda siempre a la mano, salvo mientras se lee o si el teléfono no puede.
    PaginaPestana("Tu TuLlave", atras = onBack, pie = if (clave in setOf("sin", "apagado", "esperando")) null else { { BotonExpresivo("Leer otra vez", Icons.Rounded.Contactless, { intento++ }, Modifier.weight(1f), estilo = EstiloBoton.RELLENO, alto = 50.dp) } }) {
        item("tarjeta") {
            AnimatedContent(
                targetState = clave,
                transitionSpec = { (fadeIn(tween(260)) + scaleIn(spring(dampingRatio = 0.8f, stiffness = 300f), initialScale = 0.94f)) togetherWith fadeOut(tween(160)) },
                label = "tullave",
            ) { k ->
                Column(Modifier.padding(horizontal = Margen)) {
                    when (k) {
                        "sin" -> Fallo("Este teléfono no lee tarjetas", "Necesitas un teléfono con NFC.")
                        "apagado" -> Tarjeta {
                            Icon(Icons.Rounded.Nfc, null, tint = LectorColors.Text, modifier = Modifier.size(30.dp))
                            Text("Activa el NFC", style = LectorType.Hero, color = LectorColors.Text, modifier = Modifier.padding(top = 10.dp))
                            Text("Está en los ajustes rápidos del celular. Apenas lo enciendas, empezamos a leer.", style = LectorType.Body, color = LectorColors.Muted)
                            Spacer(Modifier.height(16.dp))
                            BotonExpresivo("Abrir ajustes de NFC", Icons.Rounded.Settings, {
                                // Algunos teléfonos no tienen esa pantalla: se prueba la de conexiones y, si no, se avisa.
                                runCatching { ctx.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
                                    .recoverCatching { ctx.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                                    .onFailure { Avisos.mostrar("Activa el NFC desde los ajustes rápidos del celular") }
                            }, estilo = EstiloBoton.RELLENO)
                        }
                        "Ok" -> (estado as? TuLlave.Lectura.Ok)?.let { Resultado(it.t, leidaA) }
                        "NoEsTuLlave" -> Fallo("No es una TuLlave", "Esa tarjeta no respondió como una TuLlave. Prueba con tu tarjeta de TransMilenio.")
                        "SeSolto" -> Fallo("Se movió la tarjeta", "Déjala quieta contra el teléfono hasta que vibre, y vuelve a intentar.")
                        "Tiempo" -> Fallo("No encontramos la tarjeta", "Acércala más y déjala quieta. Si tiene funda, sácala.")
                        else -> Esperando()
                    }
                }
            }
        }
        item("privado") {
            Row(Modifier.padding(horizontal = Margen + 3.dp).padding(top = 18.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.Lock, null, tint = LectorColors.Muted, modifier = Modifier.size(15.dp).padding(top = 2.dp))
                Spacer(Modifier.width(8.dp))
                Text("La lectura pasa en tu teléfono. El número de la tarjeta no sale de él y no lo guardamos.", style = LectorType.Label, color = LectorColors.Muted)
            }
        }
    }
}

@Composable
private fun Fallo(titulo: String, cuerpo: String) = Tarjeta {
    Text(titulo, style = LectorType.Fila.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Text)
    Text(cuerpo, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 4.dp))
}

/** Anillos que laten desde la tarjeta mientras espera que la acerques, como las ondas del NFC. */
@Composable
private fun Esperando() {
    val acento = LectorColors.Acento
    val t = rememberInfiniteTransition(label = "nfc")
    val onda by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "onda")
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(260.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                if (!Mov.reducido) for (i in 0..2) {
                    val f = (onda + i / 3f) % 1f
                    drawCircle(acento.copy(alpha = (1f - f) * 0.5f), radius = 70.dp.toPx() + f * 70.dp.toPx(), style = Stroke(2.dp.toPx()))
                }
            }
            DibujoTarjeta(Modifier.size(170.dp, 108.dp), null)
        }
        Text("Mira el saldo de tu TuLlave", style = LectorType.Hero, color = LectorColors.Text, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text("Acerca la tarjeta a la parte de atrás del teléfono y déjala quieta hasta que vibre.", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 6.dp, start = 12.dp, end = 12.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** La tarjeta dibujada: la luz del ícono, el chip y el número cuando se conoce. */
@Composable
private fun DibujoTarjeta(modifier: Modifier, numero: String?, chica: Boolean = numero == null) {
    val forma = SuaveShape(if (chica) 18.dp else 26.dp)
    Box(modifier.clip(forma).background(Color(0xFF5A1206)).border(1.dp, Color.White.copy(alpha = .12f), forma)) {
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(co.saerling.rutas.R.drawable.ic_luz), null, Modifier.matchParentSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = androidx.compose.ui.BiasAlignment(.2f, -.4f))
        // Un velo, para que lo blanco se lea sobre lo más claro de la luz.
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .22f), Color.Black.copy(alpha = .34f)))))
        Box(Modifier.matchParentSize().padding(horizontal = if (chica) 13.dp else 18.dp, vertical = if (chica) 12.dp else 17.dp)) {
            Box(Modifier.size(34.dp, 25.dp).clip(SuaveShape(6.dp)).background(Color(0xFFF3CD84)))
            Text("TuLlave", color = Color.White, style = LectorType.Fila.copy(fontWeight = FontWeight.SemiBold, fontSize = if (chica) 15.sp else 17.sp), modifier = Modifier.align(Alignment.TopEnd))
            if (numero != null) Text(TuLlave.agrupar(numero), color = Color.White, fontFamily = co.saerling.rutas.GeistMono, fontWeight = FontWeight.Medium, fontSize = 16.sp, letterSpacing = 1.sp, modifier = Modifier.align(Alignment.BottomStart))
        }
    }
}

@Composable
private fun Resultado(t: TuLlave.Tarjeta, leidaA: String?) {
    val ctx = LocalContext.current
    Column {
        DibujoTarjeta(Modifier.fillMaxWidth().height(206.dp), t.numero.ifBlank { null }, chica = false)
        Text("SALDO EN LA TARJETA", style = LectorType.Eyebrow, color = LectorColors.Etiqueta, modifier = Modifier.padding(start = 3.dp, top = 18.dp))
        Text(if (t.saldo < 0) "−${pesos(-t.saldo)}" else pesos(t.saldo), style = LectorType.Numero.copy(fontSize = 60.sp, lineHeight = 64.sp), color = if (t.saldo < 0) LectorColors.Error else LectorColors.Text, maxLines = 1, modifier = Modifier.padding(horizontal = 2.dp))
        val viajes = (t.saldo / PASAJE_COP).coerceAtLeast(0)
        Text(listOfNotNull(leidaA?.let { "Leído a las $it." }, if (viajes == 0) "No te alcanza para un pasaje, que vale ${pesos(PASAJE_COP)}." else "Te alcanza para $viajes pasaje${if (viajes > 1) "s" else ""}.").joinToString(" "),
            style = LectorType.Body, color = if (viajes == 0) LectorColors.Error else LectorColors.Muted, modifier = Modifier.padding(start = 3.dp, bottom = 14.dp))
        CalculadoraRecarga(t)
        if (t.saldo < 0) Nota("La tarjeta quedó debiendo ${pesos(-t.saldo)}. Se descuenta de tu próxima recarga.")
        Nota("Una recarga en línea aparece aquí cuando la cargas en un validador o un punto de recarga.")

        // Resumen del mes en curso, con lo que guarda la tarjeta (sus últimos movimientos).
        val mes = java.time.LocalDate.now().toString().take(7)
        val delMes = t.movimientos.filter { it.fecha?.startsWith(mes) == true }
        if (delMes.isNotEmpty()) {
            Seccion("Este mes", margen = 5.dp)
            Tarjeta { TresDatos(listOf(
                Dato3("Viajes", "${delMes.count { it.tipo == TuLlave.Tipo.VIAJE }}"),
                Dato3("Gastado", pesos(delMes.filter { it.tipo == TuLlave.Tipo.VIAJE }.sumOf { it.valor })),
                Dato3("Recargado", pesos(delMes.filter { it.tipo == TuLlave.Tipo.RECARGA }.sumOf { it.valor })),
            )) }
        }

        // Por mes, en el orden que los guarda la tarjeta (más nuevo primero); los sin fecha al final.
        val (conFecha, sinFecha) = t.movimientos.partition { it.fecha != null }
        val meses = conFecha.groupBy { it.fecha!!.take(7) }.toList() + if (sinFecha.isNotEmpty()) listOf(null to sinFecha) else emptyList()
        Seccion("Movimientos", if (meses.isEmpty()) null else nombreMes(meses.first().first), margen = 5.dp)
        if (meses.isEmpty()) Text("La tarjeta no tiene movimientos guardados.", style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = 5.dp))
        meses.forEachIndexed { i, (m, lista) ->
            if (i > 0) Seccion(nombreMes(m), margen = 5.dp)
            Lista(lista.map { mv -> { FilaMovimiento(mv) } }, Modifier.sinMargen())
        }

        if (t.numero.isNotBlank()) BotonExpresivo("Copiar número", Icons.Rounded.ContentCopy, {
            val cb = ctx.getSystemService(android.content.ClipboardManager::class.java)
            cb?.setPrimaryClip(android.content.ClipData.newPlainText("TuLlave", t.numero.uppercase()))
            Tacto.tic(); Avisos.mostrar("Número copiado")
        }, Modifier.padding(top = 12.dp).fillMaxWidth(), estilo = EstiloBoton.CONTORNO)
    }
}

/** [Lista] trae el margen de la página; aquí ya está puesto. */
private fun Modifier.sinMargen() = this.then(Modifier.layout { m, c ->
    val extra = (Margen * 2).roundToPx(); val p = m.measure(c.copy(minWidth = 0, maxWidth = c.maxWidth + extra)); layout(c.maxWidth, p.height) { p.place(-extra / 2, 0) }
})

/**
 * Cuánto recargar: le dices cuántos pasajes quieres tener y te dice cuánto falta (con la deuda, si quedó debiendo) y una
 * recarga redondeada a mil. Además estima tu ritmo de viajes con los movimientos que guarda la tarjeta y te propone
 * pasajes para una semana, dos o un mes, y hasta qué día te alcanza lo que tienes.
 */
@Composable
private fun CalculadoraRecarga(t: TuLlave.Tarjeta) {
    val hoy = java.time.LocalDate.now()
    val fechas = t.movimientos.filter { it.tipo == TuLlave.Tipo.VIAJE }.mapNotNull { m -> m.fecha?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() } }
        .filter { !it.isAfter(hoy) && java.time.temporal.ChronoUnit.DAYS.between(it, hoy) <= 35 }
    // Pasajes por día: los viajes guardados dividido entre los días que cubren (mínimo una semana, para no exagerar).
    val porDia = if (fechas.size >= 3) fechas.size / java.time.temporal.ChronoUnit.DAYS.between(fechas.min(), hoy).coerceAtLeast(7).toDouble() else null
    val sugeridos = porDia?.let { kotlin.math.ceil(it * 7).toInt().coerceAtLeast(1) } ?: 10
    var pasajes by rememberSaveable { mutableIntStateOf(sugeridos) }
    val alcanzan = (t.saldo / PASAJE_COP).coerceAtLeast(0)
    val falta = pasajes * PASAJE_COP - t.saldo
    val recarga = ((falta + 999) / 1000) * 1000
    Column(Modifier.fillMaxWidth().papel().padding(6.dp)) {
        Fila("Pasajes que quiero tener", icono = Icons.Rounded.CreditCard, largo = true, derecha = {
            Paso(Icons.Rounded.Remove, "Un pasaje menos") { pasajes = (pasajes - 1).coerceAtLeast(1) }
            Text("$pasajes", style = LectorType.Min.copy(fontSize = 19.sp), color = LectorColors.Text, modifier = Modifier.widthIn(min = 30.dp).semantics { contentDescription = "$pasajes pasajes" }, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Paso(Icons.Rounded.Add, "Un pasaje más") { pasajes = (pasajes + 1).coerceAtMost(99) }
        })
        Box(Modifier.padding(start = 58.dp).fillMaxWidth().height(1.dp).background(LectorColors.Linea))
        if (falta <= 0) Fila("No tienes que recargar", "Ya te alcanza para $pasajes pasaje${if (pasajes > 1) "s" else ""}", Icons.Rounded.Check, tinte = LectorColors.Bien, largo = true)
        else Fila("Recarga ${pesos(recarga)}", "Te faltan ${pesos(falta)}${if (t.saldo < 0) ", con los ${pesos(-t.saldo)} que quedó debiendo" else ""}, redondeado a mil. Cada pasaje vale ${pesos(PASAJE_COP)}; con transbordos puede sobrar un poco.", Icons.Rounded.ArrowUpward, acento = true, largo = true)
        if (porDia != null) Row(Modifier.padding(start = 8.dp, top = 2.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("1 semana" to 7, "2 semanas" to 14, "1 mes" to 30).forEach { (txt, d) ->
                val n = kotlin.math.ceil(porDia * d).toInt().coerceIn(1, 99)
                ChipSel("$txt, $n", n == pasajes) { pasajes = n }
            }
        }
    }
    if (porDia != null) {
        val dias = if (porDia > 0) (alcanzan / porDia).toInt() else 0
        val hasta = hoy.plusDays(dias.toLong())
        Nota("Sueles hacer unos ${"%.1f".format(porDia * 7).replace(".0", "")} viajes por semana" +
            if (alcanzan > 0) ": con lo que tienes te alcanza más o menos hasta el ${hasta.dayOfMonth} de ${MESES[hasta.monthValue - 1]}." else ".")
    }
}

@Composable
private fun Paso(icono: androidx.compose.ui.graphics.vector.ImageVector, descripcion: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).pressable { Tacto.tic(); onClick() }.semantics { contentDescription = descripcion; role = androidx.compose.ui.semantics.Role.Button }, Alignment.Center) {
        Box(Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape).background(LectorColors.CardHigh), Alignment.Center) { Icon(icono, null, tint = LectorColors.Text, modifier = Modifier.size(18.dp)) }
    }
}

@Composable
private fun Nota(texto: String) = Text(texto, style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.padding(horizontal = 3.dp).padding(top = 10.dp))

private val MESES = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
private fun nombreMes(ym: String?): String = ym?.let { runCatching { "${MESES[it.substring(5, 7).toInt() - 1]} ${it.take(4)}" }.getOrNull() } ?: "Sin fecha"

@Composable
private fun FilaMovimiento(m: TuLlave.Movimiento) {
    val (icono, texto, signo) = when (m.tipo) {
        TuLlave.Tipo.VIAJE -> Triple(Icons.Rounded.DirectionsBus, "Viaje", "−")
        TuLlave.Tipo.RECARGA -> Triple(Icons.Rounded.AddCard, "Recarga", "+")
        TuLlave.Tipo.RECARGA_ANULADA -> Triple(Icons.Rounded.Undo, "Recarga anulada", "−")
        TuLlave.Tipo.OTRO -> Triple(Icons.Rounded.SwapHoriz, "Movimiento", "")
    }
    Fila(texto, m.fecha?.let { f -> "${f.substring(8, 10).trimStart('0')} ${MESES[f.substring(5, 7).toInt() - 1].take(3)}, ${f.substring(11, 16)}" } ?: "Sin fecha", icono,
        modifier = Modifier.semantics(mergeDescendants = true) {}, tinte = if (signo == "+") LectorColors.Bien else null, derecha = {
            Column(horizontalAlignment = Alignment.End) {
                Text("$signo${pesos(m.valor)}", style = LectorType.Fila.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = if (signo == "+") LectorColors.Bien else LectorColors.Text)
                Text("Quedó en ${pesos(m.saldoDespues)}", style = LectorType.Label, color = LectorColors.Muted)
            }
        })
}
