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
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.em
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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

/** Margen lateral de las páginas. */
val Margen = 16.dp
/** Espacio libre al final de cada lista para que la barra flotante no tape la última fila. */
val FinLista @Composable get() = SobreBarra + 34.dp + SobreBarraFlota.alto + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

/** Cuánto ocupa lo que flota sobre la barra de pestañas (el viaje en curso o «¿En qué bus vas?»); 0 si no hay nada. */
object SobreBarraFlota { var alto by androidx.compose.runtime.mutableStateOf(0.dp) }

/**
 * Página de lista. En una pestaña ([atras] nulo), el título grande va arriba y se desliza con todo; en una página que se
 * abre encima, además, la esfera de volver se queda y el título aparece pequeño al centro. [pie]: sus botones, abajo.
 */
@Composable
fun PaginaPestana(
    titulo: String,
    subtitulo: String? = null,
    estado: LazyListState = rememberLazyListState(),
    arriba: (@Composable () -> Unit)? = null,
    atras: (() -> Unit)? = null,
    /** Algo a la derecha del título (en una pestaña) o de la barra de arriba (en una página). */
    derecha: (@Composable () -> Unit)? = null,
    /** El detalle bajo el título, cuando no es solo texto. */
    bajoTitulo: (@Composable () -> Unit)? = null,
    pie: (@Composable RowScope.() -> Unit)? = null,
    contenido: LazyListScope.() -> Unit,
) {
    // derivedStateOf: la página solo se recompone cuando cruza el umbral, no en cada cuadro del scroll.
    val densidad = androidx.compose.ui.platform.LocalDensity.current.density
    val desplazado by androidx.compose.runtime.remember(estado) {
        androidx.compose.runtime.derivedStateOf { estado.firstVisibleItemIndex > 0 || estado.firstVisibleItemScrollOffset > 46 * densidad }
    }
    Box(Modifier.fillMaxSize().then(if (atras != null) Modifier.background(LectorColors.Bg) else Modifier)) {
        val abajo = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(state = estado, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = if (atras == null) FinLista else abajo + if (pie != null) FinPie else 40.dp)) {
            item("titulo") {
                Row(Modifier.statusBarsPadding().padding(horizontal = Margen).padding(top = if (atras != null) 58.dp else 10.dp, bottom = 14.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(horizontal = 2.dp)) {
                        Text(titulo, style = LectorType.Display, color = LectorColors.Text, modifier = Modifier.semantics { heading() })
                        if (bajoTitulo != null) Box(Modifier.padding(top = 3.dp)) { bajoTitulo() }
                        else if (subtitulo != null) Text(subtitulo, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 3.dp))
                    }
                    if (atras == null) derecha?.invoke()
                }
            }
            if (arriba != null) item("arriba") { arriba() }
            contenido()
        }
        if (pie != null) PieDePagina(pie)
        VeloEstado(atras != null || desplazado, extra = if (atras != null) 62.dp else 12.dp)
        if (atras != null) Row(Modifier.statusBarsPadding().padding(horizontal = Margen - 3.dp).padding(top = 4.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Esfera(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", atras)
            Box(Modifier.weight(1f).padding(horizontal = 8.dp), Alignment.Center) { TituloPlegado(titulo, desplazado) }
            if (derecha != null) derecha() else Spacer(Modifier.width(48.dp))
        }
    }
}

/** El papel de tarjetas y listas: macizo, con un borde finísimo. */
fun Modifier.papel(radio: Dp = 26.dp, color: Color = LectorColors.Card): Modifier {
    val forma = SuaveShape(radio)
    return clip(forma).background(color).border(1.dp, LectorColors.GlassBorder, forma)
}

/** Una tarjeta: papel macizo que se hunde y rebota al tocarla. */
@Composable
fun Tarjeta(
    modifier: Modifier = Modifier,
    radio: Dp = 26.dp,
    color: Color = LectorColors.Card,
    onClick: (() -> Unit)? = null,
    contenido: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth().papel(radio, color)
            .then(if (onClick != null) Modifier.pressable { Tacto.tic(); onClick() } else Modifier)
            .padding(16.dp),
        content = contenido,
    )
}

/** Dónde empieza la línea que separa dos filas con ícono. */
private val TrasIcono = 58.dp

