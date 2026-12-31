package co.saerling.rutas.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.sin

/*
 * La luz de Rutas: el campo «lava» de la filosofía de diseño (#3B0705, #EE4A1A, #FFD3A1), el mismo del ícono
 * (design/iconos.py). Solo se ve en la portada, al abrir; adentro mandan el crema, el negro o Nord. Como es suave, se calcula en una
 * imagen de 54 × 118 puntos, fuera del hilo principal, y el teléfono la estira; el grano va aparte y quieto.
 */

/** El tono medio de la luz: el fondo de la pantalla de inicio del sistema (res/values/themes.xml). */
val VeloLuz = Color(0xFFCB3D16)
/** La semilla con el fondo más oscuro donde van el signo y las letras blancas. */
private const val SEMILLA = 16.6f
private const val ANCHO = 54
private const val ALTO = 118

private object CampoLuz {
    private fun azar(ix: Float, iy: Float): Float {
        var x = ix * 123.34f; x -= floor(x)
        var y = iy * 456.21f; y -= floor(y)
        val d = x * (x + 45.32f) + y * (y + 45.32f)
        val r = (x + d) * (y + d)
        return r - floor(r)
    }

    private fun ruido(x: Float, y: Float): Float {
        val ix = floor(x); val iy = floor(y)
        var a = x - ix; var b = y - iy
        a = a * a * (3f - 2f * a); b = b * b * (3f - 2f * b)
        val p = azar(ix, iy); val q = azar(ix + 1f, iy)
        val r = azar(ix, iy + 1f); val s = azar(ix + 1f, iy + 1f)
        val u = p + (q - p) * a
        return u + (r + (s - r) * a - u) * b
    }

    private fun flujo(x: Float, y: Float, q: Float): Float {
        val a = ruido(x * .9f + q, y * .9f + q)
        val b = ruido(x * .9f + q + 5.2f, y * .9f + q + 5.2f)
        return ruido(x * .8f + a * 2.6f + q * 1.7f, y * .8f + b * 2.6f + q * 1.7f)
    }

    private fun suave(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

    /** Pinta la luz en [px] (w × h). [q] es la semilla; moverla un poco es lo que la hace respirar. */
    fun pintar(px: IntArray, w: Int, h: Int, q: Float) {
        for (j in 0 until h) {
            val y = (h / 2f - j - .5f) / h * 1.5f
            for (i in 0 until w) {
                val x = (i + .5f - w / 2f) / h * 1.5f
                val v = flujo(x, y, q)
                val k = suave(.2f, .62f, v)
                val c = suave(.3f, .8f, v).let { s -> if (s == 0f) 0f else s * suave(.55f, .92f, flujo(x * .8f + 3.7f, y * .8f + 3.7f, q)) }
                val r = (59f + (238f - 59f) * k).let { it + (255f - it) * c }
                val g = (7f + (74f - 7f) * k).let { it + (211f - it) * c }
                val b = (5f + (26f - 5f) * k).let { it + (161f - it) * c }
                px[j * w + i] = (0xFF shl 24) or ((r + .5f).toInt() shl 16) or ((g + .5f).toInt() shl 8) or (b + .5f).toInt()
            }
        }
    }
}

/** El grano: un mosaico de 128 con puntos claros y oscuros muy tenues. */
private val Grano: Paint by lazy {
    val n = 128
    val azar = java.util.Random(7)
    val px = IntArray(n * n) { val g = (azar.nextFloat() - .5f) * .15f; val a = (kotlin.math.abs(g) * 255f).toInt(); if (g > 0f) (a shl 24) or 0xFFFFFF else a shl 24 }
    Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
}

/** La luz calculada y su reloj. Tres imágenes por turnos: nunca se escribe en la que el teléfono está mostrando. */
class EstadoLuz {
    private val imagenes = Array(3) { Bitmap.createBitmap(ANCHO, ALTO, Bitmap.Config.ARGB_8888) }
    private val px = IntArray(ANCHO * ALTO)
    private var turno = 0
    private val cuadro = mutableIntStateOf(0)
    private val marco = RectF()
    private val pinceles = Array(3) { i -> Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(imagenes[i], Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) } }
    /** Segundos que lleva moviéndose: sigue desde ahí cuando vuelve a verse. */
    private var t = 0f
    val lista get() = cuadro.intValue > 0

    private suspend fun calcular() {
        val sig = (turno + 1) % 3
        withContext(Dispatchers.Default) {
            CampoLuz.pintar(px, ANCHO, ALTO, SEMILLA + .3f * sin(t * .8f))
            imagenes[sig].setPixels(px, 0, ANCHO, 0, 0, ANCHO, ALTO)
        }
        turno = sig; cuadro.intValue++
    }

    suspend fun quieta() { if (!lista) calcular() }

    /** La luz respira unos [SEGUNDOS_VIVA] s y se va quedando quieta: una portada olvidada no gasta batería. */
    suspend fun respirar() {
        quieta()
        var va = 0f; var antes = 0L
        while (va < SEGUNDOS_VIVA) {
            val ahora = withFrameNanos { it }
            if (antes == 0L) { antes = ahora; continue }
            val dt = (ahora - antes) / 1e9f
            if (dt < .031f) continue
            antes = ahora
            va += dt.coerceAtMost(.1f)
            val ritmo = (va / .8f).coerceAtMost(1f) * ((SEGUNDOS_VIVA - va) / 4f).coerceIn(0f, 1f)
            t += dt.coerceAtMost(.1f) * ritmo
            calcular()
        }
    }

    private val giro = android.graphics.Matrix()

    /**
     * La luz dentro de [donde], con esquinas de [radio]: a pantalla completa en la portada y, al entrar, encogiéndose
     * hasta el ícono. [velo]: 1 = todavía el naranja liso de la apertura.
     */
    fun DrawScope.dibujar(donde: Rect, radio: Float, velo: Float) {
        if (cuadro.intValue == 0 || velo >= 1f) { drawRoundRect(VeloLuz, donde.topLeft, donde.size, CornerRadius(radio)); return }
        drawIntoCanvas { c ->
            marco.set(donde.left, donde.top, donde.right, donde.bottom)
            val pinta = pinceles[turno]
            giro.setScale(donde.width / ANCHO, donde.height / ALTO); giro.postTranslate(donde.left, donde.top)
            pinta.shader.setLocalMatrix(giro)
            c.nativeCanvas.drawRoundRect(marco, radio, radio, pinta)
            c.nativeCanvas.drawRoundRect(marco, radio, radio, Grano)
        }
        if (velo > 0f) drawRoundRect(VeloLuz.copy(alpha = velo), donde.topLeft, donde.size, CornerRadius(radio))
    }

    private companion object { const val SEGUNDOS_VIVA = 18f }
}
