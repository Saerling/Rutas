package co.saerling.rutas.ui.rutas

import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.SideEffect
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import co.saerling.rutas.Almacen
import co.saerling.rutas.ui.*
import co.saerling.rutas.fx.fx
import co.saerling.rutas.fx.noise

/** Las cinco pestañas. Ajustes queda en la esquina, como en Shiori. */
enum class Pestana(val label: String, val activo: ImageVector, val apagado: ImageVector) {
    Cerca("Cerca", Icons.Rounded.NearMe, Icons.Outlined.NearMe),
    Ir("Ir", Icons.Rounded.Directions, Icons.Outlined.Directions),
    Buscar("Buscar", Icons.Rounded.Search, Icons.Outlined.Search),
    Guardados("Guardados", Icons.Rounded.Star, Icons.Outlined.StarOutline),
    // Por ahora, para seguir de cerca el modelo de tiempos mientras aprende.
    Modelo("Modelo", Icons.Rounded.Insights, Icons.Outlined.Insights),
    Ajustes("Ajustes", Icons.Rounded.Settings, Icons.Outlined.Settings),
}

/**
 * El armazón de Shiori/Mochy: pestañas que se deslizan un octavo de pantalla con fundido, la de debajo retrocede
 * (se encoge y se apaga) cuando se abre una página encima, y la barra flotante de cristal sobre todo.
 */
