package co.saerling.rutas.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import co.saerling.rutas.MainActivity
import co.saerling.rutas.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * En qué bus vas, sin decírselo. Cuando te mueves a ritmo de vehículo, compara tu GPS con los buses en vivo que van
 * cerca: dónde debería estar cada uno ahora (su último reporte más lo que avanzó a su velocidad medida, o al ritmo que
 * el modelo de tiempos espera en ese tramo) y hacia dónde va. El bus en el que vas te acompaña reporte tras reporte;
 * los demás de la misma vía se adelantan o se quedan. Si uno es claro, te lo dice; si hay varios parecidos (una
 * troncal con muchas rutas), te pregunta cuál, con esas opciones.
 */
object Abordaje {
    enum class Estado { QUIETO, MIRANDO, PREGUNTA, SEGURO }
    class Candidato(val bus: Bus, val distancia: Double, val rondas: Int, val prob: Double)

    var estado by mutableStateOf(Estado.QUIETO); private set
    var candidatos by mutableStateOf<List<Candidato>>(emptyList()); private set
    var activo by mutableStateOf(true); private set

    private class Muestra(val t: Long, val lat: Double, val lon: Double, val v: Float)
    private class Pista(var media: Double, var rondas: Int, var bus: Bus, var visto: Long)

    private val muestras = ArrayDeque<Muestra>()
    private val pistas = HashMap<String, Pista>()
    private var ultimaConsulta = 0L
    private var callarHasta = 0L
    private var quietoDesde = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** La consulta en curso: una nueva cancela la anterior (no se acumulan si la red va lenta). */
    private var consulta: Job? = null

    fun iniciar(c: Context) {
        activo = c.getSharedPreferences("abordaje", Context.MODE_PRIVATE).getBoolean("activo", true)
    }

    fun activar(c: Context, si: Boolean) {
        activo = si
        c.getSharedPreferences("abordaje", Context.MODE_PRIVATE).edit().putBoolean("activo", si).apply()
        if (si) Movimiento.registrar(c) else { Movimiento.quitar(c); olvidar() }
    }

    /** «No voy en bus» o «no es ninguno»: no vuelve a preguntar en 10 minutos. */
    fun descartar() { callarHasta = System.currentTimeMillis() + 10 * 60_000; olvidar() }

    /** Ya eligió o empezó un viaje: se deja de mirar hasta que se baje. */
    fun listo() { callarHasta = System.currentTimeMillis() + 3 * 60_000; olvidar() }

    private fun olvidar() { consulta?.cancel(); consulta = null; pistas.clear(); candidatos = emptyList(); estado = Estado.QUIETO }

    /** Cada posición nueva del GPS (con la app abierta o durante un viaje guiado). */
    fun muestra(loc: Location) {
        if (!activo) return
        val ahora = System.currentTimeMillis()
        // La app estuvo guardada un rato: lo que creía saber del bus ya no vale.
        if (muestras.isNotEmpty() && ahora - muestras.last().t > 180_000 && Visible.ocultada > muestras.last().t) { muestras.clear(); quietoDesde = 0L; if (estado != Estado.QUIETO) olvidar() }
        muestras.addLast(Muestra(ahora, loc.latitude, loc.longitude, if (loc.hasSpeed()) loc.speed else -1f))
        while (muestras.isNotEmpty() && ahora - muestras.first().t > 120_000) muestras.removeFirst()
        // Con un viaje guiado (incluso tras «Llegaste», hasta tocar «Listo») la tarjeta no se muestra: no se consulta.
        if (ahora < callarHasta || GuiaViaje.viaje != null) return
        if (!enVehiculo(ahora)) {
            if (quietoDesde == 0L) quietoDesde = ahora
            // Quieto o a pie un rato: ya se bajó (o nunca se subió).
            if (ahora - quietoDesde > 150_000 && estado != Estado.QUIETO) olvidar()
            return
        }
        quietoDesde = 0L
        if (estado == Estado.QUIETO) estado = Estado.MIRANDO
        // Solo con la app a la vista: en segundo plano la consulta quedaría esperando en Api (no es EnFondo) y se
        // acumularían; la tarjeta que pregunta en qué bus vas solo existe en pantalla.
        if (!Visible.en.value) return
        if (ahora - ultimaConsulta >= CADA_MS) {
            ultimaConsulta = ahora
            consulta?.cancel()
            consulta = scope.launch { consultar(loc.latitude, loc.longitude, ahora) }
        }
    }

