package co.saerling.rutas.ui.rutas

import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Accessible
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.saerling.rutas.data.Arrival
import co.saerling.rutas.data.Stop
import co.saerling.rutas.ui.*
import co.saerling.rutas.ui.mochy.revealOnAppear
import co.saerling.rutas.fx.pulso

/** Margen lateral de las páginas, el de Mochy. */
val Margen = 20.dp
/** Espacio libre al final de cada lista para que la barra flotante no tape la última fila. */
val FinLista @Composable get() = SobreBarra + 28.dp + SobreBarraFlota.alto + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

/** Cuánto ocupa lo que flota sobre la barra de pestañas (el viaje en curso o «¿En qué bus vas?»); 0 si no hay nada. */
object SobreBarraFlota { var alto by androidx.compose.runtime.mutableStateOf(0.dp) }

/**
 * Página de pestaña como las de Mochy: título grande que se encoge al hacer scroll, contenido en una lista perezosa
 * y cada fila entra con su revelado (fundido y subida) la primera vez que aparece.
 */
@Composable
fun PaginaPestana(
    titulo: String,
    subtitulo: String? = null,
    estado: LazyListState = rememberLazyListState(),
    arriba: (@Composable () -> Unit)? = null,
    atras: (() -> Unit)? = null,
    contenido: LazyListScope.() -> Unit,
) {
    // derivedStateOf: la página solo se recompone cuando cruza el umbral, no en cada cuadro del scroll.
    val desplazado by androidx.compose.runtime.remember(estado) {
        androidx.compose.runtime.derivedStateOf { estado.firstVisibleItemIndex > 0 || estado.firstVisibleItemScrollOffset > 150 }
    }
    Box(Modifier.fillMaxSize().then(if (atras != null) Modifier.fondoLuz() else Modifier)) {
        LazyColumn(state = estado, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = FinLista)) {
            item("titulo") {
                Column(Modifier.statusBarsPadding().padding(horizontal = Margen).padding(top = 72.dp, bottom = 12.dp)) {
                    Text(titulo, style = LectorType.Display, color = LectorColors.Text)
                    if (subtitulo != null) Text(subtitulo, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 2.dp))
                }
            }
            if (arriba != null) item("arriba") { arriba() }
            contenido()
        }
        // Al deslizar, el título se pliega en una píldora de cristal mate arriba; la esfera de volver nunca se va.
        VeloEstado(desplazado, extra = 64.dp)
        Row(Modifier.statusBarsPadding().padding(horizontal = BordeFlotante).padding(top = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (atras != null) Esfera(Icons.AutoMirrored.Rounded.ArrowBack, "Atrás", atras) else SignoArriba()
            Box(Modifier.weight(1f).padding(horizontal = 8.dp), Alignment.Center) { TituloPlegado(titulo, desplazado) }
            Spacer(Modifier.width(48.dp))
        }
    }
}

/** Una tarjeta de Mochy: superelipse, color de campo, se hunde y rebota al tocarla. */
@Composable
fun Tarjeta(
    modifier: Modifier = Modifier,
    radio: Dp = 20.dp,
    color: Color = LectorColors.Card,
    onClick: (() -> Unit)? = null,
    contenido: @Composable ColumnScope.() -> Unit,
) {
    val forma = SuaveShape(radio)
    Column(
        modifier.fillMaxWidth().clip(forma).background(color).border(1.dp, LectorColors.GlassBorder, forma)
            .then(if (onClick != null) Modifier.pressable { Tacto.tic(); onClick() } else Modifier)
            .padding(16.dp),
        content = contenido,
    )
}

/** Etiqueta pequeña sobre una tarjeta o una lista corta, como en Paradero: Geist Mono en mayúsculas. */
@Composable
fun Seccion(texto: String, modifier: Modifier = Modifier) {
    Text(texto.uppercase(), style = LectorType.Eyebrow, color = LectorColors.Muted,
        modifier = modifier.padding(horizontal = Margen).padding(top = 24.dp, bottom = 8.dp).semantics { heading() })
}

