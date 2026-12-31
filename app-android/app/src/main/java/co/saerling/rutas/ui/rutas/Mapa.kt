package co.saerling.rutas.ui.rutas

import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import co.saerling.rutas.data.Bus
import co.saerling.rutas.ui.TemaActual
import co.saerling.rutas.ui.LectorColors
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Desde esta inclinación (grados) los buses se dibujan de lado. */
private const val INCLINADO = 12.0

/** Mapas de CARTO sobre OpenStreetMap: los mismos que guarda la descarga sin conexión. */
object EstilosMapa {
    const val CLARO = "https://basemaps.cartocdn.com/gl/positron-gl-style/style.json"
    const val OSCURO = "https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json"
    fun actual() = OSCURO

    /** El papel del mapa en cada tema: fondo, edificios, vías, verdes, agua y letra. */
    private class Tinta(val fondo: Int, val edificio: Int, val via: Int, val verde: Int, val agua: Int, val letra: Int)
    private val Dia = Tinta(0xFFE9E7DE.toInt(), 0xFFDCD9CD.toInt(), 0xFFFBFAF5.toInt(), 0xFFD6D9C4.toInt(), 0xFFC9D3D6.toInt(), 0xFF5F5B50.toInt())
    private val Noche = Tinta(0xFF161618.toInt(), 0xFF212124.toInt(), 0xFF303036.toInt(), 0xFF1A241C.toInt(), 0xFF101215.toInt(), 0xFFA5A39D.toInt())
    private val Nord = Tinta(0xFF2B313D.toInt(), 0xFF343B49.toInt(), 0xFF454E60.toInt(), 0xFF303A3C.toInt(), 0xFF242A35.toInt(), 0xFFC3CBD9.toInt())
    private val tinta get() = if (!TemaActual.oscuro) Dia else if (TemaActual.nord) Nord else Noche
    val base: Int get() = tinta.fondo
    val edificio: Int get() = tinta.edificio
    val via: Int get() = tinta.via

    /**
     * Pinta el mismo estilo (el oscuro de CARTO, el que guarda la descarga sin conexión) con los tonos del tema: papel
     * crema de día, gris hondo de noche y azul en Nord. Solo toca lo que trae el estilo: las rutas, los buses y el
     * tráfico se ponen después y conservan su color.
     */
    fun tenir(s: Style) {
        val t = tinta
        for (capa in s.layers) runCatching {
            val id = capa.id.lowercase()
            when (capa) {
                is org.maplibre.android.style.layers.BackgroundLayer -> capa.setProperties(org.maplibre.android.style.layers.PropertyFactory.backgroundColor(t.fondo))
                is org.maplibre.android.style.layers.FillLayer -> capa.setProperties(org.maplibre.android.style.layers.PropertyFactory.fillColor(when {
                    "water" in id -> t.agua
                    "park" in id || "landcover" in id || "wood" in id || "grass" in id -> t.verde
                    else -> t.edificio
                }))
                is LineLayer -> capa.setProperties(lineColor(when { "water" in id -> t.agua; "case" in id || "rail" in id || "boundary" in id || "building" in id -> t.edificio; else -> t.via }))
                is SymbolLayer -> capa.setProperties(textColor(t.letra), textHaloColor(t.fondo))
            }
        }
    }
}

/** Colores de cada parte del sistema, los mismos de los buses del mapa; de noche, dos un poco más claros. */
fun colorSistema(s: String?): Color = when (s) {
    "troncal" -> Color(0xFFC42F38)
    "dual" -> Color(0xFFD9733A)
    "zonal_urbano" -> if (TemaActual.oscuro) Color(0xFF3D66D6) else Color(0xFF2F5BD0)
    "alimentador" -> if (TemaActual.oscuro) Color(0xFF3FA862) else Color(0xFF2E8B4B)
    "zonal_complementario" -> Color(0xFFC99A2E)
    "zonal_especial" -> Color(0xFF7C62B0)
    "transmicable" -> Color(0xFF2C8C84)
    else -> Color(0xFF8A93A6)
}

/**
 * Un punto del mapa. [color]: parada intermedia de un tramo, dibujada como círculo con borde de ese color (como en
 * Paradero y Transit). [destino]: tu destino, con bandera.
 */
data class PuntoMapa(val id: String, val lat: Double, val lon: Double, val fuerte: Boolean = false, val estacion: Boolean = fuerte, val apagado: Boolean = false, val nombre: String? = null, val color: Color? = null, val destino: Boolean = false)
data class TramoMapa(val puntos: List<List<Double>>, val color: Color, val discontinuo: Boolean = false)

/** En las capturas de prueba (Robolectric) no hay motor de mapas: se pinta un mapa de mentira. */
object ModoPrueba { var activo = false; var mapaAbierto = false }

private fun iniciarMapLibre(c: Context) = MapLibre.getInstance(c.applicationContext)

/**
 * Mapa con paraderos, tramos de recorrido, buses y tu ubicación. Se encuadra solo en lo que muestra.
 * Los datos se pasan a fuentes GeoJSON: cambiar un bus no recrea el mapa.
 */
