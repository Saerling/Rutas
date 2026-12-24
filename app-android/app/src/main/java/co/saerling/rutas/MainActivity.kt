package co.saerling.rutas

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import kotlinx.coroutines.launch
import co.saerling.rutas.data.Guardados
import co.saerling.rutas.data.Ubicacion
import co.saerling.rutas.ui.*
import co.saerling.rutas.ui.rutas.RutasApp

class MainActivity : ComponentActivity() {
    private lateinit var almacen: Almacen

    override fun onResume() {
        super.onResume()
        MovimientoReducido.actualizar()
        if (Ubicacion.tienePermiso(this)) Ubicacion.empezar(this)
    }

    override fun onPause() {
        super.onPause()
        // Con un viaje guiado, el servicio sigue la ubicación; si no, se apaga al salir de la app.
        Ubicacion.parar(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        co.saerling.rutas.fx.Fx.init(this)
        co.saerling.rutas.ui.rutas.encenderFxIniciales(this)
        MovimientoReducido.actualizar()
        Tacto.iniciar(window.decorView)
        Aspecto.iniciar(applicationContext)
        co.saerling.rutas.ui.mochy.EstiloApp.iniciar(applicationContext)
        co.saerling.rutas.data.Api.iniciar(applicationContext)
        Guardados.iniciar(applicationContext)
        co.saerling.rutas.ui.rutas.UltimoSaldo.iniciar(applicationContext)
        arrancarEnFondo()
        almacen = Almacen.obtener(applicationContext)
        aplicarBarras(oscuro = true)
        if (savedInstanceState == null) { NuevaVersion.alArrancar(applicationContext); co.saerling.rutas.ui.rutas.Atajo.pedir(intent) }
        MovimientoApp.iniciar(applicationContext)
        MovimientoReducido.actualizar()
        @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
        val recompositor = window.decorView.createLifecycleAwareWindowRecomposer(MovimientoApp.escala, lifecycle)
        // Sin el fundido del sistema: el primer cuadro de la app ya es igual, y al fundirse el signo parpadeaba.
        if (android.os.Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { it.remove() }
        setContent(parent = recompositor) { App(almacen) { aplicarBarras(it) } }
        // El naranja de la pantalla de inicio ya no hace falta detrás: el fondo de la ventana es el del tema.
        window.decorView.postDelayed({ window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(co.saerling.rutas.ui.LectorColors.Bg.let { c -> Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()) })) }, 2_000)
    }

    override fun onStart() { super.onStart(); co.saerling.rutas.data.Visible.en.value = true }
    override fun onStop() { co.saerling.rutas.data.Visible.ocultada = System.currentTimeMillis(); co.saerling.rutas.data.Visible.en.value = false; super.onStop() }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        co.saerling.rutas.ui.rutas.Atajo.pedir(intent)
    }

    /**
     * Lo que no pinta el primer cuadro va a un hilo aparte (una vez por proceso): canales de notificación, esperas de
     * la campana, rutas usadas, avisos programados, detección de vehículo y limpieza de APK viejos. La interfaz lee su
     * estado de Compose y se actualiza sola cuando terminan de cargar (un instante después).
     */
    private fun arrancarEnFondo() {
        if (!arrancado.compareAndSet(false, true)) return
        val app = applicationContext
        // Los objetos con estado de Compose se crean aquí, en el hilo principal: si nacieran en el hilo de fondo
        // después de que la primera composición abrió su snapshot, leerlos en ella lanzaría IllegalStateException.
        co.saerling.rutas.data.Vigia.esperas; co.saerling.rutas.data.MisRutas.usos
        co.saerling.rutas.data.Abordaje.estado; co.saerling.rutas.data.Recordatorio.programados
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { co.saerling.rutas.data.GuiaServicio.crearCanales(app) }
            runCatching { co.saerling.rutas.data.Vigia.iniciar(app) }
            runCatching { co.saerling.rutas.data.MisRutas.iniciar(app) }
            runCatching { co.saerling.rutas.data.Recordatorio.iniciar(app) }
            runCatching {
                co.saerling.rutas.data.Abordaje.iniciar(app)
                if (co.saerling.rutas.data.Abordaje.activo) co.saerling.rutas.data.Movimiento.registrar(app)
            }
            runCatching { NuevaVersion.limpiarDescargas(app) }
        }
    }

    private companion object {
        val arrancado = java.util.concurrent.atomic.AtomicBoolean(false)
    }

    private fun aplicarBarras(oscuro: Boolean) {
        val estilo = if (oscuro) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = estilo, navigationBarStyle = estilo)
    }
}

