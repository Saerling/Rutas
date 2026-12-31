package co.saerling.rutas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import co.saerling.rutas.data.Api
import co.saerling.rutas.data.Guardados
import co.saerling.rutas.data.PlanResult
import co.saerling.rutas.ui.*
import co.saerling.rutas.ui.rutas.*
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Capturas de cada pantalla con datos reales del servidor (guardados en test/resources/datos). Salen en build/capturas. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class CapturasTest {
    @get:Rule val rule = createComposeRule()

    private fun dato(n: String) = javaClass.classLoader!!.getResource("datos/$n.json")!!.readText()

    private fun preparar() {
        val ctx = RuntimeEnvironment.getApplication()
        ModoPrueba.activo = true
        Guardados.iniciar(ctx)
        Aspecto.iniciar(ctx)
        co.saerling.rutas.ui.mochy.EstiloApp.iniciar(ctx)
        co.saerling.rutas.fx.Fx.init(ctx)
        Api.simulado = { ruta ->
            when {
                ruta.startsWith("/api/nearby") -> dato("nearby")
                ruta.startsWith("/api/search") -> dato("search")
                ruta.startsWith("/api/health") -> dato("health")
                // La consulta liviana de varios paraderos: las mismas llegadas para cada uno.
                ruta.startsWith("/api/stops?ids=") -> {
                    val ids = java.net.URLDecoder.decode(ruta.substringAfter("ids=").substringBefore("&"), "UTF-8").split(",")
                    val d = Json.parseToJsonElement(dato("stop")) as kotlinx.serialization.json.JsonObject
                    """{"feed":${d["feed"]},"stops":[${ids.joinToString(",") { """{"id":"$it","arrivals":${d["arrivals"]}}""" }}]}"""
                }
                ruta.startsWith("/api/stops") -> dato("stop")
                ruta.startsWith("/api/routes") -> dato("route")
                ruta.startsWith("/api/plan") -> dato("plan")
                ruta.startsWith("/api/alerts") -> dato("alerts")
                ruta.startsWith("/api/vehicles") -> dato("vehicles")
                ruta.startsWith("/api/traffic") -> dato("traffic")
                ruta.startsWith("/api/news") -> dato("news")
                ruta.startsWith("/api/model") -> """{"estado":"activo","modelo":{"version":"23 dic, 7:13 p. m.","tramos":1284310,"dias":16,"mejoraPct":35.4,"errorHorarioS":48.0,"errorModeloS":31.0,"arboles":400,"tramosConocidos":21906},"historial":{"archivos":384,"dias":16,"mb":212.0}}"""
                ruta.startsWith("/api/incidents") -> """{"source":"prueba","incidents":[{"id":"1","kind":"cierre","title":"Obra en la vía","from":"AC 26","lat":4.63,"lon":-74.08},{"id":"2","kind":"accidente","from":"KR 30","lat":4.64,"lon":-74.09},{"id":"3","kind":"trancon","magnitude":3,"from":"AC 80","delay":420,"lat":4.65,"lon":-74.07},{"id":"4","kind":"obra","from":"CL 13","lat":4.62,"lon":-74.1}]}"""
                else -> "[]"
            }
        }
    }

    private fun capturar(nombre: String, oscuro: Boolean = true, nord: Boolean = false, mapa: Boolean = false, portada: Boolean = false, vueltas: Int = 24, contenido: @Composable () -> Unit) {
        preparar()
        ModoPrueba.mapaAbierto = mapa
        TemaActual.dia = !oscuro; TemaActual.puro = !nord; TemaActual.nord = nord
        rule.mainClock.autoAdvance = false
        rule.setContent {
            LectorTheme(acento = colorDePaleta(Paletas.porDefecto.nombre), oscuro = oscuro, puro = !nord, nord = nord) {
                Box(Modifier.fillMaxSize().background(LectorColors.Bg)) { contenido(); if (portada) PortadaCapa() }
            }
        }
        // Los datos llegan en otro hilo: se espera y luego se dibuja un fotograma, así la captura ve lo último.
        repeat(vueltas) { Thread.sleep(150); rule.mainClock.advanceTimeBy(250) }
        rule.onRoot().captureRoboImage("build/capturas/$nombre.png")
    }

    private val almacen get() = Almacen.obtener(RuntimeEnvironment.getApplication())

    @Test fun cerca() { co.saerling.rutas.data.Ubicacion.poner(4.637 to -74.083); capturar("01-cerca") { RutasApp(almacen) } }
    // La portada: con el próximo bus, cuando llega, sin ubicación y cómo se enciende desde la pantalla de inicio.
    @Test fun portada() { co.saerling.rutas.data.Ubicacion.poner(4.637 to -74.083); abierta { capturar("30-portada", oscuro = false, portada = true) { RutasApp(almacen) } } }
    @Test fun portadaLlego() = capturar("31-portada-llego", oscuro = false, vueltas = 8) { Portada(DatoPortada("Ya llegó", "K635, Av. Boyacá con Calle 26 frente al Centro Comercial, según horario", llego = true), { 0f }, viva = true) }
    @Config(qualifiers = "w891dp-h411dp-xhdpi") @Test fun portadaAcostada() { co.saerling.rutas.data.Ubicacion.poner(4.637 to -74.083); abierta { capturar("33-portada-acostada", oscuro = false, portada = true) { RutasApp(almacen) } } }
    // La luz a mitad de camino hacia el ícono, con la app entrando debajo.
    @Test fun portadaEntra() = entrando("32-portada-entra", .2f)
    @Test fun portadaEntra2() = entrando("32b-portada-entra", .42f)
    private fun entrando(nombre: String, cuanto: Float) {
        co.saerling.rutas.data.Ubicacion.poner(4.637 to -74.083)
        PortadaRutas.cierre = cuanto
        try { capturar(nombre, oscuro = false) { RutasApp(almacen); Portada(DatoPortada("4 min", "y pasa el E32"), { cuanto }, viva = false, icono = PortadaRutas.icono) } } finally { PortadaRutas.cierre = 1f }
    }
    private fun abierta(que: () -> Unit) { PortadaRutas.abrir(PortadaRutas.Motivo.SIGNO); try { que() } finally { PortadaRutas.motivo = null; PortadaRutas.cierre = 1f; PortadaRutas.pideEntrar = false } }
    @Test fun apertura() = try { ArranqueRevelado.valor = 0f; capturar("34-apertura-0", oscuro = false) { Portada(DatoPortada("4 min", "y pasa el E32"), { 0f }, viva = false) } } finally { ArranqueRevelado.valor = 1f }
    @Test fun aperturaMedia() = try { ArranqueRevelado.valor = .5f; capturar("35-apertura-1", oscuro = false) { Portada(DatoPortada("4 min", "y pasa el E32"), { 0f }, viva = false) } } finally { ArranqueRevelado.valor = 1f }
    /** El ícono en las formas de los lanzadores, el temático de un color, el de notificación, el de antes de Android 8 y los atajos. */
    @Config(qualifiers = "w411dp-h420dp-xxhdpi") @Test fun iconos() = capturar("36-iconos", oscuro = false) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val d = density
            drawContext.canvas.nativeCanvas.let { lienzo ->
                fun adaptable(id: Int, x: Float, y: Float, lado: Float, radio: Float, mono: Boolean = false) {
                    val a = ctx.getDrawable(id) as android.graphics.drawable.AdaptiveIconDrawable
                    lienzo.save()
                    lienzo.clipPath(android.graphics.Path().apply { addRoundRect(x * d, y * d, (x + lado) * d, (y + lado) * d, radio * d, radio * d, android.graphics.Path.Direction.CW) })
                    val m = lado / 4f
                    val r = android.graphics.Rect(((x - m) * d).toInt(), ((y - m) * d).toInt(), ((x + lado + m) * d).toInt(), ((y + lado + m) * d).toInt())
                    if (mono) { lienzo.drawColor(0xFFDDE3F0.toInt()); a.monochrome!!.mutate().apply { setTint(0xFF2A3A5E.toInt()); bounds = r; draw(lienzo) } }
                    else { a.background.apply { bounds = r; draw(lienzo) }; a.foreground.apply { bounds = r; draw(lienzo) } }
                    lienzo.restore()
                }
                adaptable(R.mipmap.ic_launcher, 20f, 50f, 110f, 55f)
                adaptable(R.mipmap.ic_launcher, 150f, 50f, 110f, 30f)
                adaptable(R.mipmap.ic_launcher, 280f, 50f, 110f, 55f, mono = true)
                listOf(R.drawable.ic_atajo_tullave, R.drawable.ic_atajo_casa, R.drawable.ic_atajo_trabajo, R.drawable.ic_atajo_novedades).forEachIndexed { i, id -> adaptable(id, 20f + i * 66f, 190f, 52f, 26f) }
                val noti = ctx.getDrawable(R.drawable.ic_noti)!!.mutate().apply { setTint(0xFF17150F.toInt()) }
                listOf(18f, 24f, 48f).forEachIndexed { i, t -> noti.setBounds(((20f + i * 50f) * d).toInt(), (270f * d).toInt(), ((20f + i * 50f + t) * d).toInt(), ((270f + t) * d).toInt()); noti.draw(lienzo) }
                val viejo = android.graphics.BitmapFactory.decodeResource(ctx.resources, R.mipmap.ic_launcher)
                if (viejo != null) lienzo.drawBitmap(viejo, null, android.graphics.RectF(200f * d, 260f * d, 272f * d, 332f * d), null)
            }
        }
    }
    @Test fun ir() = pantallaIr("02-ir", true)
    @Test fun irDia() = pantallaIr("02b-ir-dia", false)
    private fun pantallaIr(nombre: String, oscuro: Boolean) {
        Planeador.hasta = co.saerling.rutas.data.Place("x", "Universidad Nacional", "Teusaquillo", "stop", 4.638, -74.084)
        Planeador.desde = co.saerling.rutas.data.Place("y", "Calle 57", "Chapinero", "stop", 4.649, -74.063)
        val plan = Json { ignoreUnknownKeys = true; coerceInputValues = true }.decodeFromString<PlanResult>(dato("plan"))
        // Las horas del plan guardado ya pasaron: se corren a ahora para que se vean como en la calle.
        val t0 = java.time.OffsetDateTime.parse(plan.itineraries.minOf { it.start })
        val corre = java.time.Duration.between(t0, java.time.OffsetDateTime.now().plusMinutes(3))
        fun m(s: String) = java.time.OffsetDateTime.parse(s).plus(corre).toString()
        Planeador.resultado = plan.copy(itineraries = plan.itineraries.map { x -> x.copy(start = m(x.start), end = m(x.end), legs = x.legs.map { l -> l.copy(start = m(l.start), end = m(l.end)) }) }, next = null)
        Planeador.claveRes = "x|y"
        capturar(nombre, oscuro) { RutasApp(almacen, Pestana.Ir) }
    }
    // Páginas enteras (pantalla larga) y el mapa abierto, para revisar todo lo que queda bajo el pliegue.
    @Config(qualifiers = "w411dp-h2400dp-xhdpi") @Test fun cercaLarga() { co.saerling.rutas.data.Ubicacion.poner(4.637 to -74.083); capturar("20-cerca-larga", oscuro = false) { RutasApp(almacen) } }
    @Config(qualifiers = "w411dp-h2400dp-xhdpi") @Test fun rutaLarga() = capturar("21-ruta-larga", oscuro = false) { RutasApp(almacen, capaInicial = Capa.Ruta("x")) }
    @Config(qualifiers = "w411dp-h1900dp-xhdpi") @Test fun paraderoLargo() = capturar("22-paradero-largo", oscuro = false) { RutasApp(almacen, capaInicial = Capa.Paradero("x")) }
    @Test fun cercaMapa() { co.saerling.rutas.data.Ubicacion.poner(4.637 to -74.083); capturar("23-cerca-mapa", oscuro = false, mapa = true) { RutasApp(almacen) } }
    @Test fun rutaNord() = capturar("24-ruta-nord", nord = true) { RutasApp(almacen, capaInicial = Capa.Ruta("x")) }
    @Test fun buscar() = capturar("03-buscar") { RutasApp(almacen, Pestana.Buscar) }
    @Test fun buscarDia() { MisRutasPrueba(); capturar("03b-buscar-dia", oscuro = false) { RutasApp(almacen, Pestana.Buscar) } }
    private fun MisRutasPrueba() { co.saerling.rutas.data.MisRutas.iniciar(RuntimeEnvironment.getApplication()); repeat(3) { co.saerling.rutas.data.MisRutas.usar("A642·H642") } }
    @Test fun modelo() = capturar("16-modelo", oscuro = false) { RutasApp(almacen, Pestana.Modelo) }
    @Test fun modeloNoche() = capturar("16b-modelo-noche") { RutasApp(almacen, Pestana.Modelo) }
    @Test fun novedadesDia() { MisRutasPrueba(); capturar("13b-novedades-dia", oscuro = false) { RutasApp(almacen, capaInicial = Capa.Novedades) } }
    @Test fun offline() = capturar("17-mapa-offline", oscuro = false) { RutasApp(almacen, capaInicial = Capa.MapaOffline) }
    @Test fun ajustes() = capturar("04-ajustes") { RutasApp(almacen, Pestana.Ajustes) }
    @Test fun paradero() = capturar("05-paradero") { RutasApp(almacen, capaInicial = Capa.Paradero("x")) }
    @Test fun ruta() = capturar("06-ruta") { RutasApp(almacen, capaInicial = Capa.Ruta("x")) }
    @Test fun viaje() {
        val plan = Json { ignoreUnknownKeys = true; coerceInputValues = true }.decodeFromString<PlanResult>(dato("plan"))
        capturar("07-viaje") { RutasApp(almacen, capaInicial = Capa.Viaje(plan.itineraries.first())) }
    }
    @Test fun personalizacion() = capturar("08-personalizacion") { RutasApp(almacen, capaInicial = Capa.Personalizacion) }
    @Test fun novedades() {
        co.saerling.rutas.data.MisRutas.iniciar(RuntimeEnvironment.getApplication())
        repeat(3) { co.saerling.rutas.data.MisRutas.usar("A642·H642") }
        capturar("13-novedades") { RutasApp(almacen, capaInicial = Capa.Novedades) }
    }
    @Test fun guardados() = pantallaGuardados("14-guardados", true)
    @Test fun guardadosDia() = pantallaGuardados("14b-guardados-dia", false)
    private fun pantallaGuardados(nombre: String, oscuro: Boolean) {
        preparar()
        co.saerling.rutas.data.MisRutas.iniciar(RuntimeEnvironment.getApplication())
        val s = co.saerling.rutas.data.Stop("7107", "Universidad Nacional", "station", 4.637, -74.079)
        if (!co.saerling.rutas.data.Guardados.esParadero(s.id)) co.saerling.rutas.data.Guardados.alternar(s)
        capturar(nombre, oscuro) { RutasApp(almacen, Pestana.Guardados) }
    }
    @Test fun tarjeta() = capturar("12-tarjeta") { RutasApp(almacen, capaInicial = Capa.Tarjeta) }
    @Test fun tarjetaLeida() {
        TarjetaPrueba.dato = co.saerling.rutas.data.TuLlave.Tarjeta("1010000012345678", 12400, listOf(
            co.saerling.rutas.data.TuLlave.Movimiento(co.saerling.rutas.data.TuLlave.Tipo.VIAJE, java.time.LocalDate.now().toString() + "T07:42:10", 3550, 12400),
            co.saerling.rutas.data.TuLlave.Movimiento(co.saerling.rutas.data.TuLlave.Tipo.RECARGA, java.time.LocalDate.now().toString() + "T07:30:02", 10000, 15950),
            co.saerling.rutas.data.TuLlave.Movimiento(co.saerling.rutas.data.TuLlave.Tipo.VIAJE, "2026-10-30T18:12:44", 3550, 5950),
        ))
        capturar("12b-tarjeta-leida") { RutasApp(almacen, capaInicial = Capa.Tarjeta) }
        TarjetaPrueba.dato = null
    }
    @Test fun vias() = capturar("15-vias") { RutasApp(almacen, capaInicial = Capa.Vias) }
    @Test fun bibliotecaFx() = capturar("11-biblioteca-fx") { RutasApp(almacen, capaInicial = Capa.BibliotecaFx) }
    @Test fun cercaClaro() = capturar("09-cerca-claro", oscuro = false) { RutasApp(almacen) }
    // De día y en Nord, las que más color llevan encima de la luz.
    private fun plan() = Json { ignoreUnknownKeys = true; coerceInputValues = true }.decodeFromString<PlanResult>(dato("plan"))
    @Config(qualifiers = "w411dp-h1900dp-xhdpi") @Test fun viajeDia() { val p = plan(); capturar("40-viaje-dia", oscuro = false) { RutasApp(almacen, capaInicial = Capa.Viaje(p.itineraries.first())) } }
    @Config(qualifiers = "w411dp-h1900dp-xhdpi") @Test fun viajeNord() { val p = plan(); capturar("41-viaje-nord", nord = true) { RutasApp(almacen, capaInicial = Capa.Viaje(p.itineraries.first())) } }
    @Config(qualifiers = "w411dp-h2400dp-xhdpi") @Test fun viasDia() = capturar("42-vias-dia", oscuro = false) { RutasApp(almacen, capaInicial = Capa.Vias) }
    /** El viaje guiado: se pone el estado por dentro, porque la guía de verdad necesita el GPS. */
    private fun guiado(nombre: String, nord: Boolean, guia: (co.saerling.rutas.data.Itinerary) -> co.saerling.rutas.data.Guia) {
        val g = co.saerling.rutas.data.GuiaViaje; val v = plan().itineraries.first()
        @Suppress("UNCHECKED_CAST") fun poner(campo: String, valor: Any?) = g.javaClass.getDeclaredField("$campo\$delegate").run { isAccessible = true; (get(g) as androidx.compose.runtime.MutableState<Any?>).value = valor }
        poner("viaje", v); poner("guia", guia(v))
        try { capturar(nombre, oscuro = false, nord = nord) { RutasApp(almacen, capaInicial = Capa.Viaje(v)) } } finally { poner("viaje", null); poner("guia", co.saerling.rutas.data.Guia.Esperando) }
    }
    @Config(qualifiers = "w411dp-h1900dp-xhdpi") @Test fun guiaEsperando() = guiado("48-guia-esperando", false) { co.saerling.rutas.data.Guia.Esperando }
    @Config(qualifiers = "w411dp-h1900dp-xhdpi") @Test fun guiaEnBus() = guiado("49-guia-bus", false) { v -> co.saerling.rutas.data.Guia.EnBus(v.legs.indexOfFirst { l -> l.mode == "transit" }, 2, 6, false, 3, false) }
    @Config(qualifiers = "w411dp-h1900dp-xhdpi") @Test fun guiaEnBusNord() = guiado("50-guia-bus-nord", true) { v -> co.saerling.rutas.data.Guia.EnBus(v.legs.indexOfFirst { l -> l.mode == "transit" }, 2, 6, false, 3, false) }
    @Test fun tarjetaLeidaDia() {
        TarjetaPrueba.dato = co.saerling.rutas.data.TuLlave.Tarjeta("1010000012345678", 12400, emptyList())
        try { capturar("43b-tarjeta-leida-dia", oscuro = false) { RutasApp(almacen, capaInicial = Capa.Tarjeta) } } finally { TarjetaPrueba.dato = null }
    }
    @Test fun tarjetaDia() = capturar("43-tarjeta-dia", oscuro = false) { RutasApp(almacen, capaInicial = Capa.Tarjeta) }
    @Config(qualifiers = "w411dp-h1900dp-xhdpi") @Test fun ajustesDia() = capturar("44-ajustes-dia", oscuro = false) { RutasApp(almacen, Pestana.Ajustes) }
    @Test fun bibliotecaDia() = capturar("45-biblioteca-dia", oscuro = false) { RutasApp(almacen, capaInicial = Capa.BibliotecaFx) }
    @Config(qualifiers = "w411dp-h1900dp-xhdpi") @Test fun personalizacionDia() = capturar("46-personalizacion-dia", oscuro = false) { RutasApp(almacen, capaInicial = Capa.Personalizacion) }
    @Config(qualifiers = "w411dp-h1900dp-xhdpi") @Test fun cercaNord() = capturar("47-cerca-nord", nord = true) { RutasApp(almacen) }

    @Test fun actualizacion() = capturar("10-actualizacion") {
        co.saerling.rutas.ui.mochy.HojaActualizacion(
            "Nueva versión disponible", "Rutas 0.2.7 (compilación 7) está lista para descargar. Tienes la 0.2.6.",
            "38,2 MB · se instala encima, sin perder nada", "Estética Mochy en toda la app\\nActualizador dentro de la app",
            co.saerling.rutas.ui.bitchord.EstadoDescarga.Descargando(0.42f),
            listOf(co.saerling.rutas.ui.bitchord.AccionAlerta("Descargando…", destacada = false, activa = false) {}), {},
        )
    }
}
