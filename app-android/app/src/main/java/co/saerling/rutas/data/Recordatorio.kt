package co.saerling.rutas.data

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.app.NotificationCompat
import co.saerling.rutas.MainActivity
import co.saerling.rutas.R

/** «Avísame 5 min antes de salir»: una alarma del sistema que suena aunque la app esté cerrada. Se puede quitar. */
class Recordatorio : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        iniciar(c)
        GuiaServicio.crearCanales(c)
        val id = i.getIntExtra("id", 1)
        val clave = i.getStringExtra("viaje")
        programados.entries.removeAll { it.value.first == id }
        guardar()
        // Abre el viaje del aviso (la app atiende «atajo» = «viaje_id» con el id del viaje en «viaje»).
        val intento = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (clave != null) putExtra("atajo", "viaje_id").putExtra("viaje", clave) }
        val abrir = PendingIntent.getActivity(c, id, intento, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(c, GuiaServicio.CANAL_RECORDATORIOS).setSmallIcon(R.drawable.ic_noti)
            .setContentTitle("Ya casi es hora de salir").setContentText(i.getStringExtra("texto") ?: "Sal ahora para alcanzar tu bus.")
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(abrir).build()
        runCatching { c.getSystemService(NotificationManager::class.java).notify(id, n) }
    }

    companion object {
        /** Los avisos puestos, por clave (el id del viaje): id de la alarma y hora a la que suena. Se guardan en el teléfono. */
        val programados = mutableStateMapOf<String, Pair<Int, Long>>()
        /** El texto de cada aviso: hace falta para volver a ponerlo si el teléfono se reinicia. */
        private val textos = HashMap<String, String>()
        private var prefs: android.content.SharedPreferences? = null

        /** Carga los avisos guardados (los que ya sonaron se descartan). Se puede llamar varias veces. */
        @Synchronized
        fun iniciar(c: Context, reinicio: Boolean = false) {
            if (prefs != null) return
            val p = c.applicationContext.getSharedPreferences("recordatorios", Context.MODE_PRIVATE)
            prefs = p
            val ahora = System.currentTimeMillis()
            for (t in p.getStringSet("textos", emptySet()).orEmpty()) textos[t.substringBefore('\n')] = t.substringAfter('\n')
            // Cada entrada es «clave|id|cuando»; la clave puede tener «|», por eso se corta desde la derecha.
            for (e in p.getStringSet("v1", emptySet()).orEmpty()) {
                val b = e.lastIndexOf('|'); val a = e.lastIndexOf('|', b - 1)
                if (a <= 0 || b <= a) continue
                val id = e.substring(a + 1, b).toIntOrNull() ?: continue
                val cuando = e.substring(b + 1).toLongOrNull() ?: continue
                if (reinicio && cuando > ahora) poner(c, id, cuando, textos[e.substring(0, a)].orEmpty(), e.substring(0, a))
                // Tras reiniciar el teléfono o forzar el cierre, la alarma ya no existe: no se muestra como puesta.
                val viva = android.app.PendingIntent.getBroadcast(c, id, Intent(c, Recordatorio::class.java),
                    android.app.PendingIntent.FLAG_NO_CREATE or android.app.PendingIntent.FLAG_IMMUTABLE) != null
                if (cuando > ahora && viva) programados[e.substring(0, a)] = id to cuando
            }
            if (programados.size != p.getStringSet("v1", emptySet()).orEmpty().size) guardar()
        }

        private fun guardar() {
            prefs?.edit()?.apply { textos.keys.retainAll(programados.keys); putStringSet("textos", textos.map { "${it.key}\n${it.value}" }.toSet()) }?.putStringSet("v1", programados.entries.map { "${it.key}|${it.value.first}|${it.value.second}" }.toSet())?.apply()
        }

        private fun pi(c: Context, id: Int, texto: String = "", clave: String? = null) = PendingIntent.getBroadcast(
            c, id,
            Intent(c, Recordatorio::class.java).putExtra("texto", texto).putExtra("id", id).apply { if (clave != null) putExtra("viaje", clave) },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Programa el aviso 5 min antes de [salidaMs]. Devuelve la hora del aviso, o null si ya pasó. */
        fun programar(c: Context, salidaMs: Long, texto: String, clave: String? = null): Long? {
            iniciar(c)
            val cuando = salidaMs - 5 * 60_000
            if (cuando <= System.currentTimeMillis()) return null
            val id = (salidaMs / 1000 % 100_000).toInt()
            poner(c, id, cuando, texto, clave)
            if (clave != null) { programados[clave] = id to cuando; textos[clave] = texto; guardar() }
            return cuando
        }

        private fun poner(c: Context, id: Int, cuando: Long, texto: String, clave: String?) {
            val am = c.getSystemService(AlarmManager::class.java)
            val p = pi(c, id, texto, clave)
            // Exacta si la app puede (Android 12+ lo pide aparte); si no, una ventana de 1 minuto desde la hora pedida.
            val exacta = if (Build.VERSION.SDK_INT >= 31) runCatching { am.canScheduleExactAlarms() }.getOrDefault(false) else true
            val puesta = exacta && runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cuando, p); true }.getOrDefault(false)
            // Sin permiso de alarma exacta: setAndAllowWhileIdle sí despierta al teléfono en reposo (setWindow no).
            if (!puesta) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cuando, p)
        }

        fun quitar(c: Context, clave: String) {
            iniciar(c)
            val (id, _) = programados.remove(clave) ?: return
            guardar()
            c.getSystemService(AlarmManager::class.java).cancel(pi(c, id))
        }
    }
}

/** Al encender el teléfono, las alarmas se pierden: se vuelven a poner los avisos de salida que falten. */
class ReinicioAvisos : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_BOOT_COMPLETED) Recordatorio.iniciar(c, reinicio = true) }
}
