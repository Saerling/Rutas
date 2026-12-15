package co.saerling.rutas.data

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import co.saerling.rutas.MainActivity
import co.saerling.rutas.R
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Dónde vas dentro de un viaje guiado. */
sealed interface Guia {
    data object Esperando : Guia
    /**
     * A pie. [metros] es lo que falta hasta el final del tramo; [paso] es el giro que viene (índice en [pasosLimpios],
     * -1 si ya no hay más giros) y [metrosPaso] cuánto falta para hacerlo; [progreso] va de 0 a 1.
     */
    data class Caminando(val tramo: Int, val metros: Int, val paso: Int = -1, val metrosPaso: Int = 0, val progreso: Float = 0f) : Guia
    /** En la parada o estación donde tomas el bus, esperándolo. */
    data class EnParada(val tramo: Int) : Guia
    /**
     * En el bus. [ultima] es la última parada por la que pasaste (índice en [Leg.paradas]) y [enParada] si estás detenido en
     * ella; [faltan] cuenta las paradas que quedan hasta la tuya (incluida).
     */
    data class EnBus(val tramo: Int, val ultima: Int, val total: Int, val enParada: Boolean, val faltan: Int, val bajarYa: Boolean) : Guia
    data object Llegaste : Guia
}

/** Tramo en el que vas, sea a pie, esperando o en el bus. */
val Guia.tramoActual: Int? get() = when (this) {
    is Guia.Caminando -> tramo
    is Guia.EnParada -> tramo
    is Guia.EnBus -> tramo
    else -> null
}

/** Todas las paradas de un tramo en bus: donde lo tomas, las intermedias y donde te bajas. */
fun Leg.paradas(): List<LegStop> = listOf(from) + stops + to

/** Lo que hay que avisar con vibración y notificación al cambiar de paso. */
enum class AvisoGuia { NINGUNO, TOMA_EL_BUS, PREPARATE, BAJATE, BAJA_AQUI }

/**
 * Viaje guiado como en Moovit: paso a paso, parada a parada y estación a estación. Sigue funcionando con la pantalla
 * apagada (servicio en primer plano con notificación), avanza solo hacia adelante (el GPS que salta no te devuelve) y
 * vibra cuando te toca tomar el bus, prepararte y bajarte.
 */
object GuiaViaje {
    var viaje by mutableStateOf<Itinerary?>(null); private set
    var guia by mutableStateOf<Guia>(Guia.Esperando); private set
    private var tramo = 0
    /** Última parada alcanzada en el tramo en bus actual y último punto del trazado alcanzado a pie. */
    private var ultima = 0
    private var cursor = 0
    private val avisados = mutableSetOf<String>()
    private var largos: Pair<Int, DoubleArray>? = null
    /** Nombre de la parada donde te bajaste del último bus (para el aviso «Bájate aquí»). */
    internal var paradaBajada: String? = null; private set

    /**
     * Tiempos en vivo del tramo en bus (del modelo del servidor): hora estimada (epoch ms) de cada parada de
     * [Leg.paradas], null las pasadas. [etaEn] es cuándo se pidió; vale 2 minutos (luego se estima con el avance).
     */
    /** Hora real (epoch ms) en que pasaste cada parada («tramo|parada») y en que empezaste cada tramo. */
    val pasadas = androidx.compose.runtime.mutableStateMapOf<String, Long>()
    val inicios = androidx.compose.runtime.mutableStateMapOf<Int, Long>()
    /** Hora real en que empezaste el tramo [t] de este viaje (null si aún no llegas a él). */
    fun inicioDe(it: Itinerary, t: Int): Long? = if (viaje?.id == it.id) inicios[t] else null

    var etaTramo by mutableStateOf(-1); private set
    var etaParadas by mutableStateOf<List<Long?>>(emptyList()); private set
    var etaModelo by mutableStateOf(false); private set
    internal var etaEn = 0L; private set
    internal var etaUltima = -1; private set

    internal fun ponerEta(t: Int, ultima: Int, horas: List<Long?>, modelo: Boolean) {
        etaTramo = t; etaUltima = ultima; etaParadas = horas; etaModelo = modelo; etaEn = System.currentTimeMillis()
    }

    private fun msDe(iso: String?): Long? = iso?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

    /** Horas del plan por parada del último tramo pedido (se calculan una vez por tramo). */
    private var planCache: Pair<Leg, List<Long?>>? = null

    /**
     * Hora del plan para la parada k del tramo t. Muchos tramos (alimentadores, zonales) no traen la hora de cada
     * parada intermedia: se reparte el tiempo del tramo entre sus paradas según la distancia recorrida.
     */
    fun horaPlan(it: Itinerary, t: Int, k: Int): Long? {
        val l = it.legs.getOrNull(t) ?: return null
        planCache?.let { (leg, horas) -> if (leg === l) return horas.getOrNull(k) }
        val ps = l.paradas()
        val ini = msDe(ps.first().at) ?: msDe(l.start)
        val fin = msDe(ps.last().at) ?: msDe(l.end)
        val acum = DoubleArray(ps.size)
        for (i in 1 until ps.size) acum[i] = acum[i - 1] + d(ps[i - 1], ps[i])
        // Horas conocidas (las que trae el plan, más la salida y la llegada del tramo); las demás se interpolan entre
        // la conocida anterior y la siguiente según la distancia, así nunca quedan desordenadas.
        val conocidas = ps.mapIndexed { i, s -> msDe(s.at) ?: when (i) { 0 -> ini; ps.lastIndex -> fin; else -> null } }
        val horas = conocidas.mapIndexed { i, h ->
            h ?: run {
                val a = (i - 1 downTo 0).firstOrNull { j -> conocidas[j] != null } ?: return@run null
                val b = (i + 1 until ps.size).firstOrNull { j -> conocidas[j] != null } ?: return@run null
                val ha = conocidas[a]!!; val hb = conocidas[b]!!
                val tramoM = acum[b] - acum[a]
                val fr = if (tramoM > 0) (acum[i] - acum[a]) / tramoM else (i - a).toDouble() / (b - a)
                ha + ((hb - ha) * fr).toLong()
            }
        }
        planCache = l to horas
        return horas.getOrNull(k)
    }

