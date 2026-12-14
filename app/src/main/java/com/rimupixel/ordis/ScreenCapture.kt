package com.rimupixel.ordis

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.WindowManager
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream

/**
 * "Mirá Ordis": captura de pantalla con MediaProjection.
 * La pantalla virtual queda apagada (sin superficie) entre capturas, así no gasta batería;
 * sólo se enciende un instante cuando Ordis mira. Lado largo: 1280 px (calidad media, se leen los nombres de mods).
 */
class ScreenCapture(private val ctx: Context) {
    companion object {
        private const val TAG = "ScreenCapture"
        const val LONG_SIDE = 1280
    }

    @Volatile private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    @Volatile private var latest: Image? = null
    private val lock = Any()

    /** Se llama si el sistema (o el Operador desde la barra) corta la captura. */
    var onStopped: (() -> Unit)? = null

    val isActive: Boolean get() = projection != null

    fun start(resultCode: Int, data: Intent): Boolean {
        release()
        return try {
            val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val p = mpm.getMediaProjection(resultCode, data) ?: return false
            val ht = HandlerThread("ordis-captura").also { it.start() }
            val h = Handler(ht.looper)
            thread = ht; handler = h
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    // Si fuimos nosotros (release() ya anuló projection), no avisar dos veces.
                    if (projection == null) return
                    Log.i(TAG, "captura detenida por el sistema")
                    release()
                    onStopped?.invoke()
                }
            }, h)
            projection = p
            val (w, hgt) = targetSize()
            val r = newReader(w, hgt)
            reader = r
            // Se crea una sola vez (en Android 14+ el permiso sirve para una sola pantalla virtual).
            display = p.createVirtualDisplay(
                "ordis-mira", w, hgt, ctx.resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h,
            )
            display?.surface = null // apagada hasta que haga falta
            true
        } catch (e: Exception) {
            Log.w(TAG, "no se pudo iniciar la captura", e)
            release()
            false
        }
    }

    private fun realSize(): Pair<Int, Int> {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }

    private fun targetSize(): Pair<Int, Int> {
        val (w, h) = realSize()
        val scale = minOf(1f, LONG_SIDE.toFloat() / maxOf(w, h))
        return ((w * scale).toInt() and 1.inv()).coerceAtLeast(2) to ((h * scale).toInt() and 1.inv()).coerceAtLeast(2)
    }

    private fun newReader(w: Int, h: Int): ImageReader {
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ rd ->
            val img = runCatching { rd.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            synchronized(lock) {
                latest?.close()
                latest = img
            }
        }, handler)
        return r
    }

    /** Saca una captura (JPEG). Llamar con las ventanas de Ordis ya ocultas. */
    suspend fun grab(): ByteArray? {
        val d = display ?: return null
        try {
            // Si giró el teléfono, la pantalla virtual se adapta.
            val (w, h) = targetSize()
            val old = reader
            if (old == null || old.width != w || old.height != h) {
                val r = newReader(w, h)
                // Primero la superficie nueva, después se cierra el lector viejo (sin carrera al girar).
                d.surface = null
                d.resize(w, h, ctx.resources.displayMetrics.densityDpi)
                reader = r
                synchronized(lock) { latest?.close(); latest = null }
                old?.close()
            }
            synchronized(lock) { latest?.close(); latest = null }
            val current = reader ?: return null
            d.surface = current.surface
            var waited = 0
            delay(250)
            while (waited < 1500) {
                val ready = synchronized(lock) { latest != null }
                if (ready) { delay(150); break }
                delay(100); waited += 100
            }
            val img = synchronized(lock) { latest.also { latest = null } } ?: return null
            return img.use { toJpeg(it) }
        } catch (e: Exception) {
            Log.w(TAG, "falló la captura", e)
            return null
        } finally {
            runCatching { d.surface = null }
        }
    }

    private fun toJpeg(img: Image): ByteArray {
        val plane = img.planes[0]
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * img.width
        val full = Bitmap.createBitmap(img.width + rowPadding / pixelStride, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(plane.buffer)
        val bmp = if (rowPadding == 0) full else Bitmap.createBitmap(full, 0, 0, img.width, img.height).also { full.recycle() }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        bmp.recycle()
        return out.toByteArray()
    }

    fun release() {
        runCatching { display?.release() }
        display = null
        synchronized(lock) { latest?.close(); latest = null }
        runCatching { reader?.close() }
        reader = null
        val p = projection
        projection = null
        runCatching { p?.stop() }
        thread?.quitSafely()
        thread = null; handler = null
    }
}
