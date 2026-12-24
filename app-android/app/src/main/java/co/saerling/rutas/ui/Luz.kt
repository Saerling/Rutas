package co.saerling.rutas.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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
 * (design/iconos.py). La portada lo lleva encendido y las páginas, más oscuro. Como es suave, se calcula en una imagen de 54 × 118 puntos, fuera del hilo principal, y el
 * teléfono la estira; el grano va aparte y quieto.
 */

/** El tono medio de la luz: el fondo de la pantalla de inicio del sistema (res/values/themes.xml). */
val VeloLuz = Color(0xFFCB3D16)
/** La semilla con el fondo más oscuro donde van el signo y las letras blancas. */
private const val SEMILLA = 16.6f
private const val ANCHO = 54
private const val ALTO = 118

/** Los tres colores de una luz (lo hondo, lo encendido y el brillo) y cuánto grano lleva. */
class PaletaLuz(fondo: Int, medio: Int, brillo: Int, val grano: Float) {
    val fondo = canales(fondo); val medio = canales(medio); val brillo = canales(brillo)
    private fun canales(c: Int) = Triple((c shr 16 and 0xFF).toFloat(), (c shr 8 and 0xFF).toFloat(), (c and 0xFF).toFloat())

    companion object {
        val Portada = PaletaLuz(0x3B0705, 0xEE4A1A, 0xFFD3A1, .13f)
        /** Medidas para que toda letra dé 4,5 de contraste o más hasta en el punto más claro. Por [TemaActual.luz]: día, noche (negro puro), noche (oscuro) y Nord. */
        val Paginas = arrayOf(
            PaletaLuz(0x2A0604, 0x9A2B0C, 0xAB4119, .055f), PaletaLuz(0x050303, 0x3A1208, 0x6A2410, .035f),
            PaletaLuz(0x0D0706, 0x4A190C, 0x7A2C15, .04f), PaletaLuz(0x2A303C, 0x3C4658, 0x4D5A72, .03f),
        )
    }
}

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

    /** Pinta la luz en [px] (w × h) con los tres colores de [p]. [q] es la semilla; moverla un poco es lo que la hace respirar. */
    fun pintar(px: IntArray, w: Int, h: Int, q: Float, p: PaletaLuz) {
        val (r0, g0, b0) = p.fondo; val (r1, g1, b1) = p.medio; val (r2, g2, b2) = p.brillo
        for (j in 0 until h) {
            val y = (h / 2f - j - .5f) / h * 1.5f
            for (i in 0 until w) {
                val x = (i + .5f - w / 2f) / h * 1.5f
                val v = flujo(x, y, q)
                val k = suave(.2f, .62f, v)
                val c = suave(.3f, .8f, v).let { s -> if (s == 0f) 0f else s * suave(.55f, .92f, flujo(x * .8f + 3.7f, y * .8f + 3.7f, q)) }
                val r = (r0 + (r1 - r0) * k).let { it + (r2 - it) * c }
                val g = (g0 + (g1 - g0) * k).let { it + (g2 - it) * c }
                val b = (b0 + (b1 - b0) * k).let { it + (b2 - it) * c }
                px[j * w + i] = (0xFF shl 24) or ((r + .5f).toInt() shl 16) or ((g + .5f).toInt() shl 8) or (b + .5f).toInt()
            }
        }
    }
}

/** El grano: un mosaico de 128 con puntos claros y oscuros muy tenues. Uno solo para toda la app; [fuerza] lo atenúa. */
private val MosaicoGrano by lazy { mosaico(1f) }
private fun mosaico(parte: Float): Bitmap {
    val n = 128
    val azar = java.util.Random(7)
    val px = IntArray(n * n) { val g = (azar.nextFloat() - .5f) * .15f; val a = (kotlin.math.abs(g) * 255f * parte + if (parte < 1f) .5f else 0f).toInt(); if (g > 0f) (a shl 24) or 0xFFFFFF else a shl 24 }
    return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
}
private fun grano(fuerza: Float) = Paint().apply { shader = BitmapShader(MosaicoGrano, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT); alpha = (255 * fuerza / .13f).toInt().coerceIn(0, 255) }
private val Grano: Paint by lazy { grano(.13f) }

/**
 * La luz quieta de las páginas: la misma de la portada con los colores más oscuros. Se calcula una vez por tema, fuera del
 * hilo principal, y es una sola imagen para todas las pantallas; deslizar una página no la vuelve a calcular.
 */
object LuzPaginas {
    private var imagen by androidx.compose.runtime.mutableStateOf<Bitmap?>(null)
    private var pincelGrano = Paint()
    private var granoSuave: Bitmap? = null
    private val pincel = Paint(Paint.FILTER_BITMAP_FLAG)
    private val marco = RectF()
    // Luz y grano en una sola pasada opaca (Android 9+): pintarlos aparte costaba el doble en cada cuadro, hasta en el
    // parpadeo del cursor de un campo. Se rehace solo si cambian la imagen o el tamaño.
    private val junto = Paint(Paint.FILTER_BITMAP_FLAG)
    private var juntoDe: Bitmap? = null; private var juntoAncho = 0f; private var juntoAlto = 0f
    /** El alto de la pantalla en píxeles: un pedazo de la luz (el velo de arriba) se dibuja en la escala de toda ella. */
    var alto = 0f