@Composable
fun RutasApp(almacen: Almacen, inicial: Pestana = Pestana.Cerca, capaInicial: Capa? = null) {
    var pestana by rememberSaveable { mutableStateOf(inicial) }
    val pila = remember { mutableStateListOf<Capa>().apply { capaInicial?.let { add(it) } } }
    val abrir: (Capa) -> Unit = { c -> if (c == Capa.IrA) { pila.clear(); pestana = Pestana.Ir } else pila.add(c) }
    val volver: () -> Unit = { if (pila.isNotEmpty()) pila.removeAt(pila.lastIndex) }
    // Atajos del ícono (mantener presionado): abren directo lo que se pidió.
    LaunchedEffect(Atajo.pedido) {
        val a = Atajo.pedido ?: return@LaunchedEffect
        Atajo.pedido = null
        when (a) {
            "tullave" -> { pila.clear(); pila.add(Capa.Tarjeta) }
            "novedades" -> { pila.clear(); pila.add(Capa.Novedades) }
            "casa", "trabajo" -> {
                val lugar = if (a == "casa") co.saerling.rutas.data.Guardados.casa else co.saerling.rutas.data.Guardados.trabajo
                pila.clear(); pestana = Pestana.Ir
                if (lugar != null) Planeador.hasta = lugar else Avisos.mostrar(if (a == "casa") "Primero guarda tu casa en Ir" else "Primero guarda tu trabajo en Ir")
            }
            // La notificación del viaje en curso: abre su guía (o Ir, si ya terminó).
            "viaje" -> {
                pila.clear()
                val v = co.saerling.rutas.data.GuiaViaje.viaje
                if (v != null) pila.add(Capa.Viaje(v)) else pestana = Pestana.Ir
            }
            // «¿Te subiste a un bus?»: sin páginas encima, la tarjeta de abordaje queda a la vista sobre la barra.
            "abordaje" -> pila.clear()
            // Recordatorio de salida: el viaje por su id (el que guías o uno de los planeados); si no está, el viaje en
            // curso o la pestaña Ir.
            "viaje_id" -> {
                val id = Atajo.viajeId
                Atajo.viajeId = null
                pila.clear()
                val guiado = co.saerling.rutas.data.GuiaViaje.viaje
                val r = Planeador.resultado
                val v = guiado?.takeIf { it.id == id }
                    ?: r?.let { res -> (res.itineraries + listOfNotNull(res.walk)).firstOrNull { it.id == id } }
                    ?: guiado
                if (v != null) pila.add(Capa.Viaje(v)) else pestana = Pestana.Ir
            }
        }
    }
    // El signo de arriba, en cualquier pestaña: a Cerca, que sube a su portada (MapaConPagina).
    LaunchedEffect(PortadaRutas.pedido) { if (PortadaRutas.pedido == PortadaRutas.Pedido.SUBIR) pestana = Pestana.Cerca }
    // El bus elegido en la tarjeta de abordaje: vive aquí, fuera de la tarjeta animada, para que «¿Dónde te bajas?» no
    // se cierre solo si la detección cambia mientras eliges.
    var busElegido by remember { mutableStateOf<co.saerling.rutas.data.Bus?>(null) }
    BackHandler(pila.isNotEmpty()) { volver() }
    BackHandler(pila.isEmpty() && pestana != Pestana.Cerca) { pestana = Pestana.Cerca }

    val abierta = pila.isNotEmpty()
    // Con una página encima (salvo IrA, que no dibuja nada) el mapa y el fondo vivo quedan tapados: se pausan.
    val tapado = pila.lastOrNull().let { it != null && it != Capa.IrA }
    SideEffect { TapaMapa.activa = tapado; PortadaRutas.enCerca = pestana == Pestana.Cerca }
    val retroceso = remember { Animatable(0f) }
    LaunchedEffect(abierta) {
        if (abierta) retroceso.animateTo(1f, spring(dampingRatio = 0.88f, stiffness = 150f, visibilityThreshold = 0.001f))
        else retroceso.animateTo(0f, tween(ContenedorCierreMs, easing = CierreEasing))
    }
    val estados = rememberSaveableStateHolder()
    // Cada página recuerda su mapa abierto y dónde ibas mientras otra la tapa; al cerrarla se olvida.
    val estadosCapas = rememberSaveableStateHolder()
    val conEstado = remember { mutableSetOf<String>() }
    // Si Android cerró la app, las páginas no se restauran: lo que recordaban tampoco debe volver.
    val sesion = remember { System.nanoTime().toString(36) }
    LaunchedEffect(pila.toList()) {
        val hoy = pila.map { sesion + it.clave }
        (conEstado - hoy.toSet()).forEach { estadosCapas.removeState(it) }
        conEstado.clear(); conEstado.addAll(hoy)
    }
    // La edad de los datos: con la app a la vista, cada 20 s y apenas vuelve a verse.
    LaunchedEffect(Unit) { while (true) { co.saerling.rutas.data.Visible.esperar(); co.saerling.rutas.data.Reloj.ahora = System.currentTimeMillis(); kotlinx.coroutines.delay(20_000) } }
    val densidad = androidx.compose.ui.platform.LocalDensity.current
    val medirFlota = Modifier.onSizeChanged { SobreBarraFlota.alto = with(densidad) { it.height.toDp() } }

    val capa = pila.lastOrNull()
    val pasoCapas = androidx.compose.animation.core.updateTransition(capa, label = "capas")
    LuzPaginas.Preparar()
    // Una sola luz quieta detrás de todas las pestañas. Con una página encima (que trae la suya) no se dibuja, salvo mientras cambian.
    Box(Modifier.fillMaxSize().onSizeChanged { LuzPaginas.alto = it.height.toFloat() }) {
        Box(Modifier.fillMaxSize().raizCristal(CristalApp).fondoLuz { !(tapado && !pasoCapas.isRunning && retroceso.value >= 0.999f && GestoAtras.progreso <= 0f) }) {
            FondoVivo(Aspecto.fondo, Modifier.fillMaxSize(), fijo = tapado || pestana == Pestana.Cerca, acento = androidx.compose.material3.MaterialTheme.colorScheme.primary)
            AnimatedContent(
                targetState = pestana, label = "pestanas",
                modifier = Modifier.graphicsLayer {
                    val r = retroceso.value
                    if (r > 0f) {
                        val e = 1f - 0.08f * r; scaleX = e; scaleY = e
                        // Terminada la transición, una página opaca tapa la pestaña entera: no se dibuja (alpha 0), salvo
                        // durante el gesto atrás, que encoge la página y deja ver los bordes de lo de debajo.
                        alpha = if (tapado && r >= 0.999f && GestoAtras.progreso <= 0f) 0f else 1f - 0.55f * r
                    }
                },
                transitionSpec = {
                    val derecha = targetState.ordinal >= initialState.ordinal
                    if (Mov.reducido) ContentTransform(fadeIn(tween(120)), fadeOut(tween(100))) else ContentTransform(
                        slideInHorizontally { if (derecha) it / 8 else -it / 8 } + fadeIn(tween(170, delayMillis = 50)),
                        slideOutHorizontally { if (derecha) -it / 8 else it / 8 } + fadeOut(tween(90)),
                    )
                },
            ) { p ->
                estados.SaveableStateProvider(p.name) {
                    when (p) {
                        Pestana.Cerca -> CercaScreen(abrir)
                        Pestana.Ir -> IrScreen(abrir)
                        Pestana.Buscar -> BuscarScreen(abrir)
                        Pestana.Guardados -> GuardadosScreen(abrir)
                        Pestana.Modelo -> ModeloScreen(null)
                        Pestana.Ajustes -> AjustesScreen(abrir)
                    }
                }
            }
        }

        // Páginas encima: crecen desde donde tocaste y, al volver, se encogen hacia arriba (las rutas «de portada» de Mochy).
        pasoCapas.AnimatedContent(
            transitionSpec = {
                val vuelta = targetState == null || (initialState != null && pila.size < 2 && targetState != initialState && initialState !in pila)
                if (Mov.reducido) ContentTransform(fadeIn(tween(120)), fadeOut(tween(100)))
                else if (!vuelta) ContentTransform(
                    fadeIn(tween(260)) + scaleIn(spring(dampingRatio = 0.86f, stiffness = 260f), initialScale = 0.9f, transformOrigin = OrigenToque.origen()),
                    fadeOut(tween(180)),
                ) else ContentTransform(
                    fadeIn(tween(220)),
                    scaleOut(tween(260), targetScale = 0.86f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.22f)) + fadeOut(tween(180)),
                )
            },
        ) { c ->
            Box(Modifier.fillMaxSize().gestoAtras(c != null && c == capa)) {
                if (c != null) estadosCapas.SaveableStateProvider(remember(c) { sesion + c.clave }) { when (c) {
                    is Capa.Paradero -> ParaderoScreen(c.id, abrir, volver)
                    is Capa.Ruta -> RutaScreen(c.id, abrir, volver)
                    is Capa.Viaje -> ViajeScreen(c.it, volver) { verOtrasSalidas(c.it); pila.clear(); pestana = Pestana.Ir }
                    Capa.Personalizacion -> PersonalizacionScreen(almacen, volver) { pila.add(Capa.BibliotecaFx) }
                    Capa.BibliotecaFx -> co.saerling.rutas.fx.BibliotecaFxPantalla(remember { catalogoRutas() }, volver)
                    Capa.Tarjeta -> TarjetaScreen(volver)
                    Capa.Novedades -> NovedadesScreen(abrir, volver)
                    Capa.Vias -> ViasScreen(abrir, volver)
                    Capa.Modelo -> ModeloScreen(volver)
                    Capa.IrA -> Unit
                } }
            }
        }

        val pregunta = co.saerling.rutas.data.Abordaje.candidatos.isNotEmpty() &&
            co.saerling.rutas.data.Abordaje.estado.let { it == co.saerling.rutas.data.Abordaje.Estado.PREGUNTA || it == co.saerling.rutas.data.Abordaje.Estado.SEGURO }
        val flota = pregunta || co.saerling.rutas.data.GuiaViaje.viaje != null
        LaunchedEffect(flota) { if (!flota) SobreBarraFlota.alto = 0.dp }
        // ¿En qué bus vas? (detección con el GPS y los buses en vivo), encima de la barra.
        AnimatedVisibility(
            visible = !abierta && co.saerling.rutas.data.GuiaViaje.viaje == null && pregunta,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = SobreBarra),
            enter = slideInVertically { it / 2 } + fadeIn(), exit = slideOutVertically { it / 2 } + fadeOut(),
        ) { Box(medirFlota) { TarjetaAbordaje { busElegido = it } } }
        busElegido?.let { b -> DondeTeBajas(b) { busElegido = null } }
        // Viaje en curso: siempre a un toque, encima de la barra (como la navegación de Google Maps o Moovit).
        val enViaje = co.saerling.rutas.data.GuiaViaje.viaje
        AnimatedVisibility(
            visible = enViaje != null && !abierta,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = SobreBarra),
            enter = slideInVertically { it / 2 } + fadeIn(), exit = slideOutVertically { it / 2 } + fadeOut(),
        ) { enViaje?.let { v -> Box(medirFlota) { BarraViajeEnCurso(v) { pila.add(Capa.Viaje(v)) } } } }
        AnimatedVisibility(
            visible = !abierta,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(260, easing = EnfasisEasing)) { it } + fadeIn(tween(240)),
            exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(160)),
        ) {
            // Las pestañas en una píldora y Buscar en su esfera al lado, a 12 de los bordes.
            val enBarra = remember { Pestana.entries.filter { it != Pestana.Buscar } }
            val luz = luzDeBarra()
            Row(
                // Al abrir la app sube cuando la luz ya se encendió.
                Modifier.graphicsLayer { val v = ((ArranqueRevelado.valor - .55f) / .45f).coerceIn(0f, 1f); alpha = v; translationY = (1f - v) * 24.dp.toPx() }
                    .navigationBarsPadding().padding(horizontal = BordeFlotante).padding(bottom = BordeFlotante).widthIn(max = 520.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BarraRutas(enBarra, enBarra.indexOf(pestana), { if (it == pestana && it == Pestana.Cerca) PortadaRutas.pedido = PortadaRutas.Pedido.ALTERNAR else pestana = it }, luz, Modifier.weight(1f), dentro = Modifier.fx("noise") { noise(.07f) })
                Spacer(Modifier.width(8.dp))
                EsferaBarra(Pestana.Buscar, pestana == Pestana.Buscar, { pestana = Pestana.Buscar }, luz)
            }
        }
        AvisosHost(Modifier.align(Alignment.TopCenter))
    }
}