    /**
     * Hora estimada de llegada a la parada k del tramo t, recalculada con tu avance: primero la del modelo (si es de
     * hace menos de 2 min); si no, la del plan corrida por el atraso o adelanto que llevas (donde vas ahora contra la
     * hora del plan para ese punto). Sin guía en ese tramo, la del plan.
     */
    fun horaParada(it: Itinerary, t: Int, k: Int, ahora: Long = System.currentTimeMillis()): Long? {
        val plan = horaPlan(it, t, k)
        val g = guia
        // Esperando el bus: si ya pasó su hora del plan, todo el tramo se corre (sale ahora, como mínimo).
        if (viaje?.id == it.id && g is Guia.EnParada && g.tramo == t) {
            val p0 = horaPlan(it, t, 0) ?: return plan
            return plan?.let { p -> maxOf(p, ahora + (p - p0)) }
        }
        if (viaje?.id == it.id && g.tramoActual.let { a -> a != null && t < a } || (g is Guia.Llegaste && viaje?.id == it.id)) {
            // Tramo ya hecho: las horas reales registradas; si alguna falta, nunca una hora que aún no llega.
            return pasadas["$t|$k"] ?: plan?.let { p -> minOf(p, ahora) }
        }
        if (viaje?.id != it.id || g !is Guia.EnBus || g.tramo != t) return plan
        val pasada = k <= g.ultima && !(k == g.ultima && g.enParada)
        if (pasada) pasadas["$t|$k"]?.let { real -> return real }
        val aqui = horaPlan(it, t, g.ultima) ?: return plan
        val sig = horaPlan(it, t, g.ultima + 1)
        // Entre dos paradas: qué tan cerca vas de la siguiente según tu GPS (no la mitad fija).
        val ps = it.legs[t].paradas()
        val yo = Ubicacion.actual
        val f = if (yo != null && g.ultima + 1 < ps.size) {
            val a = d(yo, ps[g.ultima]); val b = d(yo, ps[g.ultima + 1])
            if (a + b > 0) (a / (a + b)).coerceIn(0.0, 1.0) else 0.5
        } else 0.5
        val planAqui = if (g.enParada || sig == null) aqui else aqui + ((sig - aqui) * f).toLong()
        // Paradas ya pasadas: la hora real en que pasaste; si no se registró (empezaste la guía ya en el bus), la del
        // plan corrida por tu adelanto o atraso, y nunca después de ahora.
        if (pasada) return plan?.let { p -> minOf(ahora, p + (ahora - planAqui)) }
        val corrida = plan?.let { p -> maxOf(ahora, p + (ahora - planAqui)) }
        if (etaTramo == t && ahora - etaEn < 120_000) {
            etaParadas.getOrNull(k)?.let { h -> return maxOf(h, ahora) }
            // Sin dato del modelo para esta parada (el GPS cayó justo en ella): nunca después de la siguiente con dato.
            val despues = (k + 1 until etaParadas.size).firstNotNullOfOrNull { j -> etaParadas[j] }
            if (corrida != null && despues != null) return maxOf(ahora, minOf(corrida, despues))
        }
        return corrida
    }

    /** Corrimiento (ms) de la hora de bajada del último tramo en bus: se sigue aplicando a pie o esperando el siguiente. */
    private var corrimientoGuardado = 0L
    private var tramoCorrimiento = -1
    private var viajeCorrimiento: String? = null

    /**
     * Hora estimada de llegada al destino: el corrimiento de la hora de bajada se pasa al resto del viaje. Si después
     * viene otro bus, solo cuenta lo que se coma el margen hasta su salida (llegar antes no lo hace salir antes).
     */
    fun llegadaEstimada(it: Itinerary, ahora: Long = System.currentTimeMillis()): Long? {
        val fin = msDe(it.end) ?: return null
        val g = guia
        if (viaje?.id != it.id) return fin
        val t: Int
        val plan: Long
        val corrimiento: Long
        if (g is Guia.EnBus) {
            t = g.tramo
            val ultimaK = it.legs[t].paradas().lastIndex
            plan = horaPlan(it, t, ultimaK) ?: return fin
            val estimada = horaParada(it, t, ultimaK, ahora) ?: return fin
            corrimiento = estimada - plan
            corrimientoGuardado = corrimiento; tramoCorrimiento = t; viajeCorrimiento = it.id
        } else {
            // Ya abajo del bus: el atraso o adelanto con que te bajaste sigue contando para el resto del viaje.
            val actual = g.tramoActual ?: return fin
            if (viajeCorrimiento != it.id || tramoCorrimiento < 0 || actual <= tramoCorrimiento) return fin
            t = tramoCorrimiento
            plan = horaPlan(it, t, it.legs[t].paradas().lastIndex) ?: return fin
            corrimiento = corrimientoGuardado
        }
        val siguiente = (t + 1 until it.legs.size).firstOrNull { i -> it.legs[i].mode == "transit" } ?: return maxOf(ahora, fin + corrimiento)
        val caminar = (t + 1 until siguiente).sumOf { i -> it.legs[i].minutes.toLong() } * 60_000
        val sale = msDe(it.legs[siguiente].start) ?: return maxOf(ahora, fin + corrimiento)
        val margen = sale - (plan + caminar)
        return fin + maxOf(0L, corrimiento - maxOf(0L, margen))
    }

