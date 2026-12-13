package com.rimupixel.ordis

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * Subtítulos de Ordis: una ventana superpuesta abajo al centro, NO táctil (los toques pasan al juego).
 *
 * Android 12+ bloquea los toques que atraviesan una ventana no táctil de otra app salvo que su opacidad
 * sea ≤ 0.8, así que la ventana usa alpha 0.8 (el texto sigue bien legible con borde y fondo oscuro).
 * Usar sólo desde el hilo principal.
 */
class SubtitleOverlay(private val ctx: Context, private val wm: WindowManager) {

    private val main = Handler(Looper.getMainLooper())
    private var view: TextView? = null
    private var attached = false
    private val hideRunnable = Runnable { hide() }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    private fun build(): TextView = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), Color.BLACK)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        maxLines = 4
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(Color.argb(200, 8, 16, 26))
            setStroke(dp(1), ContextCompat.getColor(ctx, R.color.ordis_accent))
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun params(): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(56)
            alpha = 0.8f
        }

    /**
     * Muestra [text]. Con [autoHideMs] > 0 se esconde solo después de ese tiempo;
     * con 0 queda hasta el próximo [show] o [hide] (o el [hideSoon] del que llama).
     */
    fun show(text: CharSequence, autoHideMs: Long = 0L, accent: Boolean = false) {
        main.removeCallbacks(hideRunnable)
        val tv = view ?: build().also { view = it }
        tv.text = text
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, Prefs.subtitlesSize(ctx).toFloat())
        tv.maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.86f).toInt()
        tv.setTextColor(if (accent) ContextCompat.getColor(ctx, R.color.ordis_accent) else Color.WHITE)
        if (!attached) {
            attached = runCatching { wm.addView(tv, params()) }.isSuccess
        } else {
            runCatching { wm.updateViewLayout(tv, params()) }
        }
        if (autoHideMs > 0) main.postDelayed(hideRunnable, autoHideMs)
    }

    /** Esconde en [delayMs] (si no llega otro texto antes). */
    fun hideSoon(delayMs: Long) {
        main.removeCallbacks(hideRunnable)
        if (attached) main.postDelayed(hideRunnable, delayMs)
    }

    /** Oculta/muestra sin quitarla (para que no salga en la captura). */
    fun setHidden(hidden: Boolean) {
        view?.visibility = if (hidden) android.view.View.INVISIBLE else android.view.View.VISIBLE
    }

    fun hide() {
        main.removeCallbacks(hideRunnable)
        val v = view ?: return
        if (attached) runCatching { wm.removeView(v) }
        attached = false
    }

    val isShowing: Boolean get() = attached

    companion object {
        /** Tiempo de lectura para texto que no se dice en voz alta. */
        fun readingMs(text: CharSequence): Long = (2_500L + text.length * 55L).coerceIn(3_000L, 15_000L)
    }
}