/** Lo que pidió un atajo del ícono; RutasApp lo atiende y lo borra. */
object Atajo {
    var pedido by androidx.compose.runtime.mutableStateOf<String?>(null)
    /** Con «viaje_id»: el id del viaje del recordatorio (extra «viaje»). */
    var viajeId: String? = null
    fun pedir(i: android.content.Intent?) {
        if (i == null) return
        val a = i.getStringExtra("atajo") ?: return
        if (a == "viaje_id") viajeId = i.getStringExtra("viaje")
        pedido = a
    }
}

/**
 * «Ver próximas salidas» desde un viaje cuyo bus ya salió: vuelve a planear al mismo destino desde ahora. Si el
 * planeador ya apunta ahí (o cerca), se conserva; si no, el destino sale del final del viaje.
 */
private fun verOtrasSalidas(it: co.saerling.rutas.data.Itinerary) {
    val fin = it.legs.lastOrNull()?.to ?: return
    val h = Planeador.hasta
    if (h == null || metrosEntre(h.lat to h.lon, fin.lat to fin.lon) > 150) {
        Planeador.hasta = co.saerling.rutas.data.Place("fin-${it.id}", fin.name, null, "place", fin.lat, fin.lon)
    }
    Planeador.dentroDe = 0; Planeador.franja = null; Planeador.llegarA = false
    Planeador.refrescar++
}

/** La barra del viaje que estás haciendo: qué toca ahora y un toque para volver a la guía. */
@Composable
private fun BarraViajeEnCurso(v: co.saerling.rutas.data.Itinerary, abrir: () -> Unit) {
    val (titulo, detalle) = co.saerling.rutas.data.GuiaViaje.texto(v, co.saerling.rutas.data.GuiaViaje.guia)
    val forma = androidx.compose.foundation.shape.CircleShape
    Row(
        Modifier.padding(horizontal = BordeFlotante).widthIn(max = 520.dp).fillMaxWidth().heightIn(min = 60.dp).clip(forma).background(LectorColors.Glass)
            .border(1.dp, LectorColors.GlassBorder, forma)
            .pressable { Tacto.tic(); abrir() }.padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PuntoVivo()
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            androidx.compose.material3.Text(titulo, style = LectorType.Section.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = LectorColors.Text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            androidx.compose.material3.Text(detalle, style = LectorType.Label, color = LectorColors.Muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        androidx.compose.material3.Icon(Icons.Rounded.ChevronRight, "Ver mi viaje", tint = LectorColors.Muted)
    }
}