@Composable
fun App(almacen: Almacen, alCambiarTema: (Boolean) -> Unit) {
    var arranque by rememberSaveable { mutableStateOf(true) }
    // La portada de Cerca se enciende sola; con un atajo del ícono, o al repetirla, la apertura va encima de lo que haya.
    var tapa by remember { mutableStateOf(co.saerling.rutas.ui.rutas.Atajo.pedido != null) }
    remember { if (arranque && !MovimientoReducido.activo && Aspecto.arranque != AnimArranque.NINGUNA) ArranqueRevelado.valor = 0f; if (arranque) PortadaRutas.sobreLuz = !tapa; Unit }
    val vez = remember { ArranqueRevelado.repetir }
    LaunchedEffect(ArranqueRevelado.repetir) { if (ArranqueRevelado.repetir > vez && !MovimientoReducido.activo && Aspecto.arranque != AnimArranque.NINGUNA) { ArranqueRevelado.valor = 0f; tapa = true; arranque = true } }
    val sistemaOscuro = isSystemInDarkTheme()
    val oscuro = when (almacen.modoTema) { ModoTema.SISTEMA -> sistemaOscuro; ModoTema.CLARO -> false; else -> true }
    val nord = almacen.modoTema == ModoTema.NORD
    val puro = almacen.modoTema != ModoTema.OSCURO && !nord
    SideEffect { TemaActual.oscuro = oscuro; TemaActual.puro = puro; TemaActual.nord = nord }
    // Sobre la luz de la portada, la hora y la batería van en blanco aunque el tema sea claro.
    val barrasClaras = oscuro || PortadaRutas.blanca || (arranque && tapa)
    LaunchedEffect(barrasClaras) { alCambiarTema(barrasClaras) }
    LectorTheme(acento = colorDePaleta(almacen.paleta, oscuro), oscuro = oscuro, puro = puro, nord = nord) {
        @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
        CompositionLocalProvider(
            androidx.compose.material3.LocalRippleConfiguration provides null,
            androidx.compose.foundation.LocalIndication provides SinIndicacion,
        ) {
            Box(Modifier.fillMaxSize().background(LectorColors.Bg)) {
                Box(Modifier.fillMaxSize().graphicsLayer {
                    val alejar = Hojas.presencia
                    if (alejar > 0f) {
                        val e = 1f - co.saerling.rutas.ui.mochy.sheet.BackdropRecede * alejar
                        scaleX = e; scaleY = e
                        shape = androidx.compose.foundation.shape.RoundedCornerShape((28f * alejar).dp)
                        clip = true
                    }
                }) { RutasApp(almacen) }
                co.saerling.rutas.ui.mochy.sheet.PopupSheetBackdrop()
                if (arranque) key(ArranqueRevelado.repetir) { ArranqueOverlay(tapa, repetida = ArranqueRevelado.repetir > vez) { arranque = false; tapa = false } }
                DialogoActualizacion()
            }
        }
    }
}

private val Float.dp get() = androidx.compose.ui.unit.Dp(this)

/** Indicación vacía: los clickable sin indicación propia no pintan nada (ni ripple ni velo). */
private object SinIndicacion : androidx.compose.foundation.IndicationNodeFactory {
    override fun create(interactionSource: androidx.compose.foundation.interaction.InteractionSource): androidx.compose.ui.node.DelegatableNode =
        object : androidx.compose.ui.Modifier.Node() {}
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 0
}