    @Composable
    fun Preparar() {
        val cual = TemaActual.luz
        LaunchedEffect(cual) {
            val p = PaletaLuz.Paginas[cual]
            val nueva = withContext(Dispatchers.Default) {
                val px = IntArray(ANCHO * ALTO)
                CampoLuz.pintar(px, ANCHO, ALTO, SEMILLA, p)
                Bitmap.createBitmap(px, ANCHO, ALTO, Bitmap.Config.ARGB_8888)
            }
            val suave = if (android.os.Build.VERSION.SDK_INT >= 28) withContext(Dispatchers.Default) { mosaico(p.grano / .13f) } else null
            pincelGrano = grano(p.grano); granoSuave = suave; imagen = nueva
        }
    }

    fun DrawScope.dibujar(alto: Float = size.height) {
        val img = imagen
        if (img == null) { drawRect(LectorColors.Bg); return }
        drawIntoCanvas { c ->
            granoSuave?.let { g ->
                if (juntoDe !== img || juntoAncho != size.width || juntoAlto != alto) {
                    val luz = BitmapShader(img, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    luz.setLocalMatrix(android.graphics.Matrix().apply { setScale(size.width / ANCHO, alto / ALTO) })
                    junto.shader = android.graphics.ComposeShader(luz, BitmapShader(g, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT), android.graphics.PorterDuff.Mode.SRC_OVER)
                    juntoDe = img; juntoAncho = size.width; juntoAlto = alto
                }
                c.nativeCanvas.drawRect(0f, 0f, size.width, size.height, junto)
                return
            }
            marco.set(0f, 0f, size.width, alto)
            c.nativeCanvas.drawBitmap(img, null, marco, pincel)
            c.nativeCanvas.drawRect(0f, 0f, size.width, size.height, pincelGrano)
        }
    }
}

/** El fondo de una página: la luz quieta. [si] se lee al dibujar. */
fun Modifier.fondoLuz(si: () -> Boolean = { true }): Modifier = drawBehind { if (si()) with(LuzPaginas) { dibujar() } }

/** La luz calculada y su reloj. Tres imágenes por turnos: nunca se escribe en la que el teléfono está mostrando. */
class EstadoLuz {
    private val imagenes = Array(3) { Bitmap.createBitmap(ANCHO, ALTO, Bitmap.Config.ARGB_8888) }
    private val px = IntArray(ANCHO * ALTO)
    private var turno = 0
    private val cuadro = mutableIntStateOf(0)
    private val marco = RectF()
    private val pincel = Paint(Paint.FILTER_BITMAP_FLAG)
    /** Segundos que lleva moviéndose: sigue desde ahí cuando vuelve a verse. */
    private var t = 0f
    val lista get() = cuadro.intValue > 0

    private suspend fun calcular() {
        val sig = (turno + 1) % 3
        withContext(Dispatchers.Default) {
            CampoLuz.pintar(px, ANCHO, ALTO, SEMILLA + .3f * sin(t * .8f), PaletaLuz.Portada)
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

    /** [fuerza]: 1 en la portada; al subir la página se apaga y queda la luz de las páginas, que es la misma más oscura. */
    fun DrawScope.dibujar(velo: Float, fuerza: Float) {
        if (fuerza <= 0f) return
        if (cuadro.intValue == 0 || velo >= 1f) { drawRect(VeloLuz, alpha = fuerza); return }
        drawIntoCanvas { c ->
            marco.set(0f, 0f, size.width, size.height)
            pincel.alpha = (255 * fuerza).toInt()
            c.nativeCanvas.drawBitmap(imagenes[turno], null, marco, pincel)
            Grano.alpha = pincel.alpha; c.nativeCanvas.drawRect(marco, Grano)
        }
        if (velo > 0f) drawRect(VeloLuz.copy(alpha = velo * fuerza))
    }

    private companion object { const val SEGUNDOS_VIVA = 18f }
}

/** La luz a pantalla completa. [viva]: respira mientras se ve; [velo]: 1 = todavía el naranja liso de la apertura. */
@Composable
fun Luz(viva: Boolean, velo: () -> Float, modifier: Modifier = Modifier, fuerza: () -> Float = { 1f }) {
    val luz = remember { EstadoLuz() }
    LaunchedEffect(viva) { if (viva && !MovimientoReducido.activo) luz.respirar() else luz.quieta() }
    Spacer(modifier.drawBehind { with(luz) { dibujar(velo(), fuerza()) } })
}