/** Título de una parte de la página en serif de 24 («Salen cerca de ti», «15 paradas»), con un detalle opcional debajo. */
@Composable
fun Parte(texto: String, detalle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = Margen).padding(top = 32.dp, bottom = 12.dp).semantics(mergeDescendants = true) { heading() }) {
        Text(texto, style = LectorType.Serif, color = LectorColors.Text)
        if (detalle != null) Text(detalle, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * El código de una ruta como en Paradero: Geist Mono, borde fino y la marca de su sistema delante (cuadrado troncal,
 * círculo zonal, rombo alimentador, barra TransMiCable), así se lee también sin color. [solida]: sobre tinta, para el
 * código principal de una pantalla.
 */
@Composable
fun Insignia(codigo: String, sistema: String?, grande: Boolean = false, solida: Boolean = grande) {
    val forma = SuaveShape(if (grande) 10.dp else 8.dp)
    val tinta = if (solida) LectorColors.Bg else LectorColors.Text
    Row(
        Modifier.clip(forma)
            .then(if (solida) Modifier.background(LectorColors.Text) else Modifier.background(LectorColors.Placa))
            .padding(horizontal = if (grande) 11.dp else 8.dp, vertical = if (grande) 5.dp else 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MarcaSistema(sistema, if (grande) 8.dp else 6.dp)
        Spacer(Modifier.width(if (grande) 7.dp else 5.dp))
        Text(codigo, color = tinta, fontFamily = co.saerling.rutas.GeistMono, fontWeight = FontWeight.Medium,
            fontSize = if (grande) 18.sp else 13.sp, lineHeight = if (grande) 22.sp else 16.sp, maxLines = 1)
    }
}

/** La marca de cada parte del sistema (Paradero, route-badge.tsx): forma además de color. */
@Composable
fun MarcaSistema(sistema: String?, d: Dp) {
    val color = colorSistema(sistema)
    val ancho = if (sistema == "transmicable") d * 1.6f else d
    androidx.compose.foundation.Canvas(Modifier.size(ancho, d)) {
        val w = size.width; val h = size.height
        when (sistema) {
            "troncal", "dual" -> drawRoundRect(color, cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()))
            "zonal_urbano", "zonal_complementario", "zonal_especial" -> drawCircle(color, h / 2)
            "alimentador" -> {
                val c = androidx.compose.ui.geometry.Offset(w / 2, h / 2); val r = h * 0.5f
                drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close() }, color)
            }
            "transmicable" -> drawRoundRect(color, topLeft = androidx.compose.ui.geometry.Offset(0f, h * 0.2f), size = androidx.compose.ui.geometry.Size(w, h * 0.6f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(h))
            else -> drawCircle(color, h / 2 - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
        }
    }
}

/**
 * Minutos que faltan, a la derecha de cada fila («● 1 min», «● Llegando»), con el punto verde solo si el dato es en
 * vivo: sin él, es del horario. Los minutos nunca se redondean hacia arriba.
 */
@Composable
fun Minutos(a: Arrival, feedVivo: Boolean, grande: Boolean = false) = Minutos(a.minutes, feedVivo && a.basis != "scheduled", grande)

@Composable
fun Minutos(m: Int?, vivo: Boolean, grande: Boolean = false) {
    val dicho = "${if (m == null) "Sin dato" else if (m <= 0) "Llegando" else "$m ${if (m == 1) "minuto" else "minutos"}"}, ${if (vivo) "en vivo" else "según horario"}"
    Row(Modifier.clearAndSetSemantics { contentDescription = dicho }, verticalAlignment = Alignment.CenterVertically) {
        if (vivo) { PuntoVivo(if (grande) 8.dp else 6.dp); Spacer(Modifier.width(6.dp)) }
        val estilo = if (grande) LectorType.NumeroMedio else LectorType.Section.copy(fontWeight = FontWeight.SemiBold)
        when {
            m == null -> Text("—", style = estilo, color = LectorColors.Muted)
            m <= 0 -> Text("Llegando", style = if (grande) LectorType.Hero else estilo, color = LectorColors.Text, maxLines = 1)
            else -> {
                // Cada dígito rueda al cambiar, como un marcador.
                if (co.saerling.rutas.fx.fxOn("slidingnumber")) co.saerling.rutas.fx.NumeroFlow(m, estilo, color = LectorColors.Text)
                else Text("$m", style = estilo, color = LectorColors.Text)
                Text(" min", style = if (grande) LectorType.Section else LectorType.Body, color = LectorColors.Muted, maxLines = 1,
                    modifier = if (grande) Modifier.align(Alignment.Bottom).padding(bottom = 3.dp) else Modifier)
            }
        }
    }
}

/** «8:46 A. M.», la hora a la que llega, para la esquina de la tarjeta del próximo bus. */
fun horaLarga(minutos: Int): String {
    val t = java.time.ZonedDateTime.now(Bogota).plusMinutes(minutos.toLong())
    return "%d:%02d %s".format(if (t.hour % 12 == 0) 12 else t.hour % 12, t.minute, if (t.hour < 12) "A. M." else "P. M.")
}

/**
 * La tarjeta del próximo bus: rótulo y hora en mono, la placa negra con el código, el destino en grande, y abajo el
 * estado a la izquierda y los minutos a la derecha. Es la misma en Cerca, en el paradero y en el viaje.
 */
@Composable
fun TarjetaProximo(
    codigo: String, sistema: String?, destino: String, minutos: Int?, vivo: Boolean, estado: String, colorEstado: Color,
    modifier: Modifier = Modifier, detalle: String? = null, rotulo: String = "Próximo bus", accion: (@Composable () -> Unit)? = null,
    alTocar: (() -> Unit)? = null, pie: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Tarjeta(modifier, onClick = alTocar) {
        Row(Modifier.heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(rotulo.uppercase(), style = LectorType.Eyebrow, color = LectorColors.Muted, modifier = Modifier.weight(1f))
            if (minutos != null) Text(horaLarga(minutos.coerceAtLeast(0)), style = LectorType.Eyebrow, color = LectorColors.Muted)
            accion?.invoke()
        }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Insignia(codigo, sistema, grande = true)
            Spacer(Modifier.width(12.dp))
            Text(destino, style = LectorType.Hero.copy(fontSize = 22.sp, lineHeight = 26.sp), color = LectorColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        if (detalle != null) Text(detalle, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            EstadoPunto(estado, colorEstado, Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            if (minutos != null) Minutos(minutos, vivo, grande = true)
        }
        pie?.invoke(this)
    }
}

/**
 * El punto verde de «en vivo». Quieto, con un halo suave: antes cada punto parpadeaba con su propia animación infinita
 * y, con varias filas en pantalla, el teléfono redibujaba a 60 cuadros por segundo sin parar (batería).
 */
@Composable
fun PuntoVivo(tam: Dp = 8.dp, sobreClaro: Boolean = false) {
    val verde = if (sobreClaro) Color(0xFF1F7A4A) else LectorColors.Bien
    Box(Modifier.size(tam + 4.dp).clip(CircleShape).background(verde.copy(alpha = 0.25f)), Alignment.Center) {
        Box(Modifier.size(tam).clip(CircleShape).background(verde))
    }
}

/** Fila de paradero o estación: icono, nombre, distancia y las rutas que pasan. */
@Composable
fun FilaParadero(s: Stop, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().resaltable { Tacto.tic(); onClick() }.padding(horizontal = Margen, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(SuaveShape(14.dp)).background(LectorColors.CardHigh), Alignment.Center) {
            Icon(if (s.kind == "station") Icons.Rounded.Train else Icons.Rounded.DirectionsBus, null, tint = LectorColors.Text, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, style = LectorType.Section, color = LectorColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(if (s.kind == "station") "Estación" else "Paradero SITP", s.distanceM?.let { distancia(it) }).joinToString(" · "),
                    style = LectorType.Label, color = LectorColors.Muted,
                )
                if (s.accessible) { Spacer(Modifier.width(6.dp)); Icon(Icons.Rounded.Accessible, "Accesible", tint = LectorColors.Muted, modifier = Modifier.size(14.dp)) }
            }
            if (s.routes.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                // Las insignias bajan de línea en vez de salirse de la fila.
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    s.routes.take(8).forEach { Insignia(it.code, it.system) }
                    if (s.routes.size > 8) Text("+${s.routes.size - 8}", style = LectorType.Label, color = LectorColors.Muted, modifier = Modifier.align(Alignment.CenterVertically))
                }
            }
        }
    }
}

fun distancia(m: Double): String = if (m < 1000) "${m.toInt()} m · ${(m / 80).toInt().coerceAtLeast(1)} min a pie" else "%.1f km".format(m / 1000)

private val Bogota: java.time.ZoneId = java.time.ZoneId.of("America/Bogota")

fun hora(iso: String?): String = runCatching {
    java.time.OffsetDateTime.parse(iso).atZoneSameInstant(Bogota).toLocalTime().let { "%d:%02d".format(it.hour, it.minute) }
}.getOrDefault("")

/** Hora de un instante (epoch ms) igual que [hora]: «7:05», «18:40», en hora de Bogotá. */
fun horaMs(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(Bogota).toLocalTime().let { "%d:%02d".format(it.hour, it.minute) }

fun duracion(min: Int) = if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
fun pesos(cop: Int) = "$" + "%,d".format(cop).replace(',', '.')

/** Estado vacío o de error, con una acción opcional. */
@Composable
fun Vacio(titulo: String, cuerpo: String? = null, accion: String? = null, alAccion: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Margen, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(titulo, style = LectorType.Section, color = LectorColors.Text)
        if (cuerpo != null) Text(cuerpo, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 6.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (accion != null && alAccion != null) { Spacer(Modifier.height(16.dp)); BotonExpresivo(accion, null, alAccion) }
    }
}

/** Esqueleto de carga de Mochy (los «huesos» que brillan) con forma de filas. */
@Composable
fun CargandoFilas(filas: Int = 5) {
    BonesHost(Modifier.padding(horizontal = Margen)) {
        repeat(filas) {
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Bone(44.dp, 44.dp, forma = SuaveShape(14.dp))
                Spacer(Modifier.width(14.dp))
                Column { Bone(180.dp, 16.dp); Spacer(Modifier.height(8.dp)); Bone(110.dp, 12.dp) }
            }
        }
    }
}

/** Revelado de Mochy para cada fila de una lista (solo la primera vez que se ve). */
@Composable
fun Modifier.revelar(clave: String, retraso: Int = 0): Modifier = this.revealOnAppear(clave, Vistos, enabled = !Mov.reducido, delayMillis = retraso)

/** Filas ya reveladas en esta sesión: al volver con scroll no se animan otra vez. */
private val Vistos = co.saerling.rutas.ui.mochy.RevealSeenState()


/** Relleno de lo elegido o encendido y su letra: tinta sobre fondo, invertidos (filosofía de diseño). */
@Composable
fun rellenoActivo(): Pair<Color, Color> = LectorColors.Text to LectorColors.Bg

// ───────────────────────────── Estilo de Plata: frase en serif, dato grande y medidor ─────────────────────────────

/** Frase en Instrument Serif con una parte en cursiva, como los títulos de Plata («Tu B13 *llega en*»). */
fun fraseSerif(normal: String, cursiva: String = "", despues: String = ""): androidx.compose.ui.text.AnnotatedString =
    androidx.compose.ui.text.buildAnnotatedString {
        append(normal)
        if (cursiva.isNotEmpty()) {
            pushStyle(androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic))
            append(cursiva)
            pop()
        }
        append(despues)
    }

