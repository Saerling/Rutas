package co.saerling.rutas.data

import co.saerling.rutas.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

class ApiError(val codigo: String, mensaje: String) : Exception(mensaje)

/**
 * Si la app está a la vista. Las consultas de las pantallas esperan aquí mientras está en segundo plano o con la
 * pantalla apagada: ningún sondeo gasta datos ni batería sin que lo veas. Los servicios (avisos, guía de viaje)
 * consultan dentro de [EnFondo] y no esperan.
 */
object Visible {
    /** Cuándo dejó de verse la app por última vez. */
    @Volatile var ocultada = 0L
    val en = kotlinx.coroutines.flow.MutableStateFlow(true)
    /** Espera a que la app vuelva a verse: con la app en segundo plano no se consulta nada para la pantalla. */
    suspend fun esperar() { if (!en.value) en.first { it } }
}

/** Marca una consulta hecha a propósito en segundo plano (servicio de avisos). */
object EnFondo : kotlin.coroutines.AbstractCoroutineContextElement(ClaveFondo)
/** Clave aparte: un objeto no puede ser su propia clave (se pasaría a sí mismo sin terminar de crearse). */
object ClaveFondo : kotlin.coroutines.CoroutineContext.Key<EnFondo>

/** Cliente del servidor de Rutas. Las coordenadas salen del teléfono redondeadas a una cuadra (3 decimales). */
object Api {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }
    /** Carpeta de la caché HTTP (la pone [iniciar]); sin ella el cliente funciona igual, solo que sin caché en disco. */
    @Volatile private var carpetaCache: java.io.File? = null
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS)
            .apply { carpetaCache?.let { cache(Cache(it, 10L * 1024 * 1024)) } }
            .build()
    }

    /** Al abrir la app, antes de la primera consulta: caché HTTP de 10 MB en cacheDir/http (respeta lo que diga el servidor). */
    fun iniciar(ctx: android.content.Context) {
        if (carpetaCache == null) carpetaCache = java.io.File(ctx.applicationContext.cacheDir, "http")
    }

    private fun r(n: Double) = String.format(Locale.US, "%.3f", n)
    private fun q(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Solo para las capturas de prueba: devuelve el JSON de cada ruta sin salir a la red. */
    var simulado: ((String) -> String?)? = null

    /**
     * [vigencia]: cuánto sirve una respuesta ya traída. Varias pantallas piden lo mismo (Cerca, Guardados y el detalle
     * piden el mismo paradero; Cerca y Vías, las mismas novedades): dentro de ese plazo no se vuelve a salir a la red.
     */
    private suspend inline fun <reified T> get(ruta: String, vigencia: Long = 0L): T {
        if (kotlin.coroutines.coroutineContext[ClaveFondo] == null && simulado == null) Visible.en.first { it }
        val cuerpo = texto(ruta, vigencia)
        val s = serializer<T>()
        // Las capturas de prueba decodifican en el mismo hilo (Robolectric no espera a otros hilos antes de fotografiar).
        if (simulado != null) return json.decodeFromString(s, cuerpo)
        // Algunas respuestas (planes, rutas con su trazado) pesan cientos de KB: se decodifican fuera del hilo principal.
        return withContext(Dispatchers.Default) { json.decodeFromString(s, cuerpo) }
    }

    private class Guardado(val cuerpo: String, val en: Long)
    /** Últimas respuestas, hasta ~4 MB en total (se mide por la longitud del cuerpo; la menos usada sale primero). */
    private val memoria = object : android.util.LruCache<String, Guardado>(2 * 1024 * 1024) { // en caracteres (2 bytes): ~4 MB
        override fun sizeOf(key: String, value: Guardado) = value.cuerpo.length.coerceAtLeast(1)
    }
    /** Una petición en curso y cuántas pantallas la esperan: si dos piden lo mismo a la vez, viaja una sola. */
    private class EnCurso(val tarea: kotlinx.coroutines.Deferred<String>, var esperando: Int = 0)
    private val enCurso = HashMap<String, EnCurso>()
    private val candado = kotlinx.coroutines.sync.Mutex()
    private val alcance = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    private suspend fun texto(ruta: String, vigencia: Long): String {
        simulado?.invoke(ruta)?.let { return it }
        val viaje = candado.withLock {
            if (vigencia > 0) memoria.get(ruta)?.takeIf { System.currentTimeMillis() - it.en < vigencia }?.let { return it.cuerpo }
            val v = enCurso[ruta] ?: run {
                lateinit var esta: EnCurso
                esta = EnCurso(alcance.async {
                    try {
                        descargar(ruta).also { c -> if (vigencia > 0) candado.withLock { memoria.put(ruta, Guardado(c, System.currentTimeMillis())) } }
                    } finally {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { candado.withLock { if (enCurso[ruta] === esta) enCurso.remove(ruta) } }
                    }
                })
                enCurso[ruta] = esta
                esta
            }
            v.esperando++
            v
        }
        try {
            return viaje.tarea.await()
        } finally {
            // Si ya nadie espera esta respuesta (se cerró la pantalla, se siguió escribiendo), se corta la descarga.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                candado.withLock {
                    viaje.esperando--
                    if (viaje.esperando == 0 && viaje.tarea.isActive) {
                        viaje.tarea.cancel()
                        // Fuera de la lista ya mismo: «Reintentar» no debe engancharse a una descarga cancelada.
                        if (enCurso[ruta] === viaje) enCurso.remove(ruta)
                    }
                }
            }
        }
    }

    /** La llamada se cancela de verdad si nadie la espera (p. ej. al seguir escribiendo en Buscar): no gasta datos. */
    private suspend fun descargar(ruta: String): String = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        val llamada = http.newCall(Request.Builder().url(BuildConfig.API + ruta).header("Accept", "application/json").build())
        cont.invokeOnCancellation { llamada.cancel() }
        llamada.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) { if (cont.isActive) cont.resumeWith(Result.failure(e)) }
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val r = runCatching {
                    response.use { res ->
                        val cuerpo = res.body?.string().orEmpty()
                        if (!res.isSuccessful) {
                            val codigo = Regex("\"code\"\\s*:\\s*\"([^\"]+)\"").find(cuerpo)?.groupValues?.get(1) ?: "http_${res.code}"
                            throw ApiError(codigo, "El servidor respondió ${res.code}")
                        }
                        cuerpo
                    }
                }
                if (cont.isActive) cont.resumeWith(r)
            }
        })
    }

    suspend fun salud(): Health = get("/api/health", 30_000)
    suspend fun modelo(): EstadoModelo = get("/api/model", 60_000)
    suspend fun cerca(lat: Double, lon: Double): Nearby = get("/api/nearby?lat=${r(lat)}&lon=${r(lon)}", 60_000)
    suspend fun buscar(texto: String): SearchResult = get("/api/search?q=${q(texto)}", 5 * 60_000)
    suspend fun paradero(id: String): StopDetail = get("/api/stops/${q(id)}", 8_000)
    suspend fun ruta(id: String): RouteDetail = get("/api/routes/${q(id)}", 60_000)
    /** Las llegadas de hasta 20 paraderos de una vez: Cerca y Guardados hacían una consulta completa por cada uno. */
    suspend fun llegadas(ids: List<String>): Llegadas = get("/api/stops?ids=${q(ids.take(20).joinToString(","))}&lite=1", 8_000)
    /** Solo lo que cambia de una ruta ya abierta: buses, avisos y si hay datos en vivo (sin trazado, paradas ni salidas). */
    suspend fun rutaViva(id: String): RutaViva = get("/api/routes/${q(id)}?live=1", 8_000)
    suspend fun novedades(): Novedades = get("/api/alerts", 60_000)
    /**
     * Segundos que faltan para cada parada del tramo, yendo en ese bus desde (lat, lon), con el modelo de tiempos del
     * servidor. Sin caché: cambia con cada posición. Las paradas van redondeadas a 4 decimales (~10 m).
     */
    suspend fun eta(codigo: String, lat: Double, lon: Double, paradas: List<Pair<Double, Double>>): EtaRes {
        val s = paradas.joinToString(";") { (a, b) -> String.format(Locale.US, "%.4f,%.4f", a, b) }
        return get("/api/eta?route=${q(codigo)}&lat=${r(lat)}&lon=${r(lon)}&stops=${q(s)}")
    }

    suspend fun vehiculos(lat: Double, lon: Double, radio: Int = 1500, rutas: List<String> = emptyList()): Vehiculos =
        get("/api/vehicles?lat=${r(lat)}&lon=${r(lon)}&radius=$radio" + if (rutas.isEmpty()) "" else "&routes=${q(rutas.joinToString(","))}", 8_000)
    suspend fun trafico(): Trafico = get("/api/traffic", 20_000)
    suspend fun noticias(): Noticias = get("/api/news", 5 * 60_000)
    suspend fun incidentes(): Incidentes = get("/api/incidents", 5 * 60_000)
    /** Plantilla de los mosaicos de flujo de TomTom (pasan por el servidor para no poner la clave en la app). */
    fun mosaicosTrafico(oscuro: Boolean) = BuildConfig.API + "/api/tiles?z={z}&x={x}&y={y}" + if (oscuro) "&dark=1" else ""
    suspend fun lugares(texto: String, lat: Double?, lon: Double?): List<Place> =
        get("/api/places?q=${q(texto)}" + if (lat != null && lon != null) "&lat=${r(lat)}&lon=${r(lon)}" else "")

    /** La hora de un plan, redondeada al minuto: el mismo viaje pedido dos veces en el mismo minuto es la misma URL. */
    private fun alMinuto(iso: String): String = runCatching {
        java.time.OffsetDateTime.parse(iso).truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US))
    }.getOrDefault(iso)

    suspend fun plan(
        desde: Pair<Double, Double>, hasta: Pair<Double, Double>, horaIso: String? = null,
        llegarA: Boolean = false, accesible: Boolean = false, menosTransbordos: Boolean = false, cursor: String? = null,
    ): PlanResult {
        val p = buildString {
            append("/api/plan?fromLat=${r(desde.first)}&fromLon=${r(desde.second)}&toLat=${r(hasta.first)}&toLon=${r(hasta.second)}")
            if (horaIso != null) append("&time=${q(alMinuto(horaIso))}")
            if (llegarA) append("&arriveBy=1")
            if (accesible) append("&wheelchair=1")
            if (menosTransbordos) append("&maxTransfers=1")
            if (cursor != null) append("&cursor=${q(cursor)}")
        }
        return get(p)
    }
}
