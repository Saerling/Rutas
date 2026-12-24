package co.saerling.rutas.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Lo que dice la portada: un dato grande y su frase. [llego]: pasó algo, el signo se junta y abre los ojos un momento. */
data class DatoPortada(val cifra: String, val frase: String, val llego: Boolean = false, val alTocar: (() -> Unit)? = null)

/** Lo que las demás piezas necesitan saber de la portada, y cómo se le pide volver a ella. */
object PortadaRutas {
    /** La luz llena la pantalla: la barra y los íconos de arriba van en blanco. */
    var sobreLuz by mutableStateOf(false)
    /** Cerca es la pestaña elegida (mientras se va, su portada todavía se dibuja un instante). */
    var enCerca by mutableStateOf(true)
    /** Lo que flota y la hora van en blanco. */
    val blanca get() = sobreLuz && enCerca
    /** Lo último que dijo, para «Ver animación». */
    var dato by mutableStateOf<DatoPortada?>(null)
    enum class Pedido { SUBIR, ALTERNAR }
    /** Tocar el signo sube a la portada; tocar Cerca estando en Cerca va de la portada a la página y al revés. */
    var pedido by mutableStateOf<Pedido?>(null)
    /** Toques al signo. */
    var toques by mutableIntStateOf(0)
}

/** Todas las medidas de la portada salen de la pantalla de 340 × 737 del diseño. */
private class Medidas(val ancho: Dp, val alto: Dp) {
    val u = minOf(ancho.value / 340f, alto.value / 737f).coerceAtMost(1.5f)
    val radio = 82f * u
    val ySigno = alto.value * .323f
    val yCifra = alto.value * .567f
    val yFrase = alto.value * .651f
}

private fun suave(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }
private fun mezcla(a: Float, b: Float, f: Float) = a + (b - a) * f

/** Centra en horizontal y pone el medio de la pieza a [y] del borde de arriba (o su comienzo, con [desde]: así solo crece hacia abajo). */
private fun Modifier.centradoEn(y: Dp, desde: Boolean = false) = layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
    layout(c.maxWidth, c.maxHeight) { p.place((c.maxWidth - p.width) / 2, y.roundToPx() - if (desde) 0 else p.height / 2) }
}

/**
 * La portada: la luz con grano, el signo al centro y un dato con su frase. [avance] (0 a 1) es cuánto ha subido la página:
 * el signo se encoge y se va a su esquina, el dato se va y la luz se oscurece hasta la de las páginas. Al abrir la app empieza igual que la pantalla de inicio del sistema (el
 * signo centrado sobre el naranja) y desde ahí se enciende: es la misma pieza, no una animación encima. [abajo]: lo que
 * ocupa el viaje en curso sobre la barra; el dato se acomoda por encima.
 */