    /** A ritmo de vehículo: más de ~13 km/h sostenidos en los últimos 40 s (a pie nadie va así). */
    private fun enVehiculo(ahora: Long): Boolean {
        val ventana = muestras.filter { ahora - it.t <= 40_000 }
        if (ventana.size < 2) return (muestras.lastOrNull()?.v ?: 0f) > 4.5f
        val a = ventana.first(); val b = ventana.last()
        val seg = (b.t - a.t) / 1000.0
        val medida = ventana.mapNotNull { it.v.takeIf { v -> v >= 0 } }.maxOrNull() ?: 0f
        return (seg >= 10 && metros(a.lat, a.lon, b.lat, b.lon) / seg > 3.6) || medida > 5f
    }

    /** Hacia dónde vas (grados), si te moviste lo suficiente para saberlo. */
    private fun miRumbo(): Double? {
        val a = muestras.firstOrNull { System.currentTimeMillis() - it.t <= 45_000 } ?: return null
        val b = muestras.last()
        if (metros(a.lat, a.lon, b.lat, b.lon) < 60) return null
        return (Math.toDegrees(atan2((b.lon - a.lon) * cos(Math.toRadians(a.lat)), b.lat - a.lat)) + 360) % 360
    }

    private suspend fun consultar(lat: Double, lon: Double, ahora: Long) {
        val r = runCatching { Api.vehiculos(lat, lon, 450) }.getOrNull() ?: return
        if (!r.feed.live) return // sin GPS de TransMilenio no hay con qué comparar
        val rumbo = miRumbo()
        val vistos = HashSet<String>()
        for (b in r.buses) {
            val rep = b.reportedAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: continue
            if (ahora - rep > 150_000) continue
            val (pl, po) = dondeVa(b, rep, ahora)
            var d = metros(lat, lon, pl, po)
            if (rumbo != null && b.bearing != null && difAngulo(rumbo, b.bearing) > 60) d += 160.0
            if (d > 400) continue
            vistos += b.id
            val p = pistas[b.id]
            if (p == null) pistas[b.id] = Pista(d, 1, b, ahora)
            else { p.media = 0.55 * p.media + 0.45 * d; p.rondas++; p.bus = b; p.visto = ahora }
        }
        // El que no apareció cerca esta vez se aleja: pierde.
        pistas.values.filter { it.bus.id !in vistos }.forEach { it.media += 70.0 }
        pistas.values.removeAll { it.media > 250 || ahora - it.visto > 90_000 }
        decidir()
    }

    /**
     * Dónde debería estar el bus ahora: su reporte más lo que avanzó a su velocidad medida o, si no la hay, al ritmo
     * que el modelo de tiempos espera en ese tramo (expectedKmh). Hasta 90 s; más allá ya no se adivina.
     */
    private fun dondeVa(b: Bus, rep: Long, ahora: Long): Pair<Double, Double> {
        val kmh = b.kmh?.takeIf { it > 1 } ?: b.expectedKmh ?: return b.lat to b.lon
        // Con su camino por las calles: avanza por ahí lo que lleva desde el reporte (mucho mejor que en línea recta).
        b.camino?.filter { it.size >= 2 }?.takeIf { it.size >= 2 }?.let { c ->
            val l = co.saerling.rutas.ui.rutas.Linea(c.map { doubleArrayOf(it[0], it[1]) })
            val (rec, _) = l.proyectar(doubleArrayOf(b.lon, b.lat)) ?: return@let
            val (p, _) = l.puntoEn(rec + kmh / 3.6 * ((ahora - rep).coerceIn(0, 120_000) / 1000.0))
            return p[1] to p[0]
        }
        val rumbo = b.bearing ?: return b.lat to b.lon
        val m = kmh / 3.6 * ((ahora - rep).coerceIn(0, 90_000) / 1000.0)
        val r = Math.toRadians(rumbo)
        return (b.lat + m * cos(r) / 111_320) to (b.lon + m * sin(r) / (111_320 * cos(Math.toRadians(b.lat))))
    }