@Composable
fun Mapa(
    modifier: Modifier = Modifier,
    /** Solo el mapa de la pestaña Cerca: se pausa cuando una página lo tapa ([TapaMapa]). */
    principal: Boolean = false,
    /** Mapa de viaje en vivo: los buses se animan a 10 cuadros por segundo como máximo (larga duración, menos calor). */
    ahorro: Boolean = false,
    centro: Pair<Double, Double>,
    zoom: Double = 14.0,
    puntos: List<PuntoMapa> = emptyList(),
    tramos: List<TramoMapa> = emptyList(),
    buses: List<Bus> = emptyList(),
    yo: Pair<Double, Double>? = null,
    encuadrar: List<Pair<Double, Double>> = emptyList(),
    /** Cambia este número para volver a encuadrar lo mismo (tocar otra vez la misma zona). */
    vezEncuadre: Int = 0,
    alTocarPunto: ((String) -> Unit)? = null,
    /** Cambia este número para volar a [centrarEn] (botón «mi ubicación»). */
    pedido: Int = 0,
    centrarEn: Pair<Double, Double>? = null,
    /** Cuando el mapa se queda quieto tras moverlo el usuario: su centro. */
    alMover: ((Pair<Double, Double>) -> Unit)? = null,
    /** Tocar un bus: su id. */
    alTocarBus: ((String) -> Unit)? = null,
    /** Mientras no sea null, la cámara sigue este punto (el bus que sigues). */
    seguir: Pair<Double, Double>? = null,
    /** Pinta el tramo que acaba de recorrer cada bus SITP del color de su velocidad (verde, naranja, rojo). */
    trafico: Boolean = false,
    /** Zonas de tráfico de toda la ciudad (manchas de color). */
    zonas: List<co.saerling.rutas.data.CeldaTrafico> = emptyList(),
    /** El bus resaltado (el que tocaste): se dibuja más grande. */
    resaltado: String? = null,
    /** Mosaicos de flujo de tráfico de TomTom (calles verdes, naranja y rojas), si el servidor los tiene. */
    flujo: Boolean = false,
    /** Incidentes viales (TomTom): trancones, accidentes, cierres y obras, con su trazo. */
    incidentes: List<co.saerling.rutas.data.Incidente> = emptyList(),
    /** Líneas por donde se mueven los buses ([lon, lat]); si no se dan, las de [tramos]. Deben cambiar poco. */
    lineasBuses: List<List<List<Double>>>? = null,
    /** El bus que sigues: la cámara va con el bus dibujado (no con su reporte, que llega 1-2 min atrasado). */
    seguirId: String? = null,
    /** Arrastraste el mapa o volviste a tu ubicación: quien sigue un bus deja de hacerlo. */
    alSoltar: (() -> Unit)? = null,
) {
    val entorno = LocalEntornoMapa.current
    if (ModoPrueba.activo) { MapaFalso(modifier, puntos, tramos, buses, entorno); return }
    val ctx = LocalContext.current
    // El mapa no se ve: una página tapa el de Cerca, o la tarjeta del mapa quedó fuera de pantalla al deslizar.
    fun tapado() = (principal && TapaMapa.activa && co.saerling.rutas.ui.GestoAtras.progreso <= 0f) || entorno?.aLaVista?.value == false
    remember { iniciarMapLibre(ctx) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var mapa by remember { mutableStateOf<MapLibreMap?>(null) }
    var estilo by remember { mutableStateOf<Style?>(null) }
    val url = EstilosMapa.actual()
    val texto = if (TemaActual.oscuro) Color.White else Color(0xFF111114)
    val movidoPorUsuario = remember { booleanArrayOf(false) }
    val alMoverActual = rememberUpdatedState(alMover)
    val alSoltarActual = rememberUpdatedState(alSoltar)
    val alTocarActual = rememberUpdatedState(alTocarPunto)
    val alTocarBusActual = rememberUpdatedState(alTocarBus)
    val flujoActual = rememberUpdatedState(flujo)
    val aire = with(LocalDensity.current) { 34.dp.toPx().toInt() }
    val vista = remember {
        // TextureView: respeta las esquinas redondeadas y las animaciones de Mochy (un SurfaceView las ignora).
        MapView(ctx, org.maplibre.android.maps.MapLibreMapOptions.createFromAttributes(ctx).textureMode(true)
            // Mientras carga, el fondo del tema (antes salía un gris claro que destellaba en modo oscuro).
            .foregroundLoadColor(LectorColors.Bg.toArgb())).apply {
            onCreate(null)
            sinEstiron(this)
            getMapAsync { m ->
                // Inclinar con dos dedos (como en Paradero): los edificios salen en 3D y los buses se ven de lado.
                m.uiSettings.apply { isCompassEnabled = false; isRotateGesturesEnabled = false; isTiltGesturesEnabled = true; isAttributionEnabled = false; isLogoEnabled = false }
                // Los dibujos de los buses de lado (32 por sistema) se cargan solo cuando el mapa los pide.
                addOnStyleImageMissingListener { id ->
                    val st = m.style ?: return@addOnStyleImageMissingListener
                    if (id.startsWith("bus3d_")) BusesEnMovimiento.lado(ctx, id)?.let { st.addImage(id, it) }
                    // La etiqueta de cada bus: el código en una píldora del color de su sistema (como las insignias de la app).
                    else if (id.startsWith("etq|")) {
                        val (_, sis, codigo) = id.split("|", limit = 3)
                        st.addImage(id, IconosMapa.etiqueta(ctx, codigo, colorSistema(sis.ifEmpty { null }).toArgb()))
                    }
                }
                m.cameraPosition = org.maplibre.android.camera.CameraPosition.Builder().target(LatLng(centro.first, centro.second)).zoom(zoom).build()
                // Escuchas una sola vez por mapa (no en cada cambio de estilo), con la acción más reciente.
                m.addOnCameraMoveStartedListener { razon -> if (razon == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) movidoPorUsuario[0] = true }
                // Solo arrastrar; acercar o alejar con dos dedos no suelta el bus.
                m.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                    override fun onMoveBegin(d: org.maplibre.android.gestures.MoveGestureDetector) { if (d.pointersCount < 2) alSoltarActual.value?.invoke() }
                    override fun onMove(d: org.maplibre.android.gestures.MoveGestureDetector) = Unit
                    override fun onMoveEnd(d: org.maplibre.android.gestures.MoveGestureDetector) = Unit
                })
                m.addOnCameraIdleListener {
                    if (movidoPorUsuario[0]) { movidoPorUsuario[0] = false; m.cameraPosition.target?.let { t -> alMoverActual.value?.invoke(t.latitude to t.longitude) } }
                }
                m.addOnMapClickListener { ll ->
                    val pt = m.projection.toScreenLocation(ll)
                    val r = 22 * ctx.resources.displayMetrics.density
                    val bus = m.queryRenderedFeatures(android.graphics.RectF(pt.x - r, pt.y - r, pt.x + r, pt.y + r), "buses", "buses-codigo").firstOrNull()?.getStringProperty("id")
                    val accionBus = alTocarBusActual.value
                    if (bus != null && accionBus != null) { accionBus(bus); return@addOnMapClickListener true }
                    // Con holgura de dedo (los anillos son pequeños) y el más cercano a donde tocaste.
                    val rp = 18 * ctx.resources.displayMetrics.density
                    val f = m.queryRenderedFeatures(android.graphics.RectF(pt.x - rp, pt.y - rp, pt.x + rp, pt.y + rp), "puntos", "puntos-circulo").minByOrNull { x ->
                        (x.geometry() as? Point)?.let { g -> m.projection.toScreenLocation(LatLng(g.latitude(), g.longitude())) }?.let { q -> Math.hypot((q.x - pt.x).toDouble(), (q.y - pt.y).toDouble()) } ?: Double.MAX_VALUE
                    }
                    val id = f?.getStringProperty("id")
                    val accion = alTocarActual.value
                    if (id != null && accion != null) { accion(id); true } else false
                }
                mapa = m
            }
        }
    }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            // Un mapa que no se ve no vuelve a dibujar al regresar a la app (ver el efecto de abajo).
            val oculto = tapado()
            when (e) {
                Lifecycle.Event.ON_START -> if (!oculto) vista.onStart()
                Lifecycle.Event.ON_RESUME -> if (!oculto) vista.onResume()
                Lifecycle.Event.ON_PAUSE -> vista.onPause()
                Lifecycle.Event.ON_STOP -> vista.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) vista.onStart()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) vista.onResume()
        onDispose { lifecycle.removeObserver(obs); vista.onPause(); vista.onStop(); vista.onDestroy() }
    }
    // El mapa de Cerca sigue compuesto debajo de las páginas (paradero, ruta, viaje en vivo) y cualquier mapa sigue vivo al
    // deslizar su tarjeta fuera de pantalla: mientras no se ve, se detiene su motor de dibujo (contexto GL, mosaicos).
    LaunchedEffect(vista, lifecycle) {
        var detenido = false
        // Durante el gesto atrás se ven los bordes del mapa de abajo: se reanuda para que no aparezca vacío.
        androidx.compose.runtime.snapshotFlow { tapado() }.collectLatest { tapa ->
            if (tapa && !detenido) {
                // Un vaivén corto al deslizar no lo apaga y lo prende.
                kotlinx.coroutines.delay(500)
                detenido = true; vista.onPause(); vista.onStop()
            } else if (!tapa && detenido) {
                detenido = false
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) vista.onStart()
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) vista.onResume()
            }
        }
    }

    // Estilo según el tema; al cambiar, las capas se vuelven a poner.
    val luzMapa = EstilosMapa.base
    LaunchedEffect(mapa, url, luzMapa) {
        val m = mapa ?: return@LaunchedEffect
        // Mientras carga el estilo nuevo nadie toca el viejo (MapLibre lanza error si se usa uno reemplazado).
        estilo = null
        m.setStyle(Style.Builder().fromUri(url)) { s ->
            EstilosMapa.tenir(s)
            s.addSource(GeoJsonSource("tramos"))
            s.addSource(GeoJsonSource("puntos"))
            s.addSource(GeoJsonSource("buses"))
            s.addSource(GeoJsonSource("yo"))
            s.addSource(GeoJsonSource("trafico"))
            s.addSource(GeoJsonSource("zonas"))
            s.addSource(GeoJsonSource("incidentes"))
            // Flujo de TomTom debajo de todo lo nuestro (encima de las calles del mapa base).
            s.addSource(org.maplibre.android.style.sources.RasterSource("flujo",
                org.maplibre.android.style.sources.TileSet("2.2.0", co.saerling.rutas.data.Api.mosaicosTrafico(TemaActual.oscuro)).apply { minZoom = 10f; maxZoom = 18f }, 256))
            s.addLayer(org.maplibre.android.style.layers.RasterLayer("flujo", "flujo").withProperties(rasterOpacity(0.85f),
                // De noche, el verde de TomTom es oscuro y se perdía sobre el mapa: más vivo y más claro.
                org.maplibre.android.style.layers.PropertyFactory.rasterSaturation(if (TemaActual.oscuro) .35f else .1f), org.maplibre.android.style.layers.PropertyFactory.rasterBrightnessMin(if (TemaActual.oscuro) .12f else 0f), visibility(if (flujoActual.value) "visible" else "none")))
            s.addLayer(LineLayer("incidentes-linea", "incidentes").withProperties(
                lineColor(Expression.get("color")), lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(11, 2.5f), Expression.stop(16, 7f))),
                lineOpacity(0.9f), lineCap("round"), lineJoin("round"),
            ))
            s.addLayer(CircleLayer("zonas", "zonas").withProperties(
                circleColor(Expression.get("color")), circleOpacity(0.38f), circleBlur(0.85f),
                circleRadius(Expression.interpolate(Expression.exponential(2f), Expression.zoom(), Expression.stop(10, 14f), Expression.stop(13, 60f), Expression.stop(16, 420f))),
            ))
            // Edificios en 3D al acercarse y con el mapa inclinado (los mosaicos de CARTO traen la altura de OpenMapTiles).
            if (s.getSource("carto") != null) runCatching {
                s.addLayer(org.maplibre.android.style.layers.FillExtrusionLayer("edificios", "carto").apply {
                    sourceLayer = "building"; minZoom = 14.5f
                    setProperties(
                        fillExtrusionColor(EstilosMapa.edificio),
                        fillExtrusionHeight(Expression.coalesce(Expression.get("render_height"), Expression.literal(9))),
                        fillExtrusionBase(Expression.coalesce(Expression.get("render_min_height"), Expression.literal(0))),
                        fillExtrusionOpacity(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(14.5, 0f), Expression.stop(16, 0.85f))),
                    )
                })
            }
            // Recorridos con borde del color del fondo y grosor según el zoom (como Paradero): se leen sobre cualquier calle.
            val fondoMapa = EstilosMapa.base
            s.addLayer(LineLayer("tramos-borde", "tramos").withProperties(lineColor(Expression.get("color")), lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(10, 8f), Expression.stop(16, 18f))), lineOpacity(0.16f), lineCap("round"), lineJoin("round"), lineBlur(4f)))
            s.addLayer(LineLayer("tramos-casco", "tramos").withProperties(lineColor(fondoMapa), lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(10, 5f), Expression.stop(16, 12f))), lineCap("round"), lineJoin("round")).withFilter(Expression.eq(Expression.get("punteado"), false)))
            s.addLayer(LineLayer("tramos-linea", "tramos").withProperties(lineColor(Expression.get("color")), lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(10, 3f), Expression.stop(16, 8f))), lineCap("round"), lineJoin("round")).withFilter(Expression.eq(Expression.get("punteado"), false)))
            s.addLayer(LineLayer("tramos-pie", "tramos").withProperties(lineColor(Expression.get("color")), lineWidth(3.5f), lineCap("round"), lineDasharray(arrayOf(0.1f, 2f))).withFilter(Expression.eq(Expression.get("punteado"), true)))
            val oscuro = TemaActual.oscuro
            for (e in listOf(true, false)) {
                val k = if (e) "e" else "p"
                s.addImage("placa-$k", IconosMapa.placa(ctx, e, false, oscuro))
                s.addImage("placa-$k-g", IconosMapa.placa(ctx, e, true, oscuro))
                s.addImage("punto-$k", IconosMapa.punto(ctx, e, oscuro))
            }
            // Lejos, puntos de color; de cerca, la placa con el bus (como las señales de la calle).
            s.addImage("destino", IconosMapa.destino(ctx))
            // Paradas intermedias de un tramo: círculos del color de su ruta, que crecen con el zoom.
            s.addLayer(CircleLayer("puntos-circulo", "puntos").withProperties(
                circleRadius(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(11, 2.5f), Expression.stop(16, 6f))),
                circleColor(fondoMapa), circleStrokeColor(Expression.get("color")),
                circleStrokeWidth(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(11, 1.5f), Expression.stop(16, 3f))),
                circleOpacity(Expression.switchCase(Expression.eq(Expression.get("apagado"), true), Expression.literal(0.35f), Expression.literal(1f))),
                circleStrokeOpacity(Expression.switchCase(Expression.eq(Expression.get("apagado"), true), Expression.literal(0.35f), Expression.literal(1f))),
            ).withFilter(Expression.neq(Expression.get("color"), "")))
            s.addLayer(SymbolLayer("puntos", "puntos").withProperties(
                // Las estaciones (orden 1, más espaciadas) pasan a placa en 14.6; los paraderos SITP, cada 200 m, esperan
                // a 15.6: antes, en la vista de una ruta, sus placas se montaban unas sobre otras.
                iconImage(Expression.step(Expression.zoom(), Expression.get("lejos"),
                    Expression.stop(14.6, Expression.switchCase(Expression.eq(Expression.get("orden"), Expression.literal(1)), Expression.get("cerca"), Expression.get("lejos"))),
                    Expression.stop(15.6, Expression.get("cerca")))),
                iconAllowOverlap(true), iconIgnorePlacement(true), symbolSortKey(Expression.get("orden")),
                // Las paradas por las que ya pasaste (en la guía) se apagan.
                iconOpacity(Expression.switchCase(Expression.eq(Expression.get("apagado"), true), Expression.literal(0.32f), Expression.literal(1f))),
            ).withFilter(Expression.eq(Expression.get("color"), "")))
            // Nombres de las estaciones (y de las paradas donde subes o bajas), como en Paradero y Transit.
            s.addLayer(SymbolLayer("puntos-nombre", "puntos").withProperties(
                textField(Expression.get("nombre")), textFont(arrayOf("Open Sans Bold")), textSize(11f),
                textOffset(arrayOf(0f, 0.9f)), textAnchor("top"), textOptional(true), textMaxWidth(9f),
                textColor(texto.toArgb()), textHaloColor(if (oscuro) 0xFF09090B.toInt() else 0xFFFDFCFC.toInt()), textHaloWidth(1.4f),
                textOpacity(Expression.switchCase(Expression.eq(Expression.get("apagado"), true), Expression.literal(0.45f), Expression.literal(1f))),
            ).withFilter(Expression.all(Expression.neq(Expression.get("nombre"), ""),
                Expression.any(Expression.eq(Expression.get("orden"), 2), Expression.all(Expression.eq(Expression.get("orden"), 1), Expression.gte(Expression.zoom(), 12.5)), Expression.gte(Expression.zoom(), 15.5)))))
            // Tramo recorrido por cada bus en tráfico mixto, del color de su velocidad (debajo de los buses).
            s.addLayer(LineLayer("trafico", "trafico").withProperties(
                lineColor(Expression.get("color")), lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(12, 3f), Expression.stop(17, 8f))),
                lineOpacity(0.85f), lineCap("round"), lineJoin("round"),
            ))
            // Buses como en Paradero: un bus pequeño visto desde arriba en el color de su sistema, girado hacia donde va.
            // El que tocaste lleva un halo suave y se dibuja más grande; los códigos aparecen al acercarse y no se montan.
            for (sistema in BusesEnMovimiento.SISTEMAS.keys) s.addImage("bus-$sistema", BusesEnMovimiento.imagen(ctx, sistema))
            val tinta = if (oscuro) 0xFFFAFAFA.toInt() else 0xFF09090B.toInt()
            s.addLayer(CircleLayer("buses-halo", "buses").withProperties(
                circleRadius(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(11, 14f), Expression.stop(16, 34f), Expression.stop(17, 42f))),
                circleColor(tinta), circleOpacity(if (oscuro) 0.2f else 0.1f), circleBlur(0.5f),
            ).withFilter(Expression.eq(Expression.get("foco"), 1)))
            val foco = Expression.eq(Expression.get("foco"), 1)
            s.addLayer(SymbolLayer("buses", "buses").withProperties(
                iconImage(Expression.get("icono")), iconRotate(Expression.get("rumbo")), iconRotationAlignment("map"),
                // Más grandes que antes: en el video se veían diminutos al nivel de zoom de una ruta.
                iconSize(Expression.interpolate(Expression.linear(), Expression.zoom(),
                    // A escala de la calle: un troncal mide ~30 dp a zoom 15,5 (antes ~73 dp: tapaba 2-3 cuadras y las esquinas).
                    // Un poco más grandes que la escala exacta de la calle (se veían muy pequeños): a zoom 15,5 un troncal mide ~55 dp, un zonal ~36 y un alimentador ~28.
                    Expression.stop(11, Expression.switchCase(foco, Expression.literal(0.48f), Expression.literal(0.38f))),
                    Expression.stop(14, Expression.switchCase(foco, Expression.literal(0.78f), Expression.literal(0.6f))),
                    Expression.stop(17, Expression.switchCase(foco, Expression.literal(1.3f), Expression.literal(1.02f))))),
                iconAllowOverlap(true), iconIgnorePlacement(true), symbolSortKey(Expression.get("foco")),
                // Un bus que no reporta hace rato se ve atenuado: no se muestra una posición vieja como si fuera de ahora.
                iconOpacity(Expression.switchCase(Expression.eq(Expression.get("viejo"), 1), Expression.literal(0.45f), Expression.literal(1f))),
            ))
            s.addLayer(SymbolLayer("buses-codigo", "buses").withProperties(
                iconImage(Expression.get("etiqueta")), iconAnchor("top"), iconOffset(desplazamientoEtiqueta()),
                // Cuáles caben lo decide la app (conCodigo): dejado al mapa, cada movimiento de un bus reiniciaba el fundido de su
                // etiqueta y los códigos nunca alcanzaban a verse.
                iconAllowOverlap(true), iconIgnorePlacement(true), symbolSortKey(Expression.get("foco")),
                // Tamaño y opacidad por bus, como los buses: con valores fijos, MapLibre pintaba las etiquetas en blanco o no las pintaba.
                iconSize(Expression.switchCase(Expression.eq(Expression.get("foco"), 1), Expression.literal(1.12f), Expression.literal(1f))),
                iconOpacity(Expression.switchCase(Expression.eq(Expression.get("viejo"), 1), Expression.literal(0.6f), Expression.literal(1f))),
            ).withFilter(Expression.eq(Expression.get("conCodigo"), 1)).apply { minZoom = 13f })
            s.addLayer(CircleLayer("incidentes-punto", "incidentes").withProperties(
                circleRadius(6.5f), circleColor(Expression.get("color")), circleStrokeColor(0xFFFFFFFF.toInt()), circleStrokeWidth(2f),
            ).withFilter(Expression.eq(Expression.get("punto"), true)))
            // Tú: un punto de tinta con halo del color del fondo (negro sobre blanco de día, blanco sobre negro de noche).
            s.addLayer(CircleLayer("yo-halo", "yo").withProperties(circleRadius(17f), circleColor(tinta), circleOpacity(0.12f)))
            s.addLayer(CircleLayer("yo", "yo").withProperties(circleRadius(7f), circleColor(tinta), circleStrokeColor(fondoMapa), circleStrokeWidth(4f)))
            estilo = s
        }

    }

    LaunchedEffect(estilo, tramos) {
        val s = estilo ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("tramos")?.setGeoJson(FeatureCollection.fromFeatures(tramos.filter { it.puntos.size > 1 }.map { t ->
            Feature.fromGeometry(LineString.fromLngLats(t.puntos.map { Point.fromLngLat(it[0], it[1]) })).apply {
                addStringProperty("color", String.format("#%06X", 0xFFFFFF and t.color.toArgb())); addBooleanProperty("punteado", t.discontinuo)
            }
        }))
    }
    LaunchedEffect(estilo, puntos) {
        val s = estilo ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("puntos")?.setGeoJson(FeatureCollection.fromFeatures(puntos.map { p ->
            val k = if (p.estacion) "e" else "p"
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
                addStringProperty("id", p.id)
                addStringProperty("cerca", if (p.fuerte) "placa-$k-g" else "placa-$k")
                addStringProperty("lejos", if (p.fuerte) "placa-$k-g" else "punto-$k")
                addNumberProperty("orden", if (p.fuerte) 2 else if (p.estacion) 1 else 0)
                addBooleanProperty("apagado", p.apagado)
                addStringProperty("nombre", p.nombre.orEmpty())
                addStringProperty("color", p.color?.let { String.format("#%06X", 0xFFFFFF and it.toArgb()) } ?: "")
                if (p.destino) { addStringProperty("cerca", "destino"); addStringProperty("lejos", "destino") }
            }
        }))
    }
    // Movimiento de Paradero: cada bus va por la línea de la ruta a la velocidad de sus reportes y se acomoda a cada
    // reporte nuevo en vez de saltar; fuera de la línea sigue con la velocidad que traía. Ver BusesEnMovimiento.
    val movimiento = remember { BusesEnMovimiento() }
    val fuenteLineas = lineasBuses ?: tramos.filter { !it.discontinuo && it.puntos.size > 1 }.map { it.puntos }
    LaunchedEffect(fuenteLineas) {
        movimiento.lineas(fuenteLineas.filter { it.size > 1 }.map { p -> Linea(p.filter { it.size >= 2 }.map { doubleArrayOf(it[0], it[1]) }) })
    }
    LaunchedEffect(buses, resaltado) { movimiento.reportar(buses, resaltado) }
    // En su tarjeta el mapa es una vista previa: sin los códigos de los buses (se amontonan) ni el fundido de 300 ms de las
    // etiquetas, que con buses moviéndose lo dejaba dibujando sin parar. Abierto, todo como siempre.
    val chico = entorno?.chico?.value == true
    LaunchedEffect(estilo, chico) {
        val s = estilo ?: return@LaunchedEffect
        s.transition = if (chico) org.maplibre.android.style.layers.TransitionOptions(0L, 0L, false) else org.maplibre.android.style.layers.TransitionOptions(300L, 0L, true)
        s.getLayer("buses-codigo")?.setProperties(visibility(if (chico) "none" else "visible"))
    }
    val seguirIdActual = rememberUpdatedState(seguirId)
    LaunchedEffect(estilo, resaltado) {
        val s = estilo ?: return@LaunchedEffect
        val fuente = s.getSourceAs<GeoJsonSource>("buses") ?: return@LaunchedEffect
        var deLado = false
        // Reloj monótono (ms) del último cuadro mandado: la espera entre cuadros se duerme con delay en vez de pedir
        // todos los vsync (antes el bucle despertaba 60-120 veces por segundo solo para saltarse cuadros).
        var ultimoCuadro = 0L
        var ultimaCam = 0L
        var vistos = 0
        var vacio = false
        var firmaPrevia = 0L
        var conCodigo = emptySet<String>()
        val etiquetas = HashSet<String>()
        while (true) {
            // Mientras el mapa no se ve, los buses se congelan (ni un cuadro).
            if (tapado()) { androidx.compose.runtime.snapshotFlow { tapado() }.first { !it }; ultimoCuadro = 0L; firmaPrevia = 0L }
            val quieto = co.saerling.rutas.ui.Mov.reducido
            val camara = mapa?.cameraPosition
            val zoomAhora = camara?.zoom ?: 14.0
            // 12 cuadros por segundo, 8 con muchos buses a la vista y 5 con el mapa alejado (zoom < 13) o en viaje. Un bus
            // va a 5-10 m/s: a 12 por segundo avanza menos de un punto de pantalla por cuadro. Con los buses siempre en
            // movimiento, 20 por segundo rehacían la fuente del mapa casi en cada cuadro y calentaban el teléfono.
            val intervalo = when {
                quieto -> BusesEnMovimiento.QUIETO_MS
                // En su tarjeta pequeña un bus avanza un par de puntos por cuadro: tres por segundo bastan.
                entorno?.enTarjeta?.value == true -> 350L
                zoomAhora < 13.0 -> BusesEnMovimiento.CUADRO_LEJOS_MS
                ahorro -> BusesEnMovimiento.CUADRO_LEJOS_MS
                vistos > BusesEnMovimiento.MUCHOS -> BusesEnMovimiento.CUADRO_LLENO_MS
                else -> BusesEnMovimiento.CUADRO_MS
            }
            val falta = intervalo - (System.nanoTime() / 1_000_000 - ultimoCuadro)
            if (falta > 0) kotlinx.coroutines.delay(falta)
            // Un solo cuadro: el dibujo queda alineado con la pantalla.
            val t = androidx.compose.runtime.withFrameMillis { it }
            ultimoCuadro = System.nanoTime() / 1_000_000
            val todos = movimiento.cuadro(quieto)
            // Solo los buses dentro de lo que se ve (con un margen): los de fuera de pantalla ni se mandan al mapa ni
            // hacen que se rehaga la fuente al moverse.
            val caja = runCatching { mapa?.projection?.visibleRegion?.latLngBounds }.getOrNull()
            val cuadro = if (caja == null) todos else {
                val mLat = (caja.latitudeNorth - caja.latitudeSouth) * 0.2; val mLon = (caja.longitudeEast - caja.longitudeWest) * 0.2
                todos.filter { b -> b.en[1] in (caja.latitudeSouth - mLat)..(caja.latitudeNorth + mLat) && b.en[0] in (caja.longitudeWest - mLon)..(caja.longitudeEast + mLon) }
            }
            vistos = cuadro.size
            seguirIdActual.value?.let { id -> todos.firstOrNull { it.id == id } }?.let { b ->
                if (t - ultimaCam > 500) { ultimaCam = t; mapa?.easeCamera(CameraUpdateFactory.newLatLng(LatLng(b.en[1], b.en[0])), 480) }
            }
            if (cuadro.isEmpty() && vacio) { kotlinx.coroutines.delay(300); continue }
            vacio = cuadro.isEmpty()
            // Con el mapa inclinado, cada bus usa el dibujo de lado que toca según hacia dónde va y cómo miras el mapa.
            val inclinado = (camara?.tilt ?: 0.0) > INCLINADO
            if (inclinado != deLado) {
                deLado = inclinado
                s.getLayer("buses")?.setProperties(iconRotationAlignment(if (inclinado) "viewport" else "map"), iconPitchAlignment(if (inclinado) "viewport" else "map"))
                firmaPrevia = 0L
            }
            val vista = camara?.bearing ?: 0.0
            // setGeoJson rehace la fuente entera (teselado + colocación de iconos) en MapLibre: es lo más caro del mapa.
            // Las posiciones se cuantizan a dos puntos de pantalla (dp) con el zoom y la latitud de ahora: si ningún bus se
            // movió de forma visible (ni giró un grado, ni cambió de dibujo de lado), no se manda nada.
            val latRef = camara?.target?.latitude ?: 4.65
            val pxLon = 2 * 360.0 / (512.0 * Math.pow(2.0, zoomAhora)) // dos dp
            val pxLat = (pxLon * Math.cos(Math.toRadians(latRef))).coerceAtLeast(1e-9)
            var firma = 1125899906842597L + (if (inclinado) 7L else 0L) + (if (entorno?.chico?.value == true) 3L else 0L) + Math.round(vista) * 31L
            for (b in cuadro) {
                firma = firma * 31 + b.id.hashCode()
                firma = firma * 31 + Math.round(b.en[0] / pxLon)
                firma = firma * 31 + Math.round(b.en[1] / pxLat)
                firma = firma * 31 + (if (inclinado) Math.round(((b.rumbo - vista) % 360 + 360) % 360 / (360.0 / BusesEnMovimiento.GIROS)) else Math.round(b.rumbo))
                firma = firma * 31 + (if (b.id == resaltado) 1 else 0) + (if (b.viejo) 2 else 0)
            }
            if (firma == firmaPrevia) continue
            firmaPrevia = firma
            conCodigo = if (entorno?.chico?.value == true || zoomAhora < 13.0) emptySet() else codigosQueCaben(cuadro, resaltado, conCodigo, 2 / pxLon, 2 / pxLat)
            // El dibujo de cada código entra al mapa antes de usarse: así sale desde el primer cuadro.
            for (b in cuadro) if (b.id in conCodigo && etiquetas.add(b.etiqueta)) s.addImage(b.etiqueta, IconosMapa.etiqueta(ctx, b.codigo.orEmpty(), colorSistema(b.sistema).toArgb()))
            fuente.setGeoJson(FeatureCollection.fromFeatures(cuadro.map { b ->
                Feature.fromGeometry(Point.fromLngLat(b.en[0], b.en[1])).apply {
                    addStringProperty("id", b.id)
                    addStringProperty("icono", if (inclinado) BusesEnMovimiento.iconoLado(b.sistemaClave, b.rumbo - vista) else b.icono)
                    addStringProperty("codigo", b.codigo.orEmpty())
                    addStringProperty("sistema", b.sistemaClave)
                    addStringProperty("etiqueta", b.etiqueta)
                    addNumberProperty("conCodigo", if (b.id in conCodigo) 1 else 0)
                    addNumberProperty("rumbo", if (inclinado) 0.0 else b.rumbo)
                    addNumberProperty("foco", if (b.id == resaltado) 1 else 0)
                    addNumberProperty("viejo", if (b.viejo) 1 else 0)
                }
            }))
        }
    }
    LaunchedEffect(estilo, buses, trafico) {
        val s = estilo ?: return@LaunchedEffect
        val mixto = setOf("zonal_urbano", "zonal_complementario", "zonal_especial", "alimentador")
        s.getSourceAs<GeoJsonSource>("trafico")?.setGeoJson(FeatureCollection.fromFeatures(if (!trafico) emptyList() else buses.mapNotNull { b ->
            // Solo el tramo que siguió por la calle: una recta entre dos reportes cruza manzanas.
            val tramo = b.trail?.filter { it.size >= 2 } ?: return@mapNotNull null
            val k = b.kmh ?: return@mapNotNull null
            if (b.system !in mixto || tramo.size < 2) return@mapNotNull null
            Feature.fromGeometry(LineString.fromLngLats(tramo.map { Point.fromLngLat(it[0], it[1]) })).apply {
                addStringProperty("color", hexTrafico(nivelTrafico(k.toInt())))
            }
        }))
    }
    LaunchedEffect(estilo, flujo) {
        estilo?.getLayer("flujo")?.setProperties(visibility(if (flujo) "visible" else "none"))
    }
    LaunchedEffect(estilo, incidentes) {
        val s = estilo ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("incidentes")?.setGeoJson(FeatureCollection.fromFeatures(incidentes.flatMap { i ->
            val color = String.format("#%06X", 0xFFFFFF and colorIncidente(i.kind, i.magnitude).toArgb())
            val linea = i.line.filter { it.size >= 2 }
            listOfNotNull(
                if (linea.size >= 2) Feature.fromGeometry(LineString.fromLngLats(linea.map { Point.fromLngLat(it[0], it[1]) })).apply { addStringProperty("color", color); addBooleanProperty("punto", false) } else null,
                Feature.fromGeometry(Point.fromLngLat(i.lon, i.lat)).apply { addStringProperty("color", color); addBooleanProperty("punto", true) },
            )
        }))
    }
    LaunchedEffect(estilo, zonas) {
        val s = estilo ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("zonas")?.setGeoJson(FeatureCollection.fromFeatures(zonas.map { z ->
            Feature.fromGeometry(Point.fromLngLat(z.lon, z.lat)).apply { addStringProperty("color", hexTrafico(z.level)) }
        }))
    }
    LaunchedEffect(estilo, yo) {
        val s = estilo ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("yo")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(yo?.let { Feature.fromGeometry(Point.fromLngLat(it.second, it.first)) })))
    }
    // Se encuadra una vez por cada conjunto nuevo (otro paradero, otra ruta); moverse con el GPS no mueve la cámara.
    val claveEncuadre = encuadrar.map { "%.4f,%.4f".format(it.first, it.second) }.distinct().sorted().joinToString("|")
    LaunchedEffect(mapa, claveEncuadre, vezEncuadre) {
        val m = mapa ?: return@LaunchedEffect
        val pts = encuadrar.distinct()
        if (pts.size >= 2) {
            val b = LatLngBounds.Builder().apply { pts.forEach { include(LatLng(it.first, it.second)) } }.build()
            // El encuadre cabe en la ventana que se ve: la tarjeta es el centro del mapa completo.
            val h = (entorno?.margenAnchoPx ?: 0) + aire; val v = (entorno?.margenAltoPx ?: 0) + aire
            runCatching { m.animateCamera(CameraUpdateFactory.newLatLngBounds(b, h, v, h, v), 650) }
        } else if (pts.size == 1) m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(pts[0].first, pts[0].second), zoom), 650)
    }
    LaunchedEffect(mapa, seguirId) {
        val m = mapa ?: return@LaunchedEffect
        if (seguirId != null && m.cameraPosition.zoom < 15.5) m.animateCamera(CameraUpdateFactory.zoomTo(15.5), 600)
    }
    LaunchedEffect(mapa, seguir) {
        val m = mapa ?: return@LaunchedEffect
        val p = seguir ?: return@LaunchedEffect
        m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.first, p.second), maxOf(m.cameraPosition.zoom, 15.5)), 900)
    }
    LaunchedEffect(pedido) {
        if (pedido > 0) alSoltarActual.value?.invoke()
        val m = mapa ?: return@LaunchedEffect
        val c = centrarEn ?: return@LaunchedEffect
        if (pedido > 0) m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(c.first, c.second), 16.0), 600)
    }

    AndroidView({ vista }, modifier)
}