    fun empezar(c: Context, it: Itinerary) {
        viaje = it; tramo = 0; ultima = 0; cursor = 0; largos = null; avisados.clear(); paradaBajada = null; guia = Guia.Esperando
        etaTramo = -1; etaParadas = emptyList(); pasadas.clear(); inicios.clear(); inicios[0] = System.currentTimeMillis()
        // El servicio de la guía sigue la ubicación (en alta precisión): la escucha de la app abierta sobra.
        Ubicacion.parar(c)
        ContextCompat.startForegroundService(c, Intent(c, GuiaServicio::class.java))
        Ubicacion.actual?.let { yo -> actualizar(yo) }
    }

    /** Termina el viaje y limpia todo (también tras «Llegaste», con el botón «Listo»). */
    fun terminar(c: Context) {
        viaje = null; guia = Guia.Esperando; paradaBajada = null; etaTramo = -1; etaParadas = emptyList(); pasadas.clear(); inicios.clear()
        c.stopService(Intent(c, GuiaServicio::class.java))
        if (Visible.en.value) Ubicacion.empezar(c)
    }

    /**
     * Llegaste: se apagan el servicio y su GPS, pero se conservan [viaje] y [guia] = [Guia.Llegaste] para que la
     * pantalla lo muestre hasta que toques «Listo» ([terminar]).
     */
    internal fun llegar(c: Context) {
        guia = Guia.Llegaste
        c.stopService(Intent(c, GuiaServicio::class.java))
        if (Visible.en.value) Ubicacion.empezar(c)
    }

    fun guiando(it: Itinerary) = viaje?.id == it.id

    private fun d(a: Pair<Double, Double>, s: LegStop) = Ubicacion.metros(a, s.lat to s.lon)
    private fun d(a: LegStop, b: LegStop) = Ubicacion.metros(a.lat to a.lon, b.lat to b.lon)

    /** Calcula la guía con una nueva posición y dice qué avisar. */
    internal fun actualizar(yo: Pair<Double, Double>): AvisoGuia {
        val it = viaje ?: return AvisoGuia.NINGUNO
        if (guia is Guia.Llegaste) return AvisoGuia.NINGUNO
        val ultimo = it.legs.last()
        if (d(yo, ultimo.to) < 120 && (ultimo.mode != "transit" || ultimo.paradas().size <= 2 || ultima >= ultimo.paradas().lastIndex - 1)) { guia = Guia.Llegaste; return AvisoGuia.NINGUNO }
        // Solo hacia adelante: pasas al siguiente tramo al llegar al final del actual (o si ya estás más cerca del siguiente).
        val antes = tramo
        while (tramo < it.legs.lastIndex) {
            val l = it.legs[tramo]
            val sig = it.legs[tramo + 1]
            val alFinal = d(yo, l.to)
            // En bus solo se pasa al siguiente tramo al llegar a la parada de bajada (antes, con un transbordo corto,
            // decía «bájate aquí» hasta 400 m antes).
            if (alFinal < 80 || (l.mode != "transit" && d(yo, sig.to) < alFinal && alFinal < 400)) {
                // Al bajarte, la parada de bajada queda con la hora real en que llegaste.
                // Solo si ya te veníamos siguiendo (no al empezar la guía a mitad del viaje ni tras un corte largo).
                val siguiendo = guia !is Guia.Esperando
                if (siguiendo && l.mode == "transit") pasadas.getOrPut("$tramo|${l.paradas().lastIndex}") { System.currentTimeMillis() }
                tramo++; ultima = 0; cursor = 0
                if (siguiendo && it.legs[tramo].mode != "transit") inicios.getOrPut(tramo) { System.currentTimeMillis() }
            } else break
        }
        val l = it.legs[tramo]
        var aviso = if (tramo != antes && it.legs[antes].mode == "transit" && avisados.add("aqui$antes")) AvisoGuia.BAJA_AQUI else AvisoGuia.NINGUNO
        if (aviso == AvisoGuia.BAJA_AQUI) paradaBajada = it.legs[antes].to.name
        if (l.mode != "transit") { guia = caminando(l, yo); return aviso }

        val ps = l.paradas()
        // La parada más cercana desde la última alcanzada (nunca hacia atrás, y a lo sumo 3 más adelante: en una ruta
        // que vuelve sobre sí misma una parada lejana del recorrido puede quedar cerca en línea recta).
        val n = (ultima..minOf(ultima + 3, ps.lastIndex)).minByOrNull { k -> d(yo, ps[k]) } ?: ultima
        val enParada = d(yo, ps[n]) < 70
        val ultimaAntes = ultima
        ultima = maxOf(ultima, when {
            enParada -> n
            n < ps.lastIndex && d(yo, ps[n + 1]) < d(ps[n], ps[n + 1]) -> n
            else -> n - 1
        }.coerceAtLeast(0))
        val total = ps.lastIndex
        val faltan = (total - ultima).coerceAtLeast(0)
        if (ultima == 0 && (enParada || d(yo, ps[0]) < 120)) {
            guia = Guia.EnParada(tramo)
            if (aviso == AvisoGuia.NINGUNO && avisados.add("toma$tramo")) aviso = AvisoGuia.TOMA_EL_BUS
            return aviso
        }
        val bajar = faltan <= 1
        // Horas reales: la de subida (cuando el bus arranca contigo) y la de cada parada que vas pasando.
        // Solo si ya te veníamos siguiendo en este tramo: si empezaste la guía ya dentro del bus, esas horas no se saben.
        val ahora = System.currentTimeMillis()
        val previa = guia
        val seguia = (previa is Guia.EnBus && previa.tramo == tramo) || (previa is Guia.EnParada && previa.tramo == tramo)
        if (seguia) {
            if (previa is Guia.EnParada) { pasadas.getOrPut("$tramo|0") { ahora }; inicios.getOrPut(tramo) { ahora } }
            for (k in (ultimaAntes + 1)..ultima) pasadas.getOrPut("$tramo|$k") { ahora }
        }
        guia = Guia.EnBus(tramo, ultima, total, enParada && n == ultima, faltan, bajar)
        if (aviso != AvisoGuia.NINGUNO) return aviso
        return when {
            bajar && avisados.add("bajar$tramo") -> AvisoGuia.BAJATE
            faltan == 2 && total > 3 && avisados.add("prep$tramo") -> AvisoGuia.PREPARATE
            else -> AvisoGuia.NINGUNO
        }
    }

