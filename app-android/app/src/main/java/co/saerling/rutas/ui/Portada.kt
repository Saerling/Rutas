package co.saerling.rutas.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
import androidx.compose.ui.semantics.onClick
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
import kotlinx.coroutines.withTimeoutOrNull

/** Lo que dice la portada: un dato grande y su frase. [llego]: pasó algo, el signo se junta y abre los ojos un momento. */
data class DatoPortada(val cifra: String, val frase: String, val llego: Boolean = false, val alTocar: (() -> Unit)? = null)

/** La portada, que va encima de toda la app: por qué se abrió, cuánto se ha encogido hacia el ícono y cómo pedirle algo. */
object PortadaRutas {
    /** Al abrir la app; con un atajo del ícono (solo se enciende y se va); «Ver animación»; o al tocar el ícono de Cerca. */
    enum class Motivo { APERTURA, ATAJO, REPETIR, SIGNO }
    /** Por qué está abierta; null = no está. */
    var motivo by mutableStateOf<Motivo?>(null)
    /** De 0 (llena la pantalla) a 1 (ya es el ícono). Va parejo; cada pieza le pone su curva. */
    var cierre by mutableFloatStateOf(1f)
    /** Llena la pantalla: lo de debajo no se ve. */
    val llena get() = motivo != null && cierre == 0f
    /** La hora y la batería van en blanco. */
    val blanca get() = motivo != null && cierre < .32f
    /** Dónde está el ícono de Cerca en la pantalla; null si no se ve. */
    var icono by mutableStateOf<Rect?>(null)
    /** Lo último que dijo. */
    var dato by mutableStateOf<DatoPortada?>(null)
    /** [dato] ya dice algo del bus (y no «buscando»): se puede entrar. */
    var listo by mutableStateOf(false)
    /** Toques al signo. */
    var toques by mutableIntStateOf(0)
    var pideEntrar by mutableStateOf(false)

    fun abrir(por: Motivo) { pideEntrar = false; toques = 0; cierre = 0f; motivo = por }
    fun entrar() { pideEntrar = true }
    /** «Ver animación», desde Personalización. */
    fun repetir() { ArranqueRevelado.valor = 0f; abrir(Motivo.REPETIR) }

    /** Cuánto dura entrar, en milisegundos: la luz se encoge en los primeros 850 y el contenido entra en cascada. */
    internal const val DURA = 1200f
    internal val Curva = CubicBezierEasing(.45f, 0f, .1f, 1f)
}

private val CurvaEntra = CubicBezierEasing(.2f, .7f, .2f, 1f)