/** Varias filas en un solo papel, separadas por una línea fina. Los nulos no salen: sirve para filas que a veces no están. */
@Composable
fun Lista(filas: List<(@Composable () -> Unit)?>, modifier: Modifier = Modifier, sangria: Dp = TrasIcono) {
    val hay = filas.filterNotNull()
    if (hay.isEmpty()) return
    Column(modifier.padding(horizontal = Margen).fillMaxWidth().papel().padding(6.dp)) {
        hay.forEachIndexed { i, f -> if (i > 0) LineaFila(sangria); f() }
    }
}

@Composable
private fun LineaFila(sangria: Dp) { Box(Modifier.padding(start = sangria).fillMaxWidth().height(1.dp).background(LectorColors.Linea)) }

/** Una fila de una [Lista] que va suelta en una lista perezosa: cada una pinta su pedazo del papel. */
@Composable
fun TramoLista(i: Int, n: Int, modifier: Modifier = Modifier, sangria: Dp = TrasIcono, linea: Boolean = true, fila: @Composable () -> Unit) {
    val papel = LectorColors.Card; val borde = LectorColors.GlassBorder
    val primera = i == 0; val ultima = i == n - 1
    Column(
        modifier.padding(horizontal = Margen).fillMaxWidth().clip(androidx.compose.ui.graphics.RectangleShape).drawBehind {
            // El papel entero, corrido: de cada tramo solo se ve lo suyo, con sus esquinas y su borde.
            val r = 26.dp.toPx(); val g = 1.dp.toPx(); val sobra = r * 2
            val y = if (primera) 0f else -sobra; val h = size.height - y + if (ultima) 0f else sobra
            drawRoundRect(papel, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(r))
            drawRoundRect(borde, androidx.compose.ui.geometry.Offset(g / 2, y + g / 2), androidx.compose.ui.geometry.Size(size.width - g, h - g), androidx.compose.ui.geometry.CornerRadius(r - g / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(g))
        }.padding(horizontal = 6.dp).padding(top = if (primera) 6.dp else 0.dp, bottom = if (ultima) 6.dp else 0.dp),
    ) { if (!primera && linea) LineaFila(sangria); fila() }
}

/**
 * Una fila: a la izquierda su cuadro con ícono (o [marca]: una placa, un número), el nombre, el detalle y a la derecha
 * un dato, un interruptor o la flecha. [largo]: el texto baja de línea en vez de cortarse.
 */
@Composable
fun Fila(
    titulo: String, detalle: String? = null, icono: androidx.compose.ui.graphics.vector.ImageVector? = null, modifier: Modifier = Modifier,
    marca: (@Composable () -> Unit)? = null, acento: Boolean = false, tinte: Color? = null, largo: Boolean = false,
    derecha: (@Composable RowScope.() -> Unit)? = null, flecha: Boolean = derecha == null, bajo: (@Composable ColumnScope.() -> Unit)? = null, onClick: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.resaltable(radio = 20.dp, margenX = 0.dp) { Tacto.tic(); onClick() } else Modifier)
            .heightIn(min = 60.dp).padding(start = if (icono == null && marca == null) 10.dp else 8.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (marca != null) { marca(); Spacer(Modifier.width(12.dp)) }
        else if (icono != null) { CuadroIcono(icono, acento = acento, tinte = tinte); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) {
            Text(titulo, style = LectorType.Fila, color = LectorColors.Text, maxLines = if (largo) 3 else 1, overflow = TextOverflow.Ellipsis)
            if (!detalle.isNullOrBlank()) Text(detalle, style = LectorType.Label, color = LectorColors.Muted, maxLines = if (largo) 6 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
            bajo?.invoke(this)
        }
        if (derecha != null) { Spacer(Modifier.width(10.dp)); derecha() }
        if (flecha && onClick != null) { Spacer(Modifier.width(6.dp)); Icon(Icons.Rounded.ChevronRight, null, tint = LectorColors.Tenue, modifier = Modifier.size(20.dp)) }
    }
}

/** El cuadro de 44 con el ícono de una fila. [acento]: sobre el durazno, para lo que pide atención. */
@Composable
fun CuadroIcono(icono: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, acento: Boolean = false, tinte: Color? = null) {
    Box(modifier.size(44.dp).clip(SuaveShape(14.dp)).background(if (tinte != null) tinte.copy(alpha = .14f) else if (acento) LectorColors.AcentoSuave else LectorColors.CardHigh), Alignment.Center) {
        Icon(icono, null, tint = tinte ?: if (acento) LectorColors.Acento else LectorColors.Text, modifier = Modifier.size(20.dp))
    }
}

/** Título de una parte de la página: Geist Mono en mayúsculas, con un dato o un botón de texto a la derecha. */
@Composable
fun Seccion(texto: String, detalle: String? = null, modifier: Modifier = Modifier, accion: Pair<String, () -> Unit>? = null, vivo: Boolean = false, margen: Dp = Margen + 5.dp, arriba: Dp = 24.dp) {
    Row(modifier.fillMaxWidth().padding(horizontal = margen).padding(top = arriba, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(texto.uppercase(), style = LectorType.Eyebrow, color = LectorColors.Etiqueta, modifier = Modifier.weight(1f).semantics { heading() })
        if (vivo) { PuntoVivo(7.dp); Spacer(Modifier.width(6.dp)) }
        if (detalle != null) Text(detalle, style = LectorType.Eyebrow.copy(letterSpacing = 0.sp), color = LectorColors.Muted, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
        if (accion != null) Text(accion.first, style = LectorType.Label.copy(fontWeight = FontWeight.Medium), color = LectorColors.Acento,
            modifier = Modifier.padding(start = 10.dp).clip(CircleShape).semantics { role = androidx.compose.ui.semantics.Role.Button }.pressable { Tacto.tic(); accion.second() }.padding(horizontal = 6.dp, vertical = 4.dp))
    }
}

/**
 * Escoger una entre pocas: pista de 44 con la elegida rellena de tinta, que se desliza. [parejas]: todas del mismo ancho;
 * si no, según lo que dice cada una. [dichos]: lo que lee TalkBack.
 */
@Composable
fun Segmentado(opciones: List<String>, elegida: Int, modifier: Modifier = Modifier, parejas: Boolean = false, dichos: List<String> = opciones, alElegir: (Int) -> Unit) {
    val pesos = opciones.map { if (parejas) 1f else it.length + 4f }
    val total = pesos.sum()
    val salto = androidx.compose.animation.core.spring<Float>(dampingRatio = if (Mov.reducido) 1f else .84f, stiffness = if (Mov.reducido) 10_000f else 520f)
    val x by animateFloatAsState(pesos.take(elegida).sum() / total, salto, label = "x")
    val w by animateFloatAsState(pesos.getOrElse(elegida) { 0f } / total, salto, label = "w")
    val tinta = LectorColors.Text; val pista = LectorColors.CardHigh
    // 48 de alto para el dedo; el dibujo es la pista de 44.
    Row(modifier.fillMaxWidth().height(48.dp).drawBehind {
        val aire = 2.dp.toPx(); val m = 4.dp.toPx(); val h = size.height - aire * 2; val dentro = size.width - m * 2
        drawRoundRect(pista, androidx.compose.ui.geometry.Offset(0f, aire), androidx.compose.ui.geometry.Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
        drawRoundRect(tinta, androidx.compose.ui.geometry.Offset(m + dentro * x, aire + m), androidx.compose.ui.geometry.Size(dentro * w, h - m * 2), androidx.compose.ui.geometry.CornerRadius(h / 2 - m))
    }.padding(horizontal = 4.dp)) {
        opciones.forEachIndexed { i, t ->
            val sel = i == elegida
            val color by androidx.compose.animation.animateColorAsState(if (sel) LectorColors.Bg else LectorColors.Text, tween(180), label = "tinta")
            Box(
                Modifier.weight(pesos[i]).fillMaxHeight().clip(CircleShape).semantics(mergeDescendants = true) { contentDescription = dichos[i]; selected = sel; role = androidx.compose.ui.semantics.Role.Tab }
                    .pressable { if (!sel) { Tacto.tic(); alElegir(i) } }.padding(horizontal = 6.dp),
                Alignment.Center,
            ) { Text(t, style = LectorType.Fila.copy(fontSize = 14.5.sp), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics { }) }
        }
    }
}

/** El mismo color, tan oscuro como haga falta para llevar letra blanca encima (contraste de 4,5). */
fun Color.bajoBlanco(): Color { var c = this; while (c.luminance() > .183f) c = androidx.compose.ui.graphics.lerp(c, Color.Black, .06f); return c }

/** Un dato de [TresDatos]: su etiqueta, la cifra, su unidad y, si está en vivo, el verde. */
class Dato3(val etiqueta: String, val valor: String, val unidad: String = "", val vivo: Boolean = false)

/** Tres cifras en fila separadas por una línea fina: la etiqueta en mono y el dato debajo. */
@Composable
fun TresDatos(datos: List<Dato3>, modifier: Modifier = Modifier, grande: Boolean = false) {
    Row(modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
        datos.forEachIndexed { i, d ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(LectorColors.Linea))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}.padding(start = if (i > 0) 13.dp else 2.dp, top = 2.dp, bottom = 2.dp)) {
                Text(d.etiqueta.uppercase(), style = LectorType.Eyebrow.copy(fontSize = 11.5.sp, letterSpacing = 0.04.em), color = LectorColors.Muted, maxLines = 1)
                Text(androidx.compose.ui.text.buildAnnotatedString {
                    append(d.valor)
                    if (d.unidad.isNotEmpty()) { pushStyle(androidx.compose.ui.text.SpanStyle(fontSize = if (grande) 15.sp else 13.sp)); append(" " + d.unidad); pop() }
                }, style = if (grande) LectorType.NumeroMedio.copy(fontSize = 23.sp, lineHeight = 28.sp) else LectorType.Fila.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = if (d.vivo) LectorColors.Bien else LectorColors.Text, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

/** El encabezado de una página de detalle: su clase en mono, el nombre grande en serif y un detalle. */
@Composable
fun TituloPagina(titulo: String, etiqueta: String? = null, detalle: String? = null, modifier: Modifier = Modifier, marca: (@Composable () -> Unit)? = null, bajo: (@Composable () -> Unit)? = null) {
    Column(modifier.padding(horizontal = Margen + 3.dp).padding(bottom = 14.dp)) {
        if (marca != null) { marca(); Spacer(Modifier.height(10.dp)) }
        if (etiqueta != null) Text(etiqueta.uppercase(), style = LectorType.Eyebrow, color = LectorColors.Etiqueta)
        Text(titulo, style = LectorType.Display, color = LectorColors.Text, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = if (etiqueta != null) 4.dp else 0.dp).semantics { heading() })
        if (detalle != null) Text(detalle, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 4.dp))
        bajo?.invoke()
    }
}

/**
 * El código de una ruta: Geist Mono y la marca de su sistema delante (cuadrado troncal, círculo zonal, rombo alimentador,
 * barra TransMiCable), así se lee también sin color. [grande]: la placa de tinta, para el código principal.
 * [corta]: sin ancho mínimo, cuando van varias seguidas.
 */
@Composable
fun Insignia(codigo: String, sistema: String?, grande: Boolean = false, corta: Boolean = false) {
    val tinta = if (grande) LectorColors.Bg else LectorColors.Text
    Row(
        Modifier.height(if (grande) 38.dp else if (corta) 28.dp else 31.dp).widthIn(min = if (grande || corta) 0.dp else 62.dp)
            .clip(SuaveShape(if (grande) 11.dp else 9.dp)).background(if (grande) LectorColors.Text else LectorColors.Placa)
            .padding(start = if (grande) 10.dp else 8.dp, end = if (grande) 12.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sistema != null) { MarcaSistema(sistema, if (grande) 9.dp else 8.dp, sobrePlaca = !grande); Spacer(Modifier.width(if (grande) 8.dp else 7.dp)) }
        Text(codigo, color = tinta, fontFamily = co.saerling.rutas.GeistMono, fontWeight = FontWeight.Medium, letterSpacing = (-0.02).em,
            fontSize = if (grande) 20.sp else 14.5.sp, lineHeight = if (grande) 24.sp else 18.sp, maxLines = 1)
    }
}

/** La marca de cada parte del sistema (Paradero, route-badge.tsx): forma además de color. */
@Composable
fun MarcaSistema(sistema: String?, d: Dp, sobrePlaca: Boolean = false) {
    val color = colorSistema(sistema).let { if (sobrePlaca) LectorColors.linea(it) else it }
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
        if (vivo && !grande) { PuntoVivo(7.dp); Spacer(Modifier.width(7.dp)) }
        val estilo = if (grande) LectorType.NumeroMedio.copy(fontSize = 30.sp, lineHeight = 32.sp) else LectorType.Min
        when {
            m == null -> Text("—", style = estilo, color = LectorColors.Muted)
            m <= 0 -> Text("Llegando", style = if (grande) LectorType.Hero else LectorType.Fila.copy(fontWeight = FontWeight.SemiBold), color = LectorColors.Text, maxLines = 1)
            else -> {
                // Cada dígito rueda al cambiar, como un marcador.
                if (co.saerling.rutas.fx.fxOn("slidingnumber")) co.saerling.rutas.fx.NumeroFlow(m, estilo, color = LectorColors.Text)
                else Text("$m", style = estilo, color = LectorColors.Text)
                Text(" min", style = if (grande) LectorType.Fila.copy(fontSize = 17.sp, fontWeight = FontWeight.Normal) else LectorType.Body, color = if (grande) LectorColors.Text else LectorColors.Muted, maxLines = 1,
                    modifier = Modifier.align(Alignment.Bottom).padding(bottom = if (grande) 4.dp else 1.dp))
            }
        }
    }
}

/** «8:46 a. m.», la hora a la que llega, para la esquina de la tarjeta del próximo bus. */
fun horaLarga(minutos: Int): String {
    val t = java.time.ZonedDateTime.now(Bogota).plusMinutes(minutos.toLong())
    return "%d:%02d %s".format(if (t.hour % 12 == 0) 12 else t.hour % 12, t.minute, if (t.hour < 12) "a. m." else "p. m.")
}

/**
 * El próximo bus, unido al mapa en su misma tarjeta: rótulo y hora en mono, la placa de tinta con el código y el destino
 * en grande, y abajo el estado a la izquierda y los minutos a la derecha. El mismo en Cerca, en el paradero y en el viaje.
 */
@Composable
fun BloqueProximo(
    codigo: String, sistema: String?, destino: String, minutos: Int?, vivo: Boolean, estado: String, colorEstado: Color,
    modifier: Modifier = Modifier, detalle: String? = null, rotulo: String = "Próximo bus", accion: (@Composable () -> Unit)? = null,
    alTocar: (() -> Unit)? = null, pie: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth().then(if (alTocar != null) Modifier.resaltable(radio = 22.dp, margenX = 0.dp) { Tacto.tic(); alTocar() } else Modifier).padding(horizontal = 12.dp).padding(top = 13.dp, bottom = 12.dp)) {
        Row(Modifier.heightIn(min = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(rotulo.uppercase(), style = LectorType.Eyebrow, color = LectorColors.Etiqueta, modifier = Modifier.weight(1f))
            if (minutos != null) Text(horaLarga(minutos.coerceAtLeast(0)).uppercase(), style = LectorType.Eyebrow, color = LectorColors.Muted)
        }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Insignia(codigo, sistema, grande = true)
            Spacer(Modifier.width(12.dp))
            Text(destino, style = LectorType.Hero.copy(fontSize = 22.sp, lineHeight = 26.sp), color = LectorColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            accion?.invoke()
        }
        if (detalle != null) Text(detalle, style = LectorType.Body, color = LectorColors.Muted, modifier = Modifier.padding(top = 7.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
            EstadoPunto(estado, colorEstado, Modifier.weight(1f).padding(bottom = 3.dp), vivo = vivo)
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
    // [sobreClaro]: encima de algo relleno con la tinta del tema, que de noche es claro.
    val verde = if (sobreClaro) (if (TemaActual.oscuro) Color(0xFF1D7A4A) else Color(0xFF58CD92)) else LectorColors.Bien
    Box(Modifier.size(tam + 6.dp).clip(CircleShape).background(verde.copy(alpha = 0.22f)), Alignment.Center) {
        Box(Modifier.size(tam).clip(CircleShape).background(verde))
    }
}

/** Un paradero o estación: su ícono, el nombre, a cuánto queda y las rutas que pasan. */
@Composable
fun FilaParadero(s: Stop, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Fila(
        s.name, listOfNotNull(if (s.kind == "station") "Estación" else "Paradero SITP", s.distanceM?.let { distancia(it) }, if (s.accessible) "accesible" else null).joinToString(", "),
        if (s.kind == "station") Icons.Rounded.Train else Icons.Rounded.DirectionsBus, modifier, onClick = onClick,
        bajo = if (s.routes.isEmpty()) null else { {
            val sobran = s.routes.size - 8
            Text(s.routes.take(8).joinToString("  ") { it.code } + if (sobran > 0) "  +$sobran" else "", style = LectorType.Mono, color = LectorColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
        } },
    )
}

fun distancia(m: Double): String = if (m < 1000) "${m.toInt()} m, ${(m / 80).toInt().coerceAtLeast(1)} min a pie" else "%.1f km".format(m / 1000)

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
fun EstadoPunto(texto: String, color: Color, modifier: Modifier = Modifier, vivo: Boolean = false) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (vivo && color == LectorColors.Bien) PuntoVivo(7.dp) else Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(7.dp))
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