    /** A pie: dónde vas sobre el trazado y cuál es el próximo giro. */
    private fun caminando(l: Leg, yo: Pair<Double, Double>): Guia.Caminando {
        val recto = d(yo, l.to).toInt()
        val path = l.path.filter { p -> p.size >= 2 }
        if (path.size < 2) return Guia.Caminando(tramo, recto)
        val acum = largos?.takeIf { (t, _) -> t == tramo }?.second ?: DoubleArray(path.size).also { a ->
            // El trazado viene como [lon, lat].
            for (i in 1 until path.size) a[i] = a[i - 1] + Ubicacion.metros(path[i - 1][1] to path[i - 1][0], path[i][1] to path[i][0])
            largos = tramo to a
        }
        val cerca = (cursor until path.size).minByOrNull { i -> Ubicacion.metros(yo, path[i][1] to path[i][0]) } ?: cursor
        cursor = maxOf(cursor, cerca)
        val largo = acum.last().coerceAtLeast(1.0)
        val hecho = acum[cursor]
        val metros = (largo - hecho).toInt().coerceAtMost(maxOf(recto, 0) + 300).coerceAtLeast(recto.coerceAtMost(30))
        val pasos = l.pasosLimpios()
        val suma = pasos.sumOf { s -> s.metres }.toDouble()
        var paso = -1; var metrosPaso = 0
        if (pasos.size > 1 && suma > 0) {
            val escala = largo / suma
            var inicio = 0.0
            for (j in pasos.indices) {
                if (j > 0 && inicio > hecho + 5) { paso = j; metrosPaso = (inicio - hecho).toInt(); break }
                inicio += pasos[j].metres * escala
            }
        }
        return Guia.Caminando(tramo, metros, paso, metrosPaso, (hecho / largo).toFloat().coerceIn(0f, 1f))
    }

    /** Metros redondeados (de a 10 bajo 200 m, de a 50 encima): el texto, y con él la notificación, cambia menos. */
    private fun redondo(m: Int): Int = if (m < 200) (m + 5) / 10 * 10 else (m + 25) / 50 * 50

    fun texto(it: Itinerary, g: Guia): Pair<String, String> = when (g) {
        Guia.Esperando -> "Buscando tu ubicación…" to "Activa la ubicación para que te guiemos paso a paso."
        Guia.Llegaste -> "Llegaste" to "¡Buen viaje!"
        is Guia.Caminando -> it.legs[g.tramo].let { l ->
            val p = l.pasosLimpios().getOrNull(g.paso)
            if (p != null) "En ${redondo(g.metrosPaso)} m, ${(GIROS_GUIA[p.turn] ?: "sigue derecho").replaceFirstChar { c -> c.lowercase() }}" to
                listOfNotNull(p.street.takeIf { s -> s.isNotBlank() }?.let { s -> "por $s" }, "${redondo(g.metros)} m hasta ${l.to.name}").joinToString(" · ")
            else "Camina hasta ${l.to.name}" to "Faltan ${redondo(g.metros)} m"
        }
        is Guia.EnParada -> it.legs[g.tramo].let { l ->
            "Espera el ${codigoVisible(l.code, l.headsign)}" to "En ${l.from.name} · bájate en ${l.to.name} (${l.paradas().lastIndex} paradas)"
        }
        is Guia.EnBus -> it.legs[g.tramo].let { l ->
            val ps = l.paradas()
            when {
                g.enParada && g.faltan == 0 -> "Bájate aquí" to l.to.name
                g.bajarYa -> "Bájate en la próxima" to l.to.name
                g.enParada -> "En ${ps[g.ultima].name}" to "Siguiente: ${ps[g.ultima + 1].name} · faltan ${g.faltan} paradas"
                else -> "Próxima: ${ps[g.ultima + 1].name}" to "${if (g.faltan == 2) "Prepárate: " else ""}faltan ${g.faltan} paradas · bájate en ${l.to.name}"
            }
        }
    }
}