/** Lo de debajo entra en cascada mientras la luz se encoge hasta el ícono: [i] es su turno. */
fun Modifier.entra(i: Int): Modifier = graphicsLayer {
    val c = PortadaRutas.cierre
    if (c < 1f) {
        val t = CurvaEntra.transform(((c * PortadaRutas.DURA - 240f - i.coerceAtMost(8) * 45f) / 560f).coerceIn(0f, 1f))
        alpha = t; translationY = (1f - t) * 22.dp.toPx()
    }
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
 * La portada: la luz con grano, el signo al centro y un dato con su frase. Al abrir la app empieza igual que la pantalla
 * de inicio del sistema (el signo centrado sobre el naranja) y desde ahí se enciende. [cierre] (0 a 1): al entrar, la luz
 * entera se encoge hasta el ícono que está en [icono], y ahí se queda; si no hay ícono a la vista, se desvanece.
 */
@Composable
fun Portada(dato: DatoPortada, cierre: () -> Float, viva: Boolean, icono: Rect? = null, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics { }) {
        val m = remember(maxWidth, maxHeight) { Medidas(maxWidth, maxHeight) }
        /** Cuánto se ha encogido, con su curva. */
        val f = { PortadaRutas.Curva.transform((cierre() * PortadaRutas.DURA / 850f).coerceIn(0f, 1f)) }
        val luz = remember { EstadoLuz() }
        LaunchedEffect(viva) { if (viva && !MovimientoReducido.activo) luz.respirar() else luz.quieta() }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (icono != null) 1f - suave(.72f, .86f, cierre()) else 1f - suave(0f, .4f, cierre()) }) {
            Spacer(Modifier.fillMaxSize().drawBehind {
                val k = if (icono != null) f() else 0f
                val todo = Rect(Offset.Zero, size)
                val donde = if (icono == null || k <= 0f) todo else Rect(mezcla(0f, icono.left, k), mezcla(0f, icono.top, k), mezcla(size.width, icono.right, k), mezcla(size.height, icono.bottom, k))
                val radio = if (k <= 0f) 0f else mezcla((44.dp.toPx() * (k * 8f).coerceAtMost(1f)), 13.dp.toPx(), k)
                with(luz) { dibujar(donde, radio, 1f - suave(.05f, .8f, ArranqueRevelado.valor)) }
            })
            val seVa = { 1f - suave(0f, .16f, cierre()) }
            // Una sombra del rojo oscuro de la luz detrás del dato y su frase: el blanco se lee aunque pase una mancha clara.
            Spacer(Modifier.fillMaxSize().graphicsLayer { alpha = suave(.4f, 1f, ArranqueRevelado.valor) * seVa() }.drawWithCache {
                val d = 230f * m.u * density; val y0 = m.yCifra.dp.toPx() + 20f * m.u * density - d
                // Paradas de una curva suave: no se le ve el borde.
                val sombra = Brush.verticalGradient(List(17) { i -> Sombra.copy(alpha = .24f * suave(0f, .8f, 1f - kotlin.math.abs(i - 8) / 8f)) }, y0, y0 + d * 2f)
                // A pantalla completa: con un rectángulo justo, algunos teléfonos pintan una raya en su borde.
                onDrawBehind { drawRect(sombra) }
            })
            SignoVivo(m, { if (icono != null) f() else 0f }, icono, dato.llego)
            // Las letras suben una por una cuando la luz ya se ve.
            val entrada = remember { Animatable(if (Mov.reducido || Aspecto.arranque == AnimArranque.NINGUNA) 9f else 0f) }
            LaunchedEffect(Unit) {
                snapshotFlow { ArranqueRevelado.valor > .4f }.first { it }
                if (entrada.value < 9f) { entrada.animateTo(2f, tween(2000, easing = LinearEasing)); entrada.snapTo(9f) }
            }
            Box(Modifier.graphicsLayer { val v = seVa(); alpha = v; translationY = (v - 1f) * 40.dp.toPx() }.fillMaxSize()) {
                // Los minutos ruedan cifra a cifra; de un saludo a los minutos se funde entero (si no, se veía un pedazo de la palabra).
                AnimatedContent(
                    dato.cifra, Modifier.centradoEn(m.yCifra.dp), label = "dato", contentAlignment = Alignment.Center,
                    contentKey = { if (it.endsWith(" min")) "min" else it },
                    transitionSpec = { fadeIn(tween(220, delayMillis = 90)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = false) },
                ) { c -> Cifra(c, (80f * m.u).dp, (m.ancho.value - 48f * m.u).dp, { entrada.value }, Modifier) }
                // La frase crece con la letra grande del teléfono (hasta un 30 %); la cifra ya es enorme.
                val tam = with(LocalDensity.current) { ((24f * m.u).coerceAtLeast(18f) * fontScale.coerceIn(1f, 1.3f)).dp.toSp() }
                AnimatedContent(
                    dato.frase, Modifier.centradoEn(with(LocalDensity.current) { m.yFrase.dp - tam.toDp() * .6f }, desde = true).graphicsLayer { alpha = suave(.35f, .75f, entrada.value) }, label = "frase",
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) using SizeTransform(clip = false) },
                ) { t ->
                    Text(t, style = LectorType.Serif.copy(fontSize = tam, lineHeight = tam * 1.15f, textAlign = TextAlign.Center), color = Color.White, maxLines = 3,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.width((m.ancho.value - 48f * m.u).dp))
                }
            }
        }
    }
}