@Composable
private fun MapaFalso(modifier: Modifier, puntos: List<PuntoMapa>, tramos: List<TramoMapa>, buses: List<Bus>, entorno: EntornoMapa?) {
    val fondo = Color(EstilosMapa.base)
    val calle = Color(EstilosMapa.via)
    val ctx = LocalContext.current
    val oscuro = TemaActual.oscuro
    val iconos = remember(puntos, oscuro) { puntos.associate { it.id to IconosMapa.placa(ctx, it.estacion, it.fuerte, oscuro).asImageBitmap() } }
    val iconosBus = remember(buses) { buses.map { b -> val c = colorSistema(b.system).toArgb(); BusesEnMovimiento.imagen(ctx, BusesEnMovimiento.icono(b.system).removePrefix("bus-")).asImageBitmap() to IconosMapa.etiqueta(ctx, b.code.orEmpty(), c).asImageBitmap() } }
    androidx.compose.foundation.Canvas(modifier) {
        drawRect(fondo)
        for (i in 0..12) {
            drawLine(calle, androidx.compose.ui.geometry.Offset(size.width * i / 12f, 0f), androidx.compose.ui.geometry.Offset(size.width * i / 12f - 80f, size.height), 6f)
            drawLine(calle, androidx.compose.ui.geometry.Offset(0f, size.height * i / 12f), androidx.compose.ui.geometry.Offset(size.width, size.height * i / 12f + 40f), 4f)
        }
        val todos = tramos.flatMap { it.puntos } + puntos.map { listOf(it.lon, it.lat) } + buses.map { listOf(it.lon, it.lat) }
        if (todos.isEmpty()) return@Canvas
        val minX = todos.minOf { it[0] }; val maxX = todos.maxOf { it[0] }; val minY = todos.minOf { it[1] }; val maxY = todos.maxOf { it[1] }
        val mx = 60f + (entorno?.margenAnchoPx ?: 0); val my = 60f + (entorno?.margenAltoPx ?: 0)
        fun pos(lon: Double, lat: Double) = androidx.compose.ui.geometry.Offset(
            (mx + (lon - minX) / (maxX - minX).coerceAtLeast(1e-6) * (size.width - mx * 2)).toFloat(),
            (my + (maxY - lat) / (maxY - minY).coerceAtLeast(1e-6) * (size.height - my * 2)).toFloat())
        tramos.forEach { t -> t.puntos.zipWithNext { a, b -> drawLine(t.color, pos(a[0], a[1]), pos(b[0], b[1]), 10f, cap = androidx.compose.ui.graphics.StrokeCap.Round) } }
        puntos.forEach { p -> iconos[p.id]?.let { im -> val o = pos(p.lon, p.lat); drawImage(im, androidx.compose.ui.geometry.Offset(o.x - im.width / 2f, o.y - im.height / 2f)) } }
        buses.forEachIndexed { i, b ->
            val o = pos(b.lon, b.lat); val (c, e) = iconosBus[i]
            rotate((b.bearing ?: 0.0).toFloat(), o) { drawImage(c, androidx.compose.ui.geometry.Offset(o.x - c.width / 2f, o.y - c.height / 2f)) }
            drawImage(e, androidx.compose.ui.geometry.Offset(o.x - e.width / 2f, o.y + 22 * density))
        }
    }
}