/** Cómo se dice cada giro de la ruta a pie (OpenTripPlanner). */
val GIROS_GUIA = mapOf(
    "CONTINUE" to "Sigue derecho", "LEFT" to "Gira a la izquierda", "RIGHT" to "Gira a la derecha",
    "SLIGHTLY_LEFT" to "Ve un poco a la izquierda", "SLIGHTLY_RIGHT" to "Ve un poco a la derecha",
    "HARD_LEFT" to "Gira cerrado a la izquierda", "HARD_RIGHT" to "Gira cerrado a la derecha",
    "UTURN_LEFT" to "Da la vuelta", "UTURN_RIGHT" to "Da la vuelta", "CIRCLE_CLOCKWISE" to "Toma la glorieta",
    "CIRCLE_COUNTERCLOCKWISE" to "Toma la glorieta", "ELEVATOR" to "Toma el ascensor", "STAIRS" to "Toma las escaleras",
)

/** Servicio en primer plano: GPS con la pantalla apagada y una notificación que se actualiza con la guía. */
class GuiaServicio : Service() {
    private var llamada: com.google.android.gms.location.LocationCallback? = null
    private var escucha: LocationListener? = null
    /** Ritmo del GPS en uso: rápido cerca de un cambio (a pie, esperando o a ≤2 paradas de bajarte), lento en el bus. */
    private var rapido = true
    /** Lo último publicado (título, texto, progreso y tramo): la notificación solo se republica si cambia. */
    private var ultimaClave: String? = null
    private val alcance = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    private var pidiendoEta: kotlinx.coroutines.Job? = null
    /** Último intento (no solo los buenos): si el servidor falla no se reintenta en cada posición. */
    private var intentoEn = 0L
    private var intentoClave = ""
    private var fallos = 0