@Composable
fun Portada(dato: DatoPortada, avance: () -> Float, viva: Boolean, modifier: Modifier = Modifier, abajo: Dp = 0.dp) {
    BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics { }) {
        val m = remember(maxWidth, maxHeight, abajo) { Medidas(maxWidth, (maxHeight - abajo).coerceAtLeast(240.dp)) }
        Luz(viva, { 1f - suave(.05f, .8f, ArranqueRevelado.valor) }, Modifier.fillMaxSize(), fuerza = { 1f - suave(.15f, .95f, avance()) })
        // Una sombra del rojo oscuro de la luz detrás del dato y su frase: el blanco se lee aunque pase una mancha clara.
        Spacer(Modifier.fillMaxSize().graphicsLayer { alpha = suave(.4f, 1f, ArranqueRevelado.valor) * (1f - suave(.05f, .5f, avance())) }.drawWithCache {
            val d = 230f * m.u * density; val y0 = m.yCifra.dp.toPx() + 20f * m.u * density - d
            // Paradas de una curva suave: no se le ve el borde.
            val sombra = Brush.verticalGradient(List(17) { i -> Sombra.copy(alpha = .24f * suave(0f, .8f, 1f - kotlin.math.abs(i - 8) / 8f)) }, y0, y0 + d * 2f)
            // A pantalla completa: con un rectángulo justo, algunos teléfonos pintan una raya en su borde.
            onDrawBehind { drawRect(sombra) }
        })
        SignoVivo(m, avance, dato.llego)
        // Las letras suben una por una cuando la luz ya se ve.
        val entrada = remember { Animatable(if (Mov.reducido || Aspecto.arranque == AnimArranque.NINGUNA) 9f else 0f) }
        LaunchedEffect(Unit) {
            snapshotFlow { ArranqueRevelado.valor > .4f }.first { it }
            if (entrada.value < 9f) { entrada.animateTo(2f, tween(2000, easing = LinearEasing)); entrada.snapTo(9f) }
        }
        val sube = Modifier.graphicsLayer { val h = avance().coerceIn(0f, 1f); alpha = 1f - suave(.05f, .5f, h); translationY = -h * 40.dp.toPx() }
        Box(sube.fillMaxSize()) {
            // Los minutos ruedan cifra a cifra; de un saludo a los minutos se funde entero (si no, se veía un pedazo de la palabra).
            AnimatedContent(
                dato.cifra, Modifier.centradoEn(m.yCifra.dp), label = "dato", contentAlignment = Alignment.Center,
                contentKey = { if (it.endsWith(" min")) "min" else it },
                transitionSpec = { fadeIn(tween(220, delayMillis = 90)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = false) },
            ) { c -> Cifra(c, (80f * m.u).dp, (m.ancho.value - 56f * m.u).dp, { entrada.value }, Modifier) }
            // La frase crece con la letra grande del teléfono (hasta un 30 %); la cifra ya es enorme.
            val tam = with(LocalDensity.current) { ((19f * m.u).coerceAtLeast(16f) * fontScale.coerceIn(1f, 1.3f)).dp.toSp() }
            AnimatedContent(
                dato.frase, Modifier.centradoEn(with(LocalDensity.current) { m.yFrase.dp - tam.toDp() * .6f }, desde = true).graphicsLayer { alpha = suave(.35f, .75f, entrada.value) }, label = "frase",
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) using SizeTransform(clip = false) },
            ) { f ->
                Text(f, style = LectorType.Serif.copy(fontSize = tam, lineHeight = tam * 1.2f, textAlign = TextAlign.Center), color = Color.White, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.width((m.ancho.value - 56f * m.u).dp))
            }
        }
    }
}

/** El signo de la portada. Se junta y abre los ojos al llegar tu bus o al tocarlo, y a los 3 s vuelve a sus líneas. */
@Composable
private fun SignoVivo(m: Medidas, avance: () -> Float, llego: Boolean) {
    val junto = remember { Animatable(0f) }
    val ojos = remember { Animatable(0f) }
    val golpe = remember { Animatable(0f) }
    val toques = PortadaRutas.toques
    // El último toque atendido y si ya se contó esta llegada: que el bus se vaya no es motivo para despertar.
    val atendido = remember { intArrayOf(toques) }
    LaunchedEffect(llego, toques) {
        if (!llego && toques == atendido[0]) {
            // Lo que lo tenía despierto se canceló: vuelve a sus líneas.
            if (junto.value != 0f || ojos.value != 0f) { golpe.snapTo(0f); ojos.animateTo(0f, tween(110)); junto.animateTo(0f, tween(260)) }
            return@LaunchedEffect
        }
        atendido[0] = toques
        if (Mov.reducido) { junto.snapTo(1f); ojos.snapTo(1f); delay(3000); junto.snapTo(0f); ojos.snapTo(0f); return@LaunchedEffect }
        snapshotFlow { ArranqueRevelado.valor > .9f }.first { it }
        coroutineScope {
            launch { golpe.animateTo(0f, spring(dampingRatio = .36f, stiffness = 320f), initialVelocity = 1f) }
            junto.animateTo(1f, spring(dampingRatio = .62f, stiffness = 190f, visibilityThreshold = .02f))
            ojos.animateTo(1f, spring(dampingRatio = .59f, stiffness = 260f, visibilityThreshold = .02f))
            delay(900)
            ojos.animateTo(0f, tween(85)); ojos.animateTo(1f, tween(85))
            delay(1400)
        }
        ojos.animateTo(0f, tween(110))
        junto.animateTo(0f, spring(dampingRatio = .62f, stiffness = 190f, visibilityThreshold = .002f))
    }
    val camino = remember { Path() }
    val barra = WindowInsets.statusBars
    Canvas(Modifier.fillMaxSize()) {
        val v = ArranqueRevelado.valor; val h = avance().coerceIn(0f, 1f)
        // Al subir la página se encoge y viaja a la esquina, donde queda el signo pequeño (SignoArriba).
        val e = suave(.1f, .9f, h); val fuera = suave(.86f, 1f, h)
        if (fuera >= 1f) return@Canvas
        val yFin = mezcla(m.ySigno.dp.toPx(), barra.getTop(this).toFloat() + 32.dp.toPx(), e)
        val r = mezcla(RadioApertura.toPx(), mezcla(m.radio.dp.toPx(), 10.2.dp.toPx(), e), v)
        signo(Offset(mezcla(size.width / 2f, 36.dp.toPx(), e), mezcla(size.height / 2f, yFin, v)), r, Color.White.copy(alpha = 1f - fuera), junto = junto.value, ojos = ojos.value, aplasta = golpe.value, camino = camino)
    }
}