    private fun decidir() {
        // Probabilidad entre los posibles y «ninguno» (un bus a 90 m de media ya no es el tuyo).
        val posibles = pistas.values.filter { it.media < 90 && it.rondas >= 2 }.sortedBy { it.media }
        if (posibles.isEmpty()) { candidatos = emptyList(); if (estado != Estado.QUIETO) estado = Estado.MIRANDO; return }
        val pesos = posibles.map { exp(-it.media / ESCALA_M) * (1 - exp(-it.rondas / 2.0)) }
        val total = pesos.sum() + exp(-90.0 / ESCALA_M)
        candidatos = posibles.mapIndexed { i, p -> Candidato(p.bus, p.media, p.rondas, pesos[i] / total) }.take(4)
        val mejor = candidatos.first()
        // Seguro: va pegado al bus varias rondas y ninguno otro se le parece. Si varios se parecen, pregunta.
        estado = if (mejor.rondas >= 3 && mejor.distancia < 45 && mejor.prob >= 0.72) Estado.SEGURO else Estado.PREGUNTA
    }

    private fun difAngulo(a: Double, b: Double) = abs(((a - b + 540) % 360) - 180)
    private fun metros(la1: Double, lo1: Double, la2: Double, lo2: Double) =
        hypot((la1 - la2) * 111_320, (lo1 - lo2) * 111_320 * cos(Math.toRadians(4.65)))

    private const val CADA_MS = 20_000L
    private const val ESCALA_M = 22.0
}

/**
 * Aviso de «te subiste a un vehículo» con la detección de actividad del teléfono (gasta casi nada de batería y
 * funciona con la app cerrada). Cuando llega, una notificación ofrece abrir la app para saber en qué bus vas.
 */
object Movimiento {
    private const val ACCION = "co.saerling.rutas.MOVIMIENTO"

    fun permiso(c: Context) = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    private fun pendiente(c: Context) = PendingIntent.getBroadcast(
        c, 7, Intent(c, ReceptorMovimiento::class.java).setAction(ACCION),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    )

    @SuppressLint("MissingPermission")
    fun registrar(c: Context) {
        if (!permiso(c)) return
        runCatching {
            val tr = listOf(
                com.google.android.gms.location.ActivityTransition.Builder()
                    .setActivityType(com.google.android.gms.location.DetectedActivity.IN_VEHICLE)
                    .setActivityTransition(com.google.android.gms.location.ActivityTransition.ACTIVITY_TRANSITION_ENTER).build(),
            )
            com.google.android.gms.location.ActivityRecognition.getClient(c)
                .requestActivityTransitionUpdates(com.google.android.gms.location.ActivityTransitionRequest(tr), pendiente(c))
        }
    }

    @SuppressLint("MissingPermission")
    fun quitar(c: Context) {
        if (!permiso(c)) return
        runCatching { com.google.android.gms.location.ActivityRecognition.getClient(c).removeActivityTransitionUpdates(pendiente(c)) }
    }
}

class ReceptorMovimiento : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val r = com.google.android.gms.location.ActivityTransitionResult.extractResult(i) ?: return
        val subio = r.transitionEvents.any { it.activityType == com.google.android.gms.location.DetectedActivity.IN_VEHICLE }
        if (!subio || GuiaViaje.viaje != null) return
        if (!c.getSharedPreferences("abordaje", Context.MODE_PRIVATE).getBoolean("activo", true)) return
        GuiaServicio.crearCanales(c)
        val abrir = PendingIntent.getActivity(
            c, 8, Intent(c, MainActivity::class.java).putExtra("atajo", "abordaje").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(c, GuiaServicio.CANAL_RECORDATORIOS).setSmallIcon(R.drawable.ic_noti)
            .setContentTitle("¿Te subiste a un bus?").setContentText("Abre Rutas y te digo en cuál vas y dónde bajarte.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(abrir).setAutoCancel(true).setTimeoutAfter(10 * 60_000).setCategory(NotificationCompat.CATEGORY_RECOMMENDATION).build()
        runCatching { c.getSystemService(NotificationManager::class.java).notify(4301, n) }
    }
}
