package co.saerling.rutas

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Actualizaciones de la propia app desde GitHub. Cada compilación de las ramas principales se publica en «Releases»
 * (ver .github/workflows/android.yml) con la etiqueta `v0.2.<número>`; si ese número es mayor que el de la app
 * instalada, se ofrece descargar el APK e instalarlo encima (misma firma, así que no hay que desinstalar nada).
 */
object NuevaVersion {
    private const val REPO = "Saerling/Rutas"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"

    data class Version(val nombre: String, val codigo: Long, val notas: String, val apkUrl: String, val tamano: Long, val apiUrl: String = "")

    enum class Paso { LISTO, DESCARGANDO, INSTALANDO, ERROR }

    /** La versión nueva encontrada (null = no hay o no se ha mirado). */
    var disponible by mutableStateOf<Version?>(null); private set
    var verDialogo by mutableStateOf(false)
    var paso by mutableStateOf(Paso.LISTO); private set
    var porcentaje by mutableIntStateOf(0); private set
    var error by mutableStateOf<String?>(null); private set
    var comprobando by mutableStateOf(false); private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var trabajo: kotlinx.coroutines.Job? = null

    fun codigoActual(ctx: Context): Long =
        runCatching { PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0)) }.getOrDefault(0)

    fun nombreActual(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"

    private fun esDepurable(ctx: Context) = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** Mira en GitHub la última versión publicada. Devuelve la versión si es más nueva que la instalada. */
    suspend fun comprobar(ctx: Context): Version? = ultima(ctx)?.takeIf { it.codigo > codigoActual(ctx) }

    /** La última versión publicada en GitHub (sea o no más nueva). null si aún no hay ninguna. */
    suspend fun ultima(ctx: Context): Version? = withContext(Dispatchers.IO) {
        val c = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Rutas/${nombreActual(ctx)}")
        }
        try {
            when (c.responseCode) {
                404 -> return@withContext null // aún no hay ninguna versión publicada
                in 200..299 -> Unit
                403, 429 -> error("GitHub limita las consultas por ahora; prueba en un rato")
                else -> error("GitHub respondió ${c.responseCode}")
            }
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val etiqueta = o.optString("tag_name")
            val codigo = etiqueta.substringAfterLast('.').substringAfterLast('-').toLongOrNull() ?: return@withContext null
            val assets = o.optJSONArray("assets")
            val apks = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }.filter { it.optString("name").endsWith(".apk") }
            // Hay un APK por procesador: el que dice «32bits» solo es para los celulares que no son de 64.
            val de32 = "arm64-v8a" !in android.os.Build.SUPPORTED_ABIS
            val apk = apks.firstOrNull { it.optString("name").contains("32bits") == de32 } ?: apks.firstOrNull() ?: return@withContext null
            val v = Version(
                nombre = etiqueta.removePrefix("v"),
                codigo = codigo,
                notas = (if (o.isNull("body")) "" else o.optString("body")).lines().filterNot { it.startsWith("Co-Authored-By", true) }.joinToString("\n").trim(),
                apkUrl = apk.optString("browser_download_url"),
                tamano = apk.optLong("size"),
                apiUrl = apk.optString("url"),
            )
            v
        } finally {
            c.disconnect()
        }
    }

    /** Al abrir la app: mira si hay versión nueva y, si la hay, enseña el aviso. (No en las compilaciones de prueba.) */
    fun alArrancar(ctx: Context) {
        val app = ctx.applicationContext
        if (esDepurable(app)) return
        scope.launch {
            delay(2500) // que primero termine la animación de arranque
            val v = runCatching { comprobar(app) }.getOrNull() ?: return@launch
            disponible = v
            verDialogo = true
        }
    }

    /**
     * Al arrancar (en segundo plano): borra los APK descargados en cacheDir/updates que ya están instalados (o son
     * más viejos que la app), para no dejar decenas de MB en la caché.
     */
    fun limpiarDescargas(ctx: Context) {
        if (paso == Paso.DESCARGANDO || paso == Paso.INSTALANDO) return
        val carpeta = File(ctx.applicationContext.cacheDir, "updates")
        val archivos = carpeta.listFiles() ?: return
        val instalada = codigoActual(ctx)
        for (f in archivos) {
            val codigo = Regex("rutas-(\\d+)\\.apk").matchEntire(f.name)?.groupValues?.get(1)?.toLongOrNull()
            if (codigo == null || instalada >= codigo) runCatching { f.deleteRecursively() }
        }
        if (carpeta.listFiles().isNullOrEmpty()) runCatching { carpeta.delete() }
    }

    /** Desde Ajustes → Acerca de. */
    fun buscarAhora(ctx: Context) {
        if (comprobando) return
        val app = ctx.applicationContext
        comprobando = true
        scope.launch {
            val r = runCatching { comprobar(app) }
            comprobando = false
            r.onSuccess { v ->
                if (v != null) { disponible = v; verDialogo = true }
                else withContext(Dispatchers.Main) { co.saerling.rutas.ui.Avisos.mostrar("Ya tienes la última versión (${nombreActual(app)})") }
            }.onFailure { e ->
                withContext(Dispatchers.Main) { co.saerling.rutas.ui.Avisos.mostrar(e.message ?: "No se pudo comprobar") }
            }
        }
    }

    /** Segundo plano (cada 12 h, con la revisión de extensiones): una notificación por cada versión nueva. */
    const val DESTINO = "actualizar-app"

    /** Al tocar la notificación. */
    /** Descarga el APK de [disponible] y lanza la instalación (Android pide confirmarla). */
    fun descargarEInstalar(ctx: Context) {
        val v = disponible ?: return
        if (paso == Paso.DESCARGANDO) return
        trabajo?.cancel()
        val app = ctx.applicationContext
        paso = Paso.DESCARGANDO; porcentaje = 0; error = null
        trabajo = scope.launch {
            try {
                val carpeta = File(app.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
                val apk = File(carpeta, "rutas-${v.codigo}.apk")
                // Si el enlace normal falla (p. ej. HTTP 504 del CDN), se baja por la API de GitHub (otro servidor).
                runCatching { Instalador.descargar(v.apkUrl, apk) { porcentaje = it } }.recoverCatching { e ->
                    if (v.apiUrl.isBlank()) throw e
                    Instalador.descargar(v.apiUrl, apk, "application/octet-stream") { porcentaje = it }
                }.getOrThrow()
                if (v.tamano > 0 && apk.length() != v.tamano) error("La descarga quedó incompleta; inténtalo otra vez")
                paso = Paso.INSTALANDO
                // Android pide confirmar con su propia ventana; si la rechaza, el motivo llega por Instalador.resultado.
                Instalador.instalar(app, apk) { motivo -> error = explicar(motivo); paso = Paso.ERROR }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = e.message ?: "No se pudo actualizar"
                paso = Paso.ERROR
            }
        }
    }


    /** Cancelar desde el diálogo (o cerrarlo tras confirmar en Android). */
    fun cerrar() {
        verDialogo = false
        if (paso != Paso.DESCARGANDO) { paso = Paso.LISTO; error = null }
    }

    private fun explicar(mensaje: String?): String {
        val m = mensaje.orEmpty()
        return when {
            m.contains("UPDATE_INCOMPATIBLE", true) || m.contains("signatures", true) || m.contains("conflict", true) ->
                "La versión instalada está firmada con otra clave. Desinstala la app una sola vez e instala esta; desde ahora las actualizaciones se instalan encima."
            m.contains("VERSION_DOWNGRADE", true) -> "La versión instalada es más nueva que esta."
            m.contains("storage", true) || m.contains("space", true) -> "No hay espacio suficiente para instalarla."
            else -> m.ifBlank { "Android no pudo instalar la actualización" }
        }
    }
}
