package co.saerling.rutas.ui.rutas

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition

/** Descarga el mapa de Bogotá (zoom 10–16) para verlo sin datos. MapLibre lo usa solo cuando no hay red. */
object MapaOffline {
    sealed interface Estado {
        data object Nada : Estado
        data class Bajando(val porcentaje: Int) : Estado
        data class Listo(val bytes: Long) : Estado
        data class Fallo(val motivo: String) : Estado
    }

    var estado by mutableStateOf<Estado>(Estado.Nada); private set
    private val BOGOTA = LatLngBounds.from(4.85, -73.98, 4.45, -74.25)
    private const val NOMBRE = "bogota"

    private fun gestor(c: Context): OfflineManager { MapLibre.getInstance(c.applicationContext); return OfflineManager.getInstance(c.applicationContext) }

    fun revisar(c: Context) {
        if (ModoPrueba.activo) return
        gestor(c).listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(regiones: Array<OfflineRegion>?) {
                val todas = regiones.orEmpty().filter { String(it.metadata).startsWith(NOMBRE) }
                // El mapa claro ya no se usa (el oscuro se tiñe según el tema): si está el oscuro, se libera su espacio.
                val (claras, nuestras) = todas.partition { String(it.metadata) == "$NOMBRE:${EstilosMapa.CLARO}" }
                if (nuestras.isEmpty()) { estado = Estado.Nada; return }
                claras.forEach { r ->
                    r.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    r.delete(object : OfflineRegion.OfflineRegionDeleteCallback { override fun onDelete() = Unit; override fun onError(error: String) = Unit })
                }
                var total = 0L; var completas = 0
                val progreso = mutableMapOf<String, Int>()
                nuestras.forEach { r ->
                    r.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                        override fun onStatus(s: OfflineRegionStatus?) {
                            total += s?.completedResourceSize ?: 0
                            if (s?.isComplete == true) completas++
                            estado = if (completas == nuestras.size) Estado.Listo(total) else Estado.Bajando(((s?.completedResourceCount ?: 0) * 100 / (s?.requiredResourceCount ?: 1).coerceAtLeast(1)).toInt())
                            // Una descarga a medias (se cerró la app): se le vuelve a poner el observador para que la
                            // pantalla siga su avance y termine en «Listo», y se reanuda.
                            if (s?.isComplete != true) { observar(c, r, String(r.metadata), progreso, nuestras.size); bajar(r) }
                            else progreso[String(r.metadata)] = 100
                        }
                        override fun onError(error: String?) = Unit
                    })
                }
            }
            override fun onError(error: String) { estado = Estado.Nada }
        })
    }

    /** Sigue el avance de una región: [progreso] guarda el porcentaje de cada una y la media sale entre [cuantas]. */
    private fun observar(c: Context, r: OfflineRegion, clave: String, progreso: MutableMap<String, Int>, cuantas: Int) {
        r.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(s: OfflineRegionStatus) {
                progreso[clave] = if (s.isComplete) 100 else if (s.requiredResourceCount > 0) (s.completedResourceCount * 100 / s.requiredResourceCount).toInt() else 0
                if (s.isComplete) { r.setDownloadState(OfflineRegion.STATE_INACTIVE); if (progreso.size >= cuantas && progreso.values.all { it >= 100 }) revisar(c) }
                else estado = Estado.Bajando(progreso.values.sum() / cuantas.coerceAtLeast(1))
            }
            override fun onError(e: OfflineRegionError) { estado = Estado.Fallo(e.message) }
            override fun mapboxTileCountLimitExceeded(limite: Long) { estado = Estado.Fallo("Demasiadas teselas") }
        })
    }

    fun descargar(c: Context) {
        estado = Estado.Bajando(0)
        gestor(c).setOfflineMapboxTileCountLimit(20_000)
        val progreso = mutableMapOf<String, Int>()
        val densidad = c.resources.displayMetrics.density
        val estilos = listOf(EstilosMapa.OSCURO)
        for (url in estilos) {
            val def = OfflineTilePyramidRegionDefinition(url, BOGOTA, 10.0, 16.0, densidad)
            val clave = "$NOMBRE:$url"
            gestor(c).createOfflineRegion(def, clave.toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(r: OfflineRegion) {
                    observar(c, r, clave, progreso, estilos.size)
                    r.setDownloadState(OfflineRegion.STATE_ACTIVE)
                }
                override fun onError(error: String) { estado = Estado.Fallo(error) }
            })
        }
    }

    /**
     * «Reintentar» tras un fallo: primero borra las regiones de Bogotá que quedaron (a medias o con error) y solo
     * entonces crea las nuevas; si no, se acumulaban regiones repetidas que ocupaban espacio y nunca terminaban.
     */
    fun reintentar(c: Context) {
        estado = Estado.Bajando(0)
        gestor(c).listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(regiones: Array<OfflineRegion>?) {
                val nuestras = regiones.orEmpty().filter { String(it.metadata).startsWith(NOMBRE) }
                if (nuestras.isEmpty()) { descargar(c); return }
                var faltan = nuestras.size
                val alBorrar: () -> Unit = { faltan--; if (faltan == 0) descargar(c) }
                nuestras.forEach { r ->
                    r.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    r.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                        override fun onDelete() { alBorrar() }
                        override fun onError(error: String) { alBorrar() }
                    })
                }
            }
            override fun onError(error: String) { descargar(c) }
        })
    }

    private fun bajar(r: OfflineRegion) = r.setDownloadState(OfflineRegion.STATE_ACTIVE)

    fun borrar(c: Context) {
        gestor(c).listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(regiones: Array<OfflineRegion>?) {
                regiones.orEmpty().filter { String(it.metadata).startsWith(NOMBRE) }.forEach { it.delete(object : OfflineRegion.OfflineRegionDeleteCallback { override fun onDelete() = Unit; override fun onError(error: String) = Unit }) }
                estado = Estado.Nada
            }
            override fun onError(error: String) = Unit
        })
    }
}
