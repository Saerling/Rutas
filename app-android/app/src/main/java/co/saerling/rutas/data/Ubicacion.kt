package co.saerling.rutas.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Ubicación con la app abierta; no se guarda. Usa el proveedor combinado de Google (gasta mucho menos que pedir GPS y
 * red por separado) y, si el teléfono no tiene servicios de Google, el LocationManager de Android.
 *
 * Dos modos: equilibrado (cada ~12 s o 25 m, por defecto) y alta precisión (cada ~4 s), solo cuando hace falta: la
 * guía de viaje (que tiene su propio servicio) o [Abordaje] mientras mira en qué bus vas.
 */
object Ubicacion {
    var actual by mutableStateOf<Pair<Double, Double>?>(null); private set
    var permiso by mutableStateOf(false); private set

    fun enBogota(lat: Double, lon: Double) = lat in 4.4..4.85 && lon in -74.3..-73.95
    val BOGOTA = 4.6486 to -74.0628

    fun tienePermiso(c: Context) = ContextCompat.checkSelfPermission(c, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(c, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private var app: Context? = null
    /** Escucha registrada (una de las dos, según haya o no servicios de Google) y el modo con que se registró. */
    private var fusionado: FusedLocationProviderClient? = null
    private var llamada: LocationCallback? = null
    private var escucha: LocationListener? = null
    private var altaRegistrada = false
    /** Alta precisión pedida desde fuera ([modo]) o por [Abordaje]. */
    private var altaPedida = false
    private var altaAbordaje = false
    /** Precisión y hora (reloj de arranque) de la última posición aceptada. */
    private var ultimaPrecision = Float.MAX_VALUE
    private var ultimaEn = 0L

    /** El servicio de viaje guiado también actualiza la ubicación (con la pantalla apagada). */
    fun poner(p: Pair<Double, Double>) { actual = p }

    /**
     * Filtra y aplica una posición nueva (de esta escucha o del servicio de la guía). Descarta las imprecisas
     * (más de 60 m) si hubo una mejor hace menos de 10 s. Devuelve si se aceptó.
     */
    internal fun recibir(loc: Location): Boolean {
        val ahora = SystemClock.elapsedRealtime()
        val precision = if (loc.hasAccuracy()) loc.accuracy else 100f
        if (precision > 60f && ahora - ultimaEn < 10_000 && ultimaPrecision < precision) return false
        ultimaPrecision = precision; ultimaEn = ahora
        actual = loc.latitude to loc.longitude
        Abordaje.muestra(loc)
        return true
    }

    /** Hay algún proveedor de ubicación encendido (GPS o red). */
    fun gpsEncendido(c: Context): Boolean {
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).any { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
    }

    /** La guía de viaje tiene su propio servicio, que ya alimenta [recibir]: no hace falta una segunda escucha. */
    private fun guiaAlimenta() = GuiaViaje.viaje != null && GuiaViaje.guia !is Guia.Llegaste

    private fun quiereAlta() = altaPedida || altaAbordaje

    /** Cambia entre alta precisión (true) y el modo equilibrado (false). Si ya está escuchando, se vuelve a registrar. */
    fun modo(c: Context, alta: Boolean) {
        app = c.applicationContext
        if (altaPedida == alta) return
        altaPedida = alta
        reprogramar(c)
    }

    /** [Abordaje] pide alta precisión mientras cree que vas en un vehículo (se revisa con cada posición). */
    internal fun abordaje(alta: Boolean) {
        if (altaAbordaje == alta) return
        altaAbordaje = alta
        app?.let { reprogramar(it) }
    }

    private fun reprogramar(c: Context) {
        if (!escuchando() || altaRegistrada == quiereAlta()) return
        parar(c)
        empezar(c)
    }

    private fun escuchando() = llamada != null || escucha != null

    /** Empieza a seguir la ubicación. Llamar de nuevo no duplica nada; con una guía en curso no abre otra escucha. */
    @SuppressLint("MissingPermission")
    fun empezar(c: Context) {
        permiso = tienePermiso(c)
        val ctx = c.applicationContext
        app = ctx
        if (!permiso || escuchando()) return
        if (actual == null) {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val mejor = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
            mejor?.let { actual = it.latitude to it.longitude }
        }
        if (guiaAlimenta()) return
        val alta = quiereAlta()
        if (hayServiciosGoogle(ctx)) {
            val cliente = fusionado ?: LocationServices.getFusedLocationProviderClient(ctx).also { fusionado = it }
            val cb = object : LocationCallback() {
                override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { alLlegar(it) } }
            }
            val ok = runCatching {
                cliente.requestLocationUpdates(peticion(alta), cb, Looper.getMainLooper())
                if (actual == null) cliente.lastLocation.addOnSuccessListener { l: Location? -> if (l != null && actual == null) actual = l.latitude to l.longitude }
                true
            }.getOrDefault(false)
            if (ok) { llamada = cb; altaRegistrada = alta; return }
        }
        // Sin servicios de Google (o si fallaron): la red (y el GPS en alta precisión) con el LocationManager.
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val l = LocationListener { loc: Location -> alLlegar(loc) }
        val cada = if (alta) 4_000L else 12_000L
        val metros = if (alta) 10f else 25f
        val proveedores = if (alta) listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER) else listOf(LocationManager.NETWORK_PROVIDER)
        var alguno = false
        for (p in proveedores) {
            if (runCatching { lm.isProviderEnabled(p) }.getOrDefault(false)) alguno = runCatching { lm.requestLocationUpdates(p, cada, metros, l, Looper.getMainLooper()); true }.getOrDefault(false) || alguno
        }
        // En equilibrado sin red disponible, el GPS (no hay otra forma de saber dónde estás).
        if (!alguno && runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false))
            alguno = runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, cada, metros, l, Looper.getMainLooper()); true }.getOrDefault(false)
        // Si no había proveedor encendido no se marca como escuchando: al volver con el GPS prendido se intenta otra vez.
        if (alguno) { escucha = l; altaRegistrada = alta }
    }

    private fun alLlegar(loc: Location) {
        recibir(loc)
        abordaje(Abordaje.estado != Abordaje.Estado.QUIETO)
    }

    fun parar(c: Context) {
        llamada?.let { cb -> runCatching { (fusionado ?: LocationServices.getFusedLocationProviderClient(c.applicationContext)).removeLocationUpdates(cb) } }
        llamada = null
        escucha?.let { l -> runCatching { (c.getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(l) } }
        escucha = null
    }

    /** Petición al proveedor combinado: equilibrada (~12 s / 25 m) o de alta precisión (~4 s). */
    internal fun peticion(alta: Boolean): LocationRequest =
        if (alta) LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 4_000L).setMinUpdateIntervalMillis(2_000L).setMinUpdateDistanceMeters(5f).build()
        else LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 12_000L).setMinUpdateIntervalMillis(6_000L).setMinUpdateDistanceMeters(25f).build()

    internal fun hayServiciosGoogle(c: Context) =
        runCatching { GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(c) == ConnectionResult.SUCCESS }.getOrDefault(false)

    fun metros(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val r = FloatArray(1)
        Location.distanceBetween(a.first, a.second, b.first, b.second, r)
        return r[0].toDouble()
    }
}