    /**
     * En el bus, pide al servidor (modelo de tiempos) cuánto falta para cada parada desde donde vas: al pasar una
     * parada o cada 30 s como mucho. Si falla, la pantalla estima con tu avance contra el plan.
     */
    private fun pedirEta(g: Guia, yo: Pair<Double, Double>) {
        if (g !is Guia.EnBus || pidiendoEta?.isActive == true) return
        val v = GuiaViaje.viaje ?: return
        val l = v.legs.getOrNull(g.tramo)?.takeIf { it.mode == "transit" } ?: return
        val codigo = l.code ?: return
        val ahora = System.currentTimeMillis()
        val clave = "${v.id}|${g.tramo}|${g.ultima}"
        // Al pasar de parada se pide de una; si no, cada 30 s; tras fallos seguidos, cada 1-2 min.
        val espera = if (fallos == 0) 30_000L else minOf(120_000L, 30_000L * (fallos + 1))
        if ((clave == intentoClave || fallos > 0) && ahora - intentoEn < espera) return
        intentoEn = ahora; intentoClave = clave
        val ps = l.paradas()
        pidiendoEta = alcance.launch {
            val r = runCatching { kotlinx.coroutines.withContext(EnFondo) { Api.eta(codigo, yo.first, yo.second, ps.map { it.lat to it.lon }) } }.getOrNull()
                ?.takeIf { it.seconds.size == ps.size }
            if (r == null) { fallos++; return@launch }
            fallos = 0
            val base = System.currentTimeMillis()
            if (GuiaViaje.viaje?.id == v.id) GuiaViaje.ponerEta(g.tramo, g.ultima, r.seconds.map { s -> s?.let { base + it * 1000L } }, r.basis == "model")
        }
    }
    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACCION_TERMINAR) { GuiaViaje.terminar(this); stopSelf(); return START_NOT_STICKY }
        crearCanales(this)
        // Primero el primer plano, SIEMPRE: si se arrancó con startForegroundService y no se llama, Android cierra la
        // app (aunque luego se apague el servicio). Sin permiso de ubicación, el tipo «location» lanza un error en
        // Android 14+: entonces se usa el de sincronización solo para cumplir y apagarse enseguida.
        val permiso = Ubicacion.tienePermiso(this)
        val v = GuiaViaje.viaje
        val (t, d) = if (v != null && GuiaViaje.guia !is Guia.Esperando) GuiaViaje.texto(v, GuiaViaje.guia) else "Viaje en curso" to "Buscando tu ubicación…"
        val noti = notificacion(t, d, false, viaje = v, guia = GuiaViaje.guia)
        val enPrimerPlano = (permiso && runCatching {
            ServiceCompat.startForeground(this, NOTI, noti, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        }.isSuccess) || runCatching {
            ServiceCompat.startForeground(this, NOTI, noti, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        }.isSuccess
        // Revivido por el sistema sin viaje, ya llegaste, o sin permiso de ubicación (aproximada o precisa): se apaga.
        if (!enPrimerPlano || v == null || !permiso || GuiaViaje.guia is Guia.Llegaste) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(); return START_NOT_STICKY
        }
        if (llamada == null && escucha == null) escuchar()
        return START_STICKY
    }

    /**
     * Rápido (cada 4 s) cuando importa la precisión: a pie, esperando el bus o a dos paradas de bajarte. Con el bus
     * lejos de tu parada basta cada 10 s (un bus a 30 km/h avanza unos 80 m): el GPS es lo que más calienta el teléfono.
     */
    private fun peticionGuia(rapida: Boolean): com.google.android.gms.location.LocationRequest =
        if (rapida) Ubicacion.peticion(true)
        else com.google.android.gms.location.LocationRequest.Builder(com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY, 10_000L)
            .setMinUpdateIntervalMillis(6_000L).setMinUpdateDistanceMeters(20f).build()

    private fun quiereRapido(g: Guia) = when (g) {
        is Guia.EnBus -> g.faltan <= 2 || g.bajarYa
        else -> true
    }

    private fun soltarGps() {
        llamada?.let { cb -> runCatching { com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(cb) } }
        llamada = null
        escucha?.let { l -> runCatching { (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(l) } }
        escucha = null
    }

    /** Cambia el ritmo del GPS solo cuando hace falta (re-pedir en cada posición también gasta). */
    @SuppressLint("MissingPermission")
    private fun ajustarRitmo(g: Guia) {
        val r = quiereRapido(g)
        if (r == rapido || (llamada == null && escucha == null)) return
        rapido = r
        soltarGps()
        escuchar()
    }

    @SuppressLint("MissingPermission")
    private fun escuchar() {
        val alLlegar = { loc: Location -> if (Ubicacion.recibir(loc)) alMoverse(loc.latitude to loc.longitude) }
        if (Ubicacion.hayServiciosGoogle(this)) {
            val cb = object : com.google.android.gms.location.LocationCallback() {
                override fun onLocationResult(r: com.google.android.gms.location.LocationResult) { r.lastLocation?.let { alLlegar(it) } }
            }
            val ok = runCatching {
                com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(this)
                    .requestLocationUpdates(peticionGuia(rapido), cb, Looper.getMainLooper())
                true
            }.getOrDefault(false)
            if (ok) { llamada = cb; return }
        }
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val l = LocationListener { loc: Location -> alLlegar(loc) }
        escucha = l
        val cada = if (rapido) 4_000L else 10_000L
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) runCatching { lm.requestLocationUpdates(p, cada, if (rapido) 10f else 20f, l, Looper.getMainLooper()) }
    }

    private fun alMoverse(yo: Pair<Double, Double>) {
        val it = GuiaViaje.viaje ?: run { stopSelf(); return }
        if (GuiaViaje.guia is Guia.Llegaste) return
        val aviso = GuiaViaje.actualizar(yo)
        val g = GuiaViaje.guia
        val nm = getSystemService(NotificationManager::class.java)
        pedirEta(g, yo)
        if (g is Guia.Llegaste) {
            nm.notify(NOTI + 1, notificacion("Llegaste", it.legs.last().to.name, true, fija = false))
            // Se apagan el servicio y el GPS; la pantalla sigue mostrando «Llegaste» hasta que toques «Listo».
            GuiaViaje.llegar(this)
            return
        }
        ajustarRitmo(g)
        val (t, d) = if (aviso == AvisoGuia.BAJA_AQUI) "Bájate aquí" to (GuiaViaje.paradaBajada ?: GuiaViaje.texto(it, g).second) else GuiaViaje.texto(it, g)
        val llegadaMin = GuiaViaje.llegadaEstimada(it)?.let { ms -> ms / 60_000 }
        val clave = "$t|$d|${progresoTotal(it, g).second}|${g.tramoActual}|$llegadaMin"
        if (aviso != AvisoGuia.NINGUNO || clave != ultimaClave) {
            ultimaClave = clave
            nm.notify(NOTI, notificacion(t, d, aviso != AvisoGuia.NINGUNO, viaje = it, guia = g))
        }
        if (aviso != AvisoGuia.NINGUNO) vibrar(aviso == AvisoGuia.BAJATE || aviso == AvisoGuia.BAJA_AQUI)
    }

    private fun vibrar(fuerte: Boolean) {
        val v = getSystemService(Vibrator::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(if (fuerte) longArrayOf(0, 400, 200, 400, 200, 600) else longArrayOf(0, 180, 120, 180), -1))
    }

    /**
     * La notificación del viaje, pensada como las «Live Activities»: título grande con lo que toca hacer, la ruta y la
     * hora de llegada arriba, cuenta regresiva hasta llegar, insignia de la ruta, botón para terminar y una barra con un
     * tramo por cada parte del viaje (a pie en gris, cada bus en su color), un punto por cada transbordo y el bus (o la
     * persona) avanzando. En Android 16 es un «Live Update» (ProgressStyle): sale arriba del todo, en la pantalla de
     * bloqueo y, en Samsung, en la Now Bar; antes, una barra de progreso normal con lo mismo.
     */
    private fun notificacion(titulo: String, texto: String, alerta: Boolean, fija: Boolean = true, viaje: Itinerary? = null, guia: Guia = Guia.Esperando): Notification {
        val abrir = PendingIntent.getActivity(
            this, NOTI, Intent(this, MainActivity::class.java).putExtra("atajo", "viaje").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val terminar = PendingIntent.getService(this, 1, Intent(this, GuiaServicio::class.java).setAction(ACCION_TERMINAR), PendingIntent.FLAG_IMMUTABLE)
        val canal = if (alerta) CANAL_ALERTA else CANAL_VIAJE
        val tramo = viaje?.let { v -> guia.tramoActual?.let { t -> v.legs.getOrNull(t) } }
        val bus = tramo?.takeIf { it.mode == "transit" } ?: viaje?.legs?.firstOrNull { it.mode == "transit" }
        val color = colorRuta(bus?.system)
        val llegada = viaje?.let { v -> GuiaViaje.llegadaEstimada(v) }
        val sub = listOfNotNull(bus?.let { codigoVisible(it.code, it.headsign) }, viaje?.let { v -> GuiaViaje.llegadaEstimada(v)?.let { ms -> "Llegas ${horaMs(ms)}" } }).joinToString(" · ").ifEmpty { null }
        val insignia = bus?.let { insignia(codigoVisible(it.code, it.headsign), color) }
        val chip = chipCorto(guia, llegada)
        if (Build.VERSION.SDK_INT >= 36 && viaje != null && fija) {
            val b = Notification.Builder(this, canal)
                .setSmallIcon(R.drawable.ic_noti).setContentTitle(titulo).setContentText(texto)
                .setSubText(sub).setColor(color).setOngoing(true).setOnlyAlertOnce(!alerta).setContentIntent(abrir)
                .setCategory(Notification.CATEGORY_NAVIGATION).setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_noti), "Terminar viaje", terminar).build())
                .setStyle(estiloProgreso(viaje, guia))
            insignia?.let { b.setLargeIcon(it) }
            if (llegada != null && llegada > System.currentTimeMillis()) b.setWhen(llegada).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            // Pide subirla a «Live Update» (Android 16 QPR1+) y el texto del chip; por las claves, así compila con el SDK 36.
            b.addExtras(android.os.Bundle().apply {
                putBoolean("android.requestPromotedOngoing", true)
                chip?.let { c -> putString("android.shortCriticalText", c) }
            })
            return b.build()
        }
        val (max, va) = progresoTotal(viaje, guia)
        return NotificationCompat.Builder(this, canal)
            .setSmallIcon(R.drawable.ic_noti).setContentTitle(titulo).setContentText(texto).setSubText(sub)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .apply {
                insignia?.let { setLargeIcon(it) }
                if (viaje != null && fija) setProgress(max, va, guia is Guia.Esperando)
                if (fija && llegada != null && llegada > System.currentTimeMillis()) setWhen(llegada).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
                if (fija && viaje != null) addAction(R.drawable.ic_noti, "Terminar viaje", terminar)
            }
            .setColor(color).setOngoing(fija).setOnlyAlertOnce(!alerta).setContentIntent(abrir)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(if (alerta) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .build()
    }

    /** Cuánto llevas del viaje entero, en una escala de 0 a 1000, según los minutos de cada tramo. */
    private fun progresoTotal(v: Itinerary?, g: Guia): Pair<Int, Int> {
        if (v == null) return 1000 to 0
        val pesos = v.legs.map { it.minutes.coerceAtLeast(1).toDouble() }
        val total = pesos.sum()
        val t = g.tramoActual ?: return 1000 to (if (g is Guia.Llegaste) 1000 else 0)
        val dentro = when (g) {
            is Guia.EnBus -> if (g.total > 0) g.ultima.toDouble() / g.total else 0.0
            is Guia.Caminando -> g.progreso.toDouble()
            else -> 0.0
        }
        val hecho = pesos.take(t).sum() + pesos[t] * dentro
        return 1000 to (hecho / total * 1000).toInt().coerceIn(0, 1000)
    }

    @androidx.annotation.RequiresApi(36)
    private fun estiloProgreso(v: Itinerary, g: Guia): Notification.ProgressStyle {
        val pesos = v.legs.map { it.minutes.coerceAtLeast(1).toDouble() }
        val total = pesos.sum()
        val segmentos = v.legs.mapIndexed { i, l ->
            Notification.ProgressStyle.Segment((pesos[i] / total * 1000).toInt().coerceAtLeast(1))
                .setColor(if (l.mode == "transit") colorRuta(l.system) else 0xFF8E8E93.toInt())
        }
        // Un punto donde subes y donde te bajas de cada bus (los transbordos), sin repetir.
        var acum = 0.0
        val puntos = mutableListOf<Notification.ProgressStyle.Point>()
        v.legs.forEachIndexed { i, l ->
            val ini = (acum / total * 1000).toInt(); acum += pesos[i]
            val fin = (acum / total * 1000).toInt()
            if (l.mode == "transit") {
                if (ini in 1..999 && puntos.none { it.position == ini }) puntos += Notification.ProgressStyle.Point(ini).setColor(colorRuta(l.system))
                if (fin in 1..999 && puntos.none { it.position == fin }) puntos += Notification.ProgressStyle.Point(fin).setColor(colorRuta(l.system))
            }
        }
        val enBus = g is Guia.EnBus || g is Guia.EnParada
        val tramo = g.tramoActual?.let { v.legs.getOrNull(it) }
        val rastreador = rastreador(if (enBus) R.drawable.ic_noti_bus else R.drawable.ic_noti_pie, if (enBus) colorRuta(tramo?.system) else 0xFF4C8DFF.toInt())
        return Notification.ProgressStyle()
            .setStyledByProgress(true)
            .setProgressSegments(segmentos)
            .setProgressPoints(puntos.take(8))
            .setProgress(progresoTotal(v, g).second)
            .setProgressTrackerIcon(rastreador)
            .setProgressIndeterminate(g is Guia.Esperando)
    }

    /** Lo que cabe en el chip de la barra de estado: «4 paradas», «Bájate», «320 m» o los minutos que faltan. */
    private fun chipCorto(g: Guia, llegada: Long?): String? = when (g) {
        is Guia.EnBus -> if (g.bajarYa) "Bájate" else "${g.faltan} par."
        is Guia.EnParada -> "Espera"
        is Guia.Caminando -> if (g.metros >= 1000) "%.1f km".format(g.metros / 1000.0) else "${g.metros} m"
        Guia.Llegaste -> "Llegaste"
        else -> llegada?.let { "${((it - System.currentTimeMillis()) / 60_000).coerceAtLeast(0)} min" }
    }

    /** Círculo del color de la ruta con el bus (o la persona) en blanco: el que avanza por la barra. Se guarda por (icono, color). */
    private val rastreadores = HashMap<Pair<Int, Int>, android.graphics.drawable.Icon>()
    private fun rastreador(res: Int, color: Int): android.graphics.drawable.Icon = rastreadores.getOrPut(res to color) { dibujarRastreador(res, color) }

    private fun dibujarRastreador(res: Int, color: Int): android.graphics.drawable.Icon {
        val lado = (28 * resources.displayMetrics.density).toInt()
        val bmp = android.graphics.Bitmap.createBitmap(lado, lado, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawCircle(lado / 2f, lado / 2f, lado / 2f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        androidx.core.content.ContextCompat.getDrawable(this, res)?.let { d -> val m = (lado * 0.2f).toInt(); d.setBounds(m, m, lado - m, lado - m); d.setTint(android.graphics.Color.WHITE); d.draw(c) }
        return android.graphics.drawable.Icon.createWithBitmap(bmp)
    }

    /** La insignia de la ruta (código en blanco sobre su color), como en la app. Se guarda la última por (código, color). */
    private var insigniaGuardada: Triple<String, Int, android.graphics.Bitmap>? = null
    private fun insignia(codigo: String, color: Int): android.graphics.Bitmap {
        insigniaGuardada?.let { (c, k, b) -> if (c == codigo && k == color) return b }
        return dibujarInsignia(codigo, color).also { insigniaGuardada = Triple(codigo, color, it) }
    }

    private fun dibujarInsignia(codigo: String, color: Int): android.graphics.Bitmap {
        val d = resources.displayMetrics.density
        val lado = (48 * d).toInt()
        val bmp = android.graphics.Bitmap.createBitmap(lado, lado, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawRoundRect(0f, 0f, lado.toFloat(), lado.toFloat(), 14 * d, 14 * d, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = android.graphics.Color.WHITE; textAlign = android.graphics.Paint.Align.CENTER
            typeface = runCatching { androidx.core.content.res.ResourcesCompat.getFont(this@GuiaServicio, R.font.inter_bold) }.getOrNull() ?: android.graphics.Typeface.DEFAULT_BOLD
            textSize = 17 * d
        }
        val ancho = p.measureText(codigo)
        if (ancho > lado * 0.84f) p.textSize *= lado * 0.84f / ancho
        c.drawText(codigo, lado / 2f, lado / 2f - (p.descent() + p.ascent()) / 2f, p)
        return bmp
    }

    private fun horaMs(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.of("America/Bogota")).toLocalTime().let { "%d:%02d".format(it.hour, it.minute) }

    /** La misma hora que en la app (hora() de ui/rutas/Comun.kt): «7:05», «18:40», en hora de Bogotá. */
    private fun horaCorta(iso: String): String = runCatching {
        java.time.OffsetDateTime.parse(iso).atZoneSameInstant(java.time.ZoneId.of("America/Bogota")).toLocalTime().let { "%d:%02d".format(it.hour, it.minute) }
    }.getOrDefault("")

    override fun onDestroy() {
        alcance.cancel()
        soltarGps()
        super.onDestroy()
    }

    companion object {
        const val NOTI = 4101
        const val CANAL_VIAJE = "viaje"
        const val CANAL_ALERTA = "bajarse"
        /** Recordatorios de salida, novedades y «¿Te subiste a un bus?» (importancia alta). */
        const val CANAL_RECORDATORIOS = "recordatorios"
        const val ACCION_TERMINAR = "co.saerling.rutas.TERMINAR_VIAJE"
        /** Los colores de cada sistema, idénticos a colorSistema() de ui/rutas/Mapa.kt, para la notificación. */
        fun colorRuta(s: String?): Int = when (s) {
            "troncal" -> 0xFFC8323C.toInt(); "dual" -> 0xFFD9733A.toInt(); "zonal_urbano" -> 0xFF3D63C9.toInt()
            "alimentador" -> 0xFF4E9A55.toInt(); "zonal_complementario" -> 0xFFC99A2E.toInt(); "zonal_especial" -> 0xFF7C62B0.toInt()
            "transmicable" -> 0xFF2C8C84.toInt()
            else -> 0xFF8A93A6.toInt()
        }
        fun crearCanales(c: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CANAL_VIAJE, "Viaje en curso", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CANAL_ALERTA, "Avisos para bajarte", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
            nm.createNotificationChannel(NotificationChannel(CANAL_RECORDATORIOS, "Recordatorios de salida", NotificationManager.IMPORTANCE_HIGH))
        }
    }
}