private val Sombra = Color(0xFF3B0705)

/** El radio del signo en la pantalla de inicio del sistema (design/iconos.py, ic_apertura). */
private val RadioApertura = 75.dp

/** El dato grande en serif: al aparecer, cada letra sube a su sitio; al cambiar, solo rueda la que cambió. */
@Composable
private fun Cifra(texto: String, tam: Dp, anchoMax: Dp, t: () -> Float, modifier: Modifier) {
    val densidad = LocalDensity.current
    val medidor = rememberTextMeasurer()
    val base = remember(densidad, tam) { TextStyle(fontFamily = co.saerling.rutas.InstrumentSerif, color = Color.White, fontSize = with(densidad) { tam.toSp() }, letterSpacing = 0.sp) }
    // Si no cabe a lo ancho («Sin conexión»), se achica entero.
    val estilo = remember(texto.length, base, anchoMax) {
        val w = medidor.measure(texto, base, softWrap = false, maxLines = 1).size.width
        val k = (with(densidad) { anchoMax.toPx() } / w).coerceAtMost(1f)
        base.copy(fontSize = base.fontSize * k, lineHeight = base.fontSize * k * 1.12f)
    }
    Row(modifier.clipToBounds()) {
        texto.forEachIndexed { i, c ->
            key(texto.length - i) {
                AnimatedContent(
                    c, Modifier.graphicsLayer {
                        val f = ((t() - i * .03f) / .5f).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) * (1f - it) }
                        translationY = (1f - f) * size.height
                    }, label = "cifra",
                    transitionSpec = {
                        if (Mov.reducido) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        else (slideInVertically(spring(dampingRatio = .8f, stiffness = 400f)) { it } + fadeIn(tween(160))) togetherWith (slideOutVertically(tween(260)) { -it } + fadeOut(tween(200))) using SizeTransform(clip = false)
                    },
                ) { Text(it.toString(), style = estilo, maxLines = 1, softWrap = false) }
            }
        }
    }
}

/**
 * Lo que se toca en la portada. La portada se dibuja quieta detrás de la lista; esto es su primer elemento, transparente:
 * el signo (se despierta), el dato (abre su paradero) y la flecha para bajar a la pantalla de siempre.
 */
@Composable
fun ToquesPortada(dato: DatoPortada, ancho: Dp, altoPantalla: Dp, alto: Dp, avance: () -> Float, bajar: () -> Unit, sobreBarra: Dp, abajo: Dp) {
    val m = remember(ancho, altoPantalla, abajo) { Medidas(ancho, (altoPantalla - abajo).coerceAtLeast(240.dp)) }
    Box(Modifier.width(ancho).height(alto)) {
        val lado = (m.radio * 2f).dp
        Box(Modifier.offset((ancho - lado) / 2, m.ySigno.dp - lado / 2).size(lado).pointerInput(Unit) { detectTapGestures { Tacto.tic(); PortadaRutas.toques++ } })
        val y0 = m.yCifra - 50f * m.u
        val y1 = m.yFrase + 44f * m.u
        Box(
            Modifier.offset(y = y0.dp).align(Alignment.TopCenter).size((m.ancho.value - 56f * m.u).dp, (y1 - y0).dp)
                .semantics(mergeDescendants = true) { contentDescription = "${dato.cifra}, ${dato.frase}"; heading(); if (dato.alTocar != null) role = Role.Button }
                .then(if (dato.alTocar != null) Modifier.pressable { Tacto.tic(); dato.alTocar.invoke() } else Modifier),
        )
        // Con la pantalla acostada y un viaje en curso la flecha no cabe bajo la frase: queda deslizar.
        if ((alto - sobreBarra).value - 48f >= m.yFrase + 40f * m.u) Box(
            Modifier.align(Alignment.BottomCenter).offset(y = -sobreBarra).size(56.dp, 48.dp).graphicsLayer { alpha = (1f - avance() * 8f).coerceIn(0f, 1f) * suave(.7f, 1f, ArranqueRevelado.valor) }
                .semantics { contentDescription = "Bajar a la página"; role = Role.Button }.pressable { Tacto.tic(); bajar() },
            Alignment.Center,
        ) { Icon(Icons.Rounded.KeyboardArrowDown, null, tint = Color.White, modifier = Modifier.size(28.dp)) }
    }
}