/** El dato principal grande (Copilot) con su unidad pequeña al lado: «3 min», «7:42 p. m.». */
@Composable
fun DatoGrande(valor: String, unidad: String = "", modifier: Modifier = Modifier, tam: androidx.compose.ui.unit.TextUnit = 54.sp) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(valor, style = LectorType.Numero.copy(fontSize = tam, lineHeight = tam * 1.04f), color = LectorColors.Text, maxLines = 1)
        if (unidad.isNotEmpty()) Text(unidad, style = LectorType.Section.copy(fontWeight = FontWeight.Medium, fontSize = (tam.value * 0.36f).sp), color = LectorColors.Text,
            maxLines = 1, modifier = Modifier.padding(start = 4.dp, bottom = (tam.value * 0.12f).dp))
    }
}

/** Punto de color y texto corto: «a tiempo · en vivo», «2 min tarde», «según horario». */
@Composable
fun EstadoPunto(texto: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(texto, style = LectorType.Label, color = LectorColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Medidor de rayitas (Basil): medio círculo de marcas, pintadas hasta [lleno] en [color] y el resto en gris, con la
 * aguja en [aguja] (0 a 1). Se dibuja en un solo Canvas: no se recompone más que su dueño.
 */
@Composable
fun Medidor(aguja: Float, lleno: Float, color: Color, modifier: Modifier = Modifier.size(132.dp, 78.dp), descripcion: String = "") {
    val pista = LectorColors.PistaMedidor
    val tinta = LectorColors.Text
    androidx.compose.foundation.Canvas(modifier.semantics { if (descripcion.isNotEmpty()) contentDescription = descripcion }) {
        val n = 41
        val cx = size.width / 2f
        val cy = size.height - 4.dp.toPx()
        val r1 = minOf(size.width / 2f, size.height) - 6.dp.toPx()
        val corto = 11.dp.toPx()
        val largo = 15.dp.toPx()
        for (i in 0 until n) {
            val f = i / (n - 1f)
            val a = Math.PI * (1 - f)
            val grande = i % 5 == 0
            val r2 = r1 - if (grande) largo else corto
            val c = kotlin.math.cos(a).toFloat(); val s = kotlin.math.sin(a).toFloat()
            drawLine(if (f <= lleno) color else pista, androidx.compose.ui.geometry.Offset(cx + r1 * c, cy - r1 * s), androidx.compose.ui.geometry.Offset(cx + r2 * c, cy - r2 * s),
                strokeWidth = (if (grande) 2.2f else 1.5f).dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
        val a = Math.PI * (1 - aguja.coerceIn(0f, 1f))
        val ra = r1 - largo - 6.dp.toPx()
        drawLine(tinta, androidx.compose.ui.geometry.Offset(cx, cy), androidx.compose.ui.geometry.Offset(cx + ra * kotlin.math.cos(a).toFloat(), cy - ra * kotlin.math.sin(a).toFloat()),
            strokeWidth = 2.2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(tinta, 4.5.dp.toPx(), androidx.compose.ui.geometry.Offset(cx, cy))
    }
}