/** El signo de la portada. Se junta y abre los ojos al llegar tu bus o al tocarlo, y a los 3 s vuelve a sus líneas. */
@Composable
private fun SignoVivo(m: Medidas, encoge: () -> Float, icono: Rect?, llego: Boolean) {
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
    Canvas(Modifier.fillMaxSize()) {
        val v = ArranqueRevelado.valor; val k = encoge()
        val destino = icono?.center ?: Offset(size.width / 2f, m.ySigno.dp.toPx())
        val r = mezcla(RadioApertura.toPx(), mezcla(m.radio.dp.toPx(), (icono?.width ?: 0f) * RADIO_EN_ICONO, k), v)
        signo(Offset(mezcla(size.width / 2f, destino.x, k), mezcla(size.height / 2f, mezcla(m.ySigno.dp.toPx(), destino.y, k), v)), r, junto = junto.value * (1f - k), ojos = ojos.value * (1f - k), aplasta = golpe.value, camino = camino)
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
 * La portada encima de la app. Al abrir se enciende, espera un momento a que llegue tu bus y se encoge sola hasta el
 * ícono de Cerca; tocarla entra enseguida. Si la abriste tocando el ícono, se queda: el signo se despierta, el dato abre
 * su paradero y cualquier otro toque, deslizar hacia arriba o «atrás» vuelve a entrar.
 */
@Composable
fun PortadaCapa() {
    val motivo = PortadaRutas.motivo ?: return
    val fija = motivo == PortadaRutas.Motivo.SIGNO
    val icono = PortadaRutas.icono?.takeIf { motivo == PortadaRutas.Motivo.APERTURA || fija }
    LaunchedEffect(motivo) {
        val modo = if (MovimientoReducido.activo) AnimArranque.NINGUNA else Aspecto.arranque
        if (fija) {
            ArranqueRevelado.valor = 1f
            // Crece desde el ícono que tocaste.
            if (!Mov.reducido) { val c = Animatable(.72f); c.animateTo(0f, tween(560, easing = LinearEasing)) { PortadaRutas.cierre = value } }
            PortadaRutas.cierre = 0f
            snapshotFlow { PortadaRutas.pideEntrar }.first { it }
        } else {
            val luz = Animatable(ArranqueRevelado.valor)
            when (modo) {
                AnimArranque.LUZ -> {
                    delay(60)
                    luz.animateTo(1f, spring(dampingRatio = .86f, stiffness = 95f, visibilityThreshold = .002f)) { ArranqueRevelado.valor = value }
                }
                AnimArranque.RAPIDA -> luz.animateTo(1f, tween(280, easing = EnfasisEasing)) { ArranqueRevelado.valor = value }
                AnimArranque.NINGUNA -> Unit
            }
            ArranqueRevelado.valor = 1f
            // Con un atajo ibas a otra cosa: se quita apenas se enciende.
            if (motivo != PortadaRutas.Motivo.ATAJO) {
                val rapida = modo != AnimArranque.LUZ
                withTimeoutOrNull(if (rapida) 400 else 1500) { snapshotFlow { PortadaRutas.listo || PortadaRutas.pideEntrar }.first { it } }
                withTimeoutOrNull(if (rapida) 500 else 1150) { snapshotFlow { PortadaRutas.pideEntrar }.first { it } }
            }
        }
        val c = Animatable(0f)
        if (Mov.reducido || icono == null) c.animateTo(1f, tween(420, easing = LinearEasing)) { PortadaRutas.cierre = value }
        else c.animateTo(1f, tween(PortadaRutas.DURA.toInt(), easing = LinearEasing)) { PortadaRutas.cierre = value }
        PortadaRutas.cierre = 1f; PortadaRutas.motivo = null
    }
    val dato = PortadaRutas.dato ?: DatoPortada("", "")
    androidx.activity.compose.BackHandler(fija && !PortadaRutas.pideEntrar) { PortadaRutas.entrar() }
    // Apenas empieza a encogerse, lo de debajo ya se puede tocar.
    val atiende by remember { androidx.compose.runtime.derivedStateOf { PortadaRutas.cierre < .1f } }
    BoxWithConstraints(
        Modifier.fillMaxSize().then(
            if (!atiende) Modifier else Modifier
                .pointerInput(motivo) {
                    var sube = 0f
                    detectVerticalDragGestures(onDragStart = { sube = 0f }) { ch, d -> ch.consume(); sube += d; if (sube < -40.dp.toPx()) PortadaRutas.entrar() }
                }
                .semantics(mergeDescendants = true) { contentDescription = "${dato.cifra}, ${dato.frase}"; role = Role.Button; onClick("Entrar") { PortadaRutas.entrar(); true } }
                .pointerInput(motivo) {
                    detectTapGestures { o ->
                        Tacto.tic()
                        val m = Medidas(size.width.toDp(), size.height.toDp())
                        val enSigno = (o - Offset(size.width / 2f, m.ySigno.dp.toPx())).getDistance() < m.radio.dp.toPx() * 1.1f
                        val enDato = o.y.toDp().value in (m.yCifra - 50f * m.u)..(m.yFrase + 44f * m.u)
                        val toca = PortadaRutas.dato?.alTocar
                        when {
                            fija && enSigno -> PortadaRutas.toques++
                            fija && enDato && toca != null -> { toca(); PortadaRutas.entrar() }
                            else -> PortadaRutas.entrar()
                        }
                    }
                },
        ),
    ) { Portada(dato, { PortadaRutas.cierre }, viva = atiende, icono = icono) }
}

/** Cuánto se ha encendido la portada (0 = la pantalla de inicio del sistema, 1 = encendida). */
object ArranqueRevelado {
    var valor by mutableFloatStateOf(1f)
}