/**
 * Dónde va la etiqueta del bus: debajo del bus aunque vaya de norte a sur (el bus gira, la etiqueta no). Es la mitad
 * del largo del ícono a ese zoom más 2 dp, por sistema y según si está resaltado (auditoría).
 */
private fun desplazamientoEtiqueta(): Expression {
    fun par(y: Float) = Expression.literal(arrayOf(0f, y))
    fun porSistema(troncal: Float, zonal: Float, alim: Float, cable: Float) = Expression.match(Expression.get("sistema"), par(zonal),
        Expression.stop("troncal", par(troncal)), Expression.stop("alimentador", par(alim)), Expression.stop("zonal_especial", par(alim)), Expression.stop("transmicable", par(cable)))
    val foco = Expression.eq(Expression.get("foco"), 1)
    return Expression.interpolate(Expression.linear(), Expression.zoom(),
        Expression.stop(11, Expression.switchCase(foco, porSistema(18f, 13f, 10f, 10f), porSistema(15f, 11f, 9f, 10f))),
        Expression.stop(14, Expression.switchCase(foco, porSistema(28f, 19f, 16f, 12f), porSistema(22f, 15f, 12f, 12f))),
        Expression.stop(17, Expression.switchCase(foco, porSistema(46f, 31f, 25f, 14f), porSistema(37f, 25f, 20f, 14f))))
}

