package com.rimupixel.ordis

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * "Ojo" de Ordis: servicio de accesibilidad que sólo saca capturas cuando se lo pide (Android 11+).
 * Se activa una vez en Ajustes > Accesibilidad y queda; no usa MediaProjection, así que no corta grabaciones.
 */
class OrdisEyeService : AccessibilityService() {
    companion object {
        private const val TAG = "OrdisEye"
        @Volatile var instance: OrdisEyeService? = null
            private set

        val isOn: Boolean get() = instance != null

        /** Captura en JPEG (lado largo [ScreenCapture.LONG_SIDE]) o null. */
        suspend fun grab(): ByteArray? {
            val svc = instance ?: return null
            if (Build.VERSION.SDK_INT < 30) return null
            return withTimeoutOrNull(4000) { svc.shot() }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "ojo de Ordis activo")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private suspend fun shot(): ByteArray? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT < 30) { cont.resume(null); return@suspendCancellableCoroutine }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val bytes = try {
                        val hb = result.hardwareBuffer
                        val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
                        hb.close()
                        if (hw == null) null else {
                            val soft = hw.copy(Bitmap.Config.ARGB_8888, false)
                            hw.recycle()
                            val scale = minOf(1f, ScreenCapture.LONG_SIDE.toFloat() / maxOf(soft.width, soft.height))
                            val bmp = if (scale < 1f) Bitmap.createScaledBitmap(
                                soft, (soft.width * scale).toInt(), (soft.height * scale).toInt(), true
                            ).also { soft.recycle() } else soft
                            val out = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                            bmp.recycle()
                            out.toByteArray()
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "no pude convertir la captura", e); null
                    }
                    if (cont.isActive) cont.resume(bytes)
                }

                override fun onFailure(errorCode: Int) {
                    Log.w(TAG, "captura falló: $errorCode")
                    if (cont.isActive) cont.resume(null)
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "takeScreenshot falló", e)
            if (cont.isActive) cont.resume(null)
        }
    }
}