/** Cómo va el tráfico según la velocidad de los buses en tráfico mixto (las paradas incluidas). */
fun nivelTrafico(kmh: Int) = when { kmh >= 15 -> "fluido"; kmh >= 8 -> "moderado"; else -> "lento" }
fun colorTrafico(nivel: String?): Color = when (nivel) { "fluido" -> if (TemaActual.oscuro) Color(0xFF45CC72) else Color(0xFF3F9A5C); "moderado" -> if (TemaActual.oscuro) Color(0xFFF7B04A) else Color(0xFFDD9430)
    "lento" -> if (TemaActual.oscuro) Color(0xFFF26166) else Color(0xFFCC4439); else -> Color(0xFF8E8E93) }
/** El mismo nivel para una letra: los tonos que se leen sobre el papel. */
fun letraTrafico(nivel: String?): Color = when (nivel) { "fluido" -> LectorColors.Bien; "moderado" -> LectorColors.Tarde; "lento" -> LectorColors.Error; else -> LectorColors.Muted }
private fun hexTrafico(nivel: String?) = String.format("#%06X", 0xFFFFFF and colorTrafico(nivel).toArgb())

/** Distancia en metros entre dos puntos (lat, lon), aproximada para distancias cortas. */
fun metrosEntre(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
    val dy = (a.first - b.first) * 111_320.0
    val dx = (a.second - b.second) * 111_320.0 * Math.cos(Math.toRadians(a.first))
    return Math.hypot(dx, dy)
}

/** Color de un incidente vial: cierres y accidentes en rojo oscuro, trancones según qué tan graves. */
fun colorIncidente(tipo: String, magnitud: Int): Color = when (tipo) {
    "cierre" -> Color(0xFF9B1C1C); "accidente" -> Color(0xFFD7262C); "obra" -> Color(0xFFF08A24)
    else -> when (magnitud) { 3, 4 -> Color(0xFFB4232A); 2 -> Color(0xFFE5484D); else -> Color(0xFFF2A33D) }
}

/** El mismo aviso para un ícono en la página: los tonos que se leen sobre el papel. */
fun letraIncidente(tipo: String, magnitud: Int): Color = when (tipo) {
    "cierre", "accidente" -> LectorColors.Error; "obra" -> LectorColors.Tarde
    else -> if (magnitud >= 2) LectorColors.Error else LectorColors.Tarde
}

/** Hay una página a pantalla completa encima del mapa (lo pone RutasApp): el bucle de buses se detiene mientras tanto. */
object TapaMapa {
    var activa by androidx.compose.runtime.mutableStateOf(false)
}

/**
 * Al cambiar de tamaño, Android estira el último dibujo del mapa hasta que llega el nuevo. Mientras tanto se deja encima
 * una foto de ese dibujo, en su escala y centrada, y se retira cuando el mapa ya se dibujó con el tamaño nuevo.
 */
private fun sinEstiron(vista: MapView) {
    val textura = (0 until vista.childCount).map { vista.getChildAt(it) }.filterIsInstance<android.view.TextureView>().firstOrNull() ?: return
    val suyo = textura.surfaceTextureListener ?: return
    var foto: android.widget.ImageView? = null
    var dibujos = 0
    var vez = 0
    fun soltar() {
        val f = foto ?: return
        foto = null
        f.animate().alpha(0f).setDuration(120).withEndAction { vista.removeView(f) }.start()
    }
    vista.addOnDidFinishRenderingFrameListener { _, _, _ -> if (foto != null && ++dibujos == 3) textura.postDelayed({ if (dibujos >= 3) soltar() }, 60) }
    textura.surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener by suyo {
        var ancho = 0; var alto = 0
        override fun onSurfaceTextureAvailable(s: android.graphics.SurfaceTexture, w: Int, h: Int) { ancho = w; alto = h; suyo.onSurfaceTextureAvailable(s, w, h) }
        override fun onSurfaceTextureSizeChanged(s: android.graphics.SurfaceTexture, w: Int, h: Int) {
            // Con una foto puesta (abrir y cerrar rápido) sirve la misma: lo que hay debajo aún no está listo.
            if (foto == null && ancho > 0 && alto > 0) runCatching { textura.getBitmap(ancho, alto) }.getOrNull()?.let { b ->
                b.density = android.graphics.Bitmap.DENSITY_NONE
                val f = android.widget.ImageView(vista.context).apply { scaleType = android.widget.ImageView.ScaleType.CENTER; setImageBitmap(b); setBackgroundColor(EstilosMapa.base) }
                f.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
                vista.addView(f, 1, android.widget.FrameLayout.LayoutParams(-1, -1))
                f.layout(0, 0, w, h)
                foto = f
            }
            dibujos = 0
            // Nunca se queda puesta, aunque el mapa no vuelva a dibujar.
            val esta = ++vez; textura.postDelayed({ if (esta == vez) soltar() }, 1500)
            ancho = w; alto = h
            suyo.onSurfaceTextureSizeChanged(s, w, h)
        }
    }
}

/**
 * Los buses cuyo código cabe en el mapa sin montarse en otro. Primero el que tocaste y los que ya lo mostraban (para que
 * no titilen). [dpLon] y [dpLat]: puntos de pantalla por grado con el zoom de ahora.
 */
internal fun codigosQueCaben(buses: List<BusDibujado>, resaltado: String?, previos: Set<String>, dpLon: Double, dpLat: Double): Set<String> {
    val puestos = ArrayList<DoubleArray>()
    val caben = LinkedHashSet<String>()
    for (b in buses.sortedByDescending { (if (it.id == resaltado) 2 else 0) + (if (it.id in previos) 1 else 0) }) {
        if (caben.size >= 60) break
        val x = b.en[0] * dpLon; val y = b.en[1] * dpLat
        val medio = (b.codigo.orEmpty().length.coerceAtLeast(3) * 7 + 16) / 2.0
        if (puestos.any { p -> Math.abs(p[0] - x) < p[2] + medio && Math.abs(p[1] - y) < 21 }) continue
        puestos.add(doubleArrayOf(x, y, medio)); caben.add(b.id)
    }
    return caben
}
