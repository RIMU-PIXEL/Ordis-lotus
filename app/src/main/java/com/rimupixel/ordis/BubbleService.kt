package com.rimupixel.ordis

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.widget.doAfterTextChanged
import androidx.core.content.ContextCompat
import com.rimupixel.ordis.brain.Http
import com.rimupixel.ordis.brain.OrdisBrain
import com.rimupixel.ordis.brain.OrdisLore
import com.rimupixel.ordis.brain.WorldWatch
import com.rimupixel.ordis.voice.VoiceInput
import com.rimupixel.ordis.voice.VoiceOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class BubbleService : Service() {

    companion object {
        @Volatile
        var isRunning = false
            private set

        /** true si el servicio en primer plano incluye el tipo "microphone" (Android 14+). */
        @Volatile
        var hasMicType = false
            private set

        const val ACTION_STOP = "com.rimupixel.ordis.STOP"
        /** Resultado del permiso de captura (desde CaptureConsentActivity). */
        const val ACTION_CAPTURE_RESULT = "com.rimupixel.ordis.CAPTURE_RESULT"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        /** «Mirá Ordis …» al principio de la pregunta (también «Ordis, mirá …»). */
        private val LOOK_CMD = Regex("^\\s*(?:(?:che|oye|eh)[,\\s]+)?(?:mir[aá][,\\s]+(?:ordis|lotus)|(?:ordis|lotus)[,\\s]+mir[aá])\\b[\\s,.:;!?¿¡-]*", RegexOption.IGNORE_CASE)
        /** «Contame algo ahora» desde la app: un dato de lore ya mismo. */
        const val ACTION_LORE_NOW = "com.rimupixel.ordis.LORE_NOW"
        /** Si el Operador tocó algo hace menos de esto, la charla espera. */
        private const val LORE_QUIET_MS = 60_000L
        /** Reintento cuando un tick se posterga (pregunta en curso, voz, micrófono, interacción). */
        private const val LORE_RETRY_MS = 60_000L
        private const val LORE_MANUAL_MIN_GAP_MS = 10_000L
        /** Avisos en vivo: cada cuánto se revisa warframestat. */
        private const val LIVE_CHECK_MS = 10 * 60_000L
        private const val LIVE_RETRY_MS = 2 * 60_000L
        /** Silencio mínimo entre dos cosas que Ordis dice solo (lore, avisos, recordatorio). */
        private const val AUTO_GAP_MS = 90_000L
        /** Como mucho cuántos avisos dice de una vez (el resto va al chat). */
        private const val LIVE_MAX_SPOKEN = 3
        private const val HOLD_THRESHOLD_MS = 400L
        /** Mantener la burbuja este tiempo (sin arrastrar) = hablarle. */
        private const val PTT_HOLD_MS = 380L
        /** Opacidad del modo fantasma: casi invisible, pero se puede encontrar. */
        private const val GHOST_ALPHA = 0.10f
        private const val CHANNEL_ID = "ordis_bubble"
        private const val NOTIF_ID = 1
    }

    private lateinit var wm: WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var bubble: View? = null
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var bubbleIcon: ImageView
    private lateinit var bubbleRing: GradientDrawable
    private lateinit var tabView: FrameLayout
    private lateinit var tabStrip: View
    private var bubbleSize = 0

    /** Estado de la burbuja: normal, fantasma (casi invisible en el lugar) o pestaña (pegada al borde). */
    private enum class BubbleState { NORMAL, GHOST, TAB }
    private var bubbleState = BubbleState.NORMAL
    /** Estados cuyo cartel de ayuda ya se mostró (una vez por estado y por sesión). */
    private val stateHintsShown = mutableSetOf<BubbleState>()
    /** Posición de la burbuja normal antes de esconderla (para volver al mismo lugar). */
    private var restoreX = 0
    private var restoreY = 0
    private var tabOnLeft = false

    // ---- Subtítulos ----
    private var subs: SubtitleOverlay? = null
    private val capture by lazy { ScreenCapture(this).also { c -> c.onStopped = { captureFgs = false } } }
    /** Pregunta "Mirá Ordis" que espera el permiso de captura. */
    private var pendingLook: String? = null
    /** El servicio corre con el tipo mediaProjection (después de aceptar la captura). */
    private var captureFgs = false
    /** Quién puso el subtítulo actual: la voz (se borra al cortar la voz) u otra cosa (micrófono, texto con tiempo). */
    private var subsFromVoice = false
    private var subsWatchJob: Job? = null

    // ---- Mantener la burbuja para hablar ----
    private var pttActive = false
    private var listenAnim: ValueAnimator? = null

    private var panel: View? = null          // panel actualmente agregado al WindowManager
    private var panelView: View? = null      // vista del panel (se crea una sola vez y conserva el chat)
    private lateinit var panelParams: WindowManager.LayoutParams
    private lateinit var messages: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var micBtn: Button
    private lateinit var voiceBtn: Button
    private var busy = false

    // Voz: se crean en el hilo principal (onCreate del servicio corre en el principal).
    private var voiceOut: VoiceOutput? = null
    private var voiceIn: VoiceInput? = null
    /** Modo "tocar para hablar": un toque corto deja escuchando hasta el próximo toque. */
    private var micTapMode = false
    private var micDownAt = 0L
    private var micIgnoreUp = false

    // ---- Charla de Ordis (lore) ----
    /** Última interacción del Operador con la burbuja o el panel (elapsedRealtime). */
    private var lastInteraction = 0L
    private var loreJob: Job? = null
    private var loreInFlight = false
    /** Último pedido de lore a Gemini (automático o manual): como mucho uno por intervalo. */
    private var lastLoreAttempt = 0L
    private var lastManualLore = 0L
    /** 1 normal; 2 tras un 429 (se duplica la espera hasta el próximo dato exitoso). */
    private var loreBackoff = 1
    // ---- Avisos en vivo ----
    private var liveJob: Job? = null
    private val pendingNotices = ArrayList<WorldWatch.Notice>()
    /** Última vez que Ordis habló solo (lore, aviso o recordatorio), en elapsedRealtime. */
    private var lastAutoSpeech = 0L
    private var pulseAnim: ValueAnimator? = null
    private var pulseJob: Job? = null

    private val brain by lazy {
        com.rimupixel.ordis.brain.OfficialNames.init(applicationContext)
        OrdisBrain({ Prefs.apiKey(applicationContext) }, { Prefs.model(applicationContext) })
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Persona.load(this)
        Thread { com.rimupixel.ordis.brain.OfficialNames.init(applicationContext) }.start()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        subs = SubtitleOverlay(this, wm)
        voiceOut = runCatching { VoiceOutput(this) }.getOrNull()
        voiceOut?.onSubtitle = { t -> onVoiceSubtitle(t) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_LORE_NOW) {
            if (bubble == null) {
                // El servicio no estaba andando: no levantamos la burbuja por esto.
                stopSelf()
                return START_NOT_STICKY
            }
            loreNow()
            return START_STICKY
        }
        if (intent?.action == ACTION_CAPTURE_RESULT) {
            onCaptureResult(intent)
            return START_STICKY
        }
        startInForeground()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (bubble == null) {
            try {
                addBubble()
            } catch (e: Exception) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        isRunning = true
        startLoreLoop()
        startLiveLoop()
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        hasMicType = false
        stopPulse()
        stopListenLook()
        subs?.hide()
        subs = null
        scope.cancel()
        loreJob = null
        liveJob = null
        voiceIn?.release()
        voiceIn = null
        voiceOut?.shutdown()
        voiceOut = null
        runCatching { capture.release() }
        hidePanel()
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        super.onDestroy()
    }

    // ---------- Notificación / foreground ----------

    private fun startInForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Burbuja de Ordis", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), piFlags)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_STOP), piFlags
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Ordis está activo")
            .setContentText("Tocá la burbuja para preguntar, Operador.")
            .setContentIntent(openApp)
            .addAction(0, "Detener", stop)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            // El tipo "microphone" sólo se puede pedir con RECORD_AUDIO concedido y la app en primer plano.
            // Si no se puede (ej. reinicio en segundo plano), seguimos sólo con specialUse: nunca crasheamos.
            val special = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                (if (captureFgs) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
            if (hasMicPermission()) {
                try {
                    startForeground(NOTIF_ID, notification, special or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                    hasMicType = true
                    return
                } catch (e: Exception) {
                    hasMicType = false
                }
            }
            startForeground(NOTIF_ID, notification, special)
            hasMicType = false
        } else {
            startForeground(NOTIF_ID, notification)
            hasMicType = hasMicPermission()
        }
    }

    private fun hasMicPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // ---------- Utilidades ----------

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private val overlayType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    /**
     * Tamaño REAL de la pantalla (con la zona de la cámara y las barras del sistema). displayMetrics
     * las descuenta, y en horizontal la burbuja/pestaña quedaba flotando lejos del borde.
     */
    private fun screenBounds(): Rect =
        if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds
        else {
            val m = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
            Rect(0, 0, m.widthPixels, m.heightPixels)
        }

    private fun screenWidth() = screenBounds().width()
    private fun screenHeight() = screenBounds().height()

    /** Que la ventana de la burbuja pueda llegar hasta el borde físico, aunque ahí esté la cámara. */
    private fun WindowManager.LayoutParams.allowCutout() {
        if (Build.VERSION.SDK_INT >= 30) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /** Al girar la pantalla, la pestaña vuelve a su borde y la burbuja no queda afuera. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val v = bubble ?: return
        when (bubbleState) {
            BubbleState.TAB -> {
                bubbleParams.x = if (tabOnLeft) 0 else screenWidth() - bubbleParams.width
                bubbleParams.y = bubbleParams.y.coerceIn(0, maxOf(0, screenHeight() - bubbleParams.height))
                restoreX = if (tabOnLeft) 0 else screenWidth() - bubbleSize
                restoreY = restoreY.coerceIn(0, maxOf(0, screenHeight() - bubbleSize))
            }
            BubbleState.GHOST -> {
                bubbleParams.x = bubbleParams.x.coerceIn(0, maxOf(0, screenWidth() - bubbleParams.width))
                bubbleParams.y = bubbleParams.y.coerceIn(0, maxOf(0, screenHeight() - bubbleParams.height))
                restoreX = restoreX.coerceIn(0, maxOf(0, screenWidth() - bubbleSize))
                restoreY = restoreY.coerceIn(0, maxOf(0, screenHeight() - bubbleSize))
            }
            BubbleState.NORMAL -> {
                val onLeft = bubbleParams.x + bubbleSize / 2 < screenWidth() / 2
                bubbleParams.x = if (onLeft) 0 else screenWidth() - bubbleSize
                bubbleParams.y = bubbleParams.y.coerceIn(0, maxOf(0, screenHeight() - bubbleSize))
            }
        }
        runCatching { wm.updateViewLayout(v, bubbleParams) }
    }

    // ---------- Burbuja ----------

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble() {
        val size = dp(58)
        bubbleSize = size
        val gold = ContextCompat.getColor(this, R.color.ordis_gold)
        bubbleRing = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ContextCompat.getColor(this@BubbleService, R.color.ordis_bg))
            setStroke(dp(2), gold)
        }
        bubbleIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_ordis)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = bubbleRing
        }
        // Pestaña: tirita fina pegada al borde (lo que se ve) dentro de una zona táctil un poco más ancha.
        tabStrip = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(3).toFloat()
                setColor(gold)
            }
        }
        tabView = FrameLayout(this).apply {
            addView(tabStrip, FrameLayout.LayoutParams(dp(5), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END))
            visibility = View.GONE
        }
        val view = FrameLayout(this).apply {
            addView(bubbleIcon, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(tabView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            elevation = dp(6).toFloat()
            contentDescription = "Ordis"
        }

        bubbleParams = WindowManager.LayoutParams(
            size, size, overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth() - size
            y = screenHeight() / 3
            allowCutout()
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false
        var holdFired = false
        val holdRunnable = Runnable {
            if (!dragging) {
                holdFired = true
                startPushToTalk(view)
            }
        }

        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    markInteraction()
                    startX = bubbleParams.x; startY = bubbleParams.y
                    touchX = ev.rawX; touchY = ev.rawY
                    dragging = false
                    holdFired = false
                    if (Prefs.pushToTalk(this)) view.postDelayed(holdRunnable, PTT_HOLD_MS)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (holdFired) return@setOnTouchListener true // hablando: no se arrastra
                    val dx = ev.rawX - touchX
                    val dy = ev.rawY - touchY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        view.removeCallbacks(holdRunnable)
                        if (bubbleState != BubbleState.NORMAL) {
                            // Arrastrar la pestaña o el fantasma lo vuelve a la burbuja normal bajo el dedo.
                            setBubbleState(BubbleState.NORMAL)
                            bubbleParams.x = (ev.rawX - size / 2f).toInt()
                            bubbleParams.y = (ev.rawY - size / 2f).toInt().coerceIn(0, maxOf(0, screenHeight() - size))
                            runCatching { wm.updateViewLayout(view, bubbleParams) }
                            startX = bubbleParams.x; startY = bubbleParams.y
                            touchX = ev.rawX; touchY = ev.rawY
                            return@setOnTouchListener true
                        }
                    }
                    if (dragging) {
                        bubbleParams.x = (startX + dx).toInt()
                        bubbleParams.y = (startY + dy).toInt().coerceIn(0, maxOf(0, screenHeight() - size))
                        runCatching { wm.updateViewLayout(view, bubbleParams) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    view.removeCallbacks(holdRunnable)
                    when {
                        holdFired -> stopPushToTalk()
                        dragging -> endDrag(view, size)
                        bubbleState != BubbleState.NORMAL -> setBubbleState(BubbleState.NORMAL)
                        else -> togglePanel()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.removeCallbacks(holdRunnable)
                    if (holdFired) stopPushToTalk()
                    else if (dragging) endDrag(view, size)
                    true
                }
                else -> false
            }
        }

        wm.addView(view, bubbleParams)
        bubble = view
    }

    /** Al soltar: si la empujaste más de la mitad fuera del borde queda como pestaña; si no, se pega al borde. */
    private fun endDrag(view: View, size: Int) {
        val x = bubbleParams.x
        when {
            x < -size / 2 -> { restoreX = 0; restoreY = bubbleParams.y; tabOnLeft = true; setBubbleState(BubbleState.TAB) }
            x > screenWidth() - size / 2 -> {
                restoreX = screenWidth() - size; restoreY = bubbleParams.y; tabOnLeft = false; setBubbleState(BubbleState.TAB)
            }
            else -> snapToEdge(view, size)
        }
    }

    private fun snapToEdge(view: View, size: Int) {
        val target = if (bubbleParams.x + size / 2 < screenWidth() / 2) 0 else screenWidth() - size
        ValueAnimator.ofInt(bubbleParams.x, target).apply {
            duration = 180
            addUpdateListener {
                if (bubble == null) return@addUpdateListener
                bubbleParams.x = it.animatedValue as Int
                runCatching { wm.updateViewLayout(view, bubbleParams) }
            }
            start()
        }
    }

    // ---------- Ocultar a Ordis ----------

    /** Botón «Ocultar» del panel: fantasma o pestaña según la app. */
    private fun hideBubble() {
        if (bubbleState != BubbleState.NORMAL) return
        restoreX = bubbleParams.x
        restoreY = bubbleParams.y
        if (Prefs.hideMode(this) == Prefs.HIDE_TAB) {
            tabOnLeft = bubbleParams.x + bubbleSize / 2 < screenWidth() / 2
            restoreX = if (tabOnLeft) 0 else screenWidth() - bubbleSize
            setBubbleState(BubbleState.TAB)
        } else {
            setBubbleState(BubbleState.GHOST)
        }
    }

    /**
     * Cambia el tamaño/aspecto de la ventana de la burbuja. Fantasma y pestaña usan ventanas más chicas
     * que la burbuja, así bloquean la menor superficie posible del juego.
     */
    private fun setBubbleState(state: BubbleState) {
        val v = bubble ?: return
        if (state == bubbleState) return
        stopPulse()
        val size = bubbleSize
        when (state) {
            BubbleState.NORMAL -> {
                bubbleParams.width = size; bubbleParams.height = size
                bubbleParams.x = restoreX; bubbleParams.y = restoreY
                bubbleIcon.visibility = View.VISIBLE
                tabView.visibility = View.GONE
            }
            BubbleState.GHOST -> {
                val g = dp(44)
                bubbleParams.width = g; bubbleParams.height = g
                bubbleParams.x = restoreX + (size - g) / 2
                bubbleParams.y = restoreY + (size - g) / 2
                bubbleIcon.visibility = View.VISIBLE
                tabView.visibility = View.GONE
            }
            BubbleState.TAB -> {
                val w = dp(16); val h = dp(56)
                (tabStrip.layoutParams as FrameLayout.LayoutParams).gravity = if (tabOnLeft) Gravity.START else Gravity.END
                tabStrip.requestLayout()
                bubbleParams.width = w; bubbleParams.height = h
                bubbleParams.x = if (tabOnLeft) 0 else screenWidth() - w
                bubbleParams.y = (restoreY + (size - h) / 2).coerceIn(0, maxOf(0, screenHeight() - h))
                bubbleIcon.visibility = View.GONE
                tabView.visibility = View.VISIBLE
                // Que el gesto "Atrás" del borde no se coma el toque sobre la pestaña.
                if (Build.VERSION.SDK_INT >= 29) runCatching {
                    tabView.systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
                }
            }
        }
        bubbleState = state
        v.alpha = baseAlpha()
        runCatching { wm.updateViewLayout(v, bubbleParams) }
        if (state != BubbleState.NORMAL && stateHintsShown.add(state)) toast(
            if (state == BubbleState.GHOST) "Ordis en modo fantasma: tocá el mismo lugar para verlo. Mantené para hablarle."
            else "Ordis quedó como pestaña en el borde: tocala o arrastrala para sacarlo."
        )
    }

    private fun baseAlpha(): Float = when {
        pttActive || voiceIn?.isListening == true -> 1f
        bubbleState == BubbleState.GHOST -> GHOST_ALPHA
        bubbleState == BubbleState.TAB -> 0.6f
        else -> 1f
    }

    // ---------- Mantener la burbuja para hablar ----------

    private fun startPushToTalk(view: View) {
        markInteraction()
        if (busy) {
            showSubtitleTimed("Ordis todavía está respondiendo, Operador…", 2_500L)
            return
        }
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        stopPulse()
        if (panelView == null) panelView = buildPanel()
        pttActive = true
        if (!startListening()) {
            pttActive = false
            return
        }
        showPttSubtitle("🎤 Te escucho, Operador… soltá para enviar")
    }

    private fun stopPushToTalk() {
        markInteraction()
        val vin = voiceIn
        if (vin != null && vin.isListening) vin.stop() // el resultado llega por onFinal → send()
        else pttActive = false
        bubble?.alpha = baseAlpha()
    }

    /** Feedback mientras escucha: aro cian que late. */
    private fun setListenLook(listening: Boolean) {
        val v = bubble ?: return
        if (!listening) { stopListenLook(); return }
        stopPulse()
        bubbleRing.setStroke(dp(4), ContextCompat.getColor(this, R.color.ordis_accent))
        v.alpha = 1f
        listenAnim?.cancel()
        listenAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val f = it.animatedValue as Float
                v.scaleX = 1f + 0.12f * f
                v.scaleY = 1f + 0.12f * f
            }
            start()
        }
    }

    private fun stopListenLook() {
        listenAnim?.cancel()
        listenAnim = null
        if (::bubbleRing.isInitialized) bubbleRing.setStroke(dp(2), ContextCompat.getColor(this, R.color.ordis_gold))
        bubble?.let { b -> b.scaleX = 1f; b.scaleY = 1f; b.alpha = baseAlpha() }
    }

    // ---------- Subtítulos ----------

    private fun subsAllowed() = Prefs.subtitlesEnabled(this) && panel == null

    /** La voz empezó una oración (o se cortó: null). */
    private fun onVoiceSubtitle(text: String?) {
        val o = subs ?: return
        if (text == null) {
            if (subsFromVoice) { o.hide(); subsFromVoice = false }
            return
        }
        if (!subsAllowed()) return
        o.show(text)
        subsFromVoice = true
        watchVoiceForSubs()
    }

    /** Borra el subtítulo un rato después de que Ordis se calla. */
    private fun watchVoiceForSubs() {
        if (subsWatchJob?.isActive == true) return
        subsWatchJob = scope.launch {
            var quiet = 0
            while (isActive) {
                delay(300L)
                if (!subsFromVoice) break
                quiet = if (voiceOut?.isSpeaking == true) 0 else quiet + 1
                if (quiet >= 2) { subs?.hideSoon(1_200L); break }
            }
        }
    }

    private fun showPttSubtitle(text: String, autoHideMs: Long = 0L) {
        if (!Prefs.subtitlesEnabled(this) || panel != null) return
        subsFromVoice = false
        subs?.show(text, autoHideMs, accent = true)
    }

    /** Texto que no se dice en voz alta (voz apagada, avisos): se muestra un tiempo y se va. */
    private fun showSubtitleTimed(raw: String, ms: Long = SubtitleOverlay.readingMs(raw)) {
        val text = Persona.adapt(raw)
        if (!subsAllowed()) { if (panel == null && text.length <= 140) toast(text); return }
        subsFromVoice = false
        subs?.show(text, ms)
    }

    // ---------- Panel de chat ----------

    private fun togglePanel() {
        markInteraction()
        stopPulse()
        subs?.hide()
        subsFromVoice = false
        if (panel == null) showPanel() else hidePanel()
    }

    private fun showPanel() {
        if (panel != null) return
        // Si se cambió de personalidad en Ajustes, el panel se arma de nuevo con el nombre y el saludo nuevos.
        if (Persona.load(this) != builtLotus) panelView = null
        val view = panelView ?: buildPanel().also { panelView = it }
        try {
            wm.addView(view, panelParams)
            panel = view
        } catch (e: Exception) {
            panel = null
            return
        }
        // Abrimos las conexiones TLS mientras el Operador escribe.
        runCatching { Http.prewarm() }
        if (messages.childCount == 0) {
            addMessage(
                if (Prefs.apiKey(this).isBlank())
                    Persona.adapt("Operador... Ordis necesita una API key de Gemini. Abrí la app y guardala, por favor.")
                else
                    Persona.greeting,
                fromUser = false
            )
        }
        input.requestFocus()
        input.postDelayed({
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 150)
    }

    /** Personalidad con la que se armó el panel actual. */
    private var builtLotus = false

    private fun buildPanel(): View {
        builtLotus = Persona.lotus
        val accent = ContextCompat.getColor(this, R.color.ordis_accent)
        val gold = ContextCompat.getColor(this, R.color.ordis_gold)
        val textColor = ContextCompat.getColor(this, R.color.ordis_text)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(ContextCompat.getColor(this@BubbleService, R.color.ordis_panel))
                setStroke(dp(1), accent)
            }
        }

        // Encabezado
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = Persona.header
            setTextColor(gold)
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        voiceBtn = headerButton(voiceLabel()) {
            val on = !Prefs.voiceEnabled(this)
            Prefs.setVoiceEnabled(this, on)
            if (!on) voiceOut?.stop()
            voiceBtn.text = voiceLabel()
        }
        voiceBtn.contentDescription = "Voz de Ordis"
        header.addView(voiceBtn)
        header.addView(headerButton("Limpiar") {
            voiceOut?.stop()
            voiceIn?.cancel()
            brain.reset()
            messages.removeAllViews()
            addMessage("Memoria de la conversación borrada. ¿En qué más puedo ayudar, Operador?", fromUser = false)
        })
        header.addView(headerButton("Ocultar") {
            hidePanel()
            hideBubble()
        }.apply { contentDescription = "Ocultar a Ordis" })
        header.addView(headerButton("Apagar") {
            voiceOut?.stop()
            stopSelf()
        })
        header.addView(headerButton("✕") {
            voiceOut?.stop()
            hidePanel()
        })
        root.addView(header)

        // Mensajes
        messages = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(messages)
        }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Entrada
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        input = EditText(this).apply {
            hint = Persona.hint
            setTextColor(textColor)
            setHintTextColor(Color.argb(140, 230, 244, 247))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 3
            doAfterTextChanged { markInteraction() }
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_SEND ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                ) {
                    send(); true
                } else false
            }
        }
        inputRow.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        sendBtn = Button(this).apply {
            text = "Enviar"
            isAllCaps = false
            setOnClickListener { send() }
        }
        inputRow.addView(sendBtn)
        micBtn = Button(this).apply {
            text = "🎤"
            contentDescription = "Hablar (mantener apretado)"
            minWidth = 0
            minimumWidth = dp(48)
            setOnTouchListener { v, ev -> onMicTouch(v, ev) }
        }
        inputRow.addView(micBtn)
        root.addView(inputRow)

        // Contenedor que cierra el panel con la tecla Atrás
        val container = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    voiceOut?.stop()
                    hidePanel(); return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        container.addView(root)

        val w = (screenWidth() * 0.92f).toInt()
        val h = (screenHeight() * 0.55f).toInt()
        panelParams = WindowManager.LayoutParams(
            w, h, overlayType,
            // Enfocable (sin FLAG_NOT_FOCUSABLE) para que funcione el teclado;
            // NOT_TOUCH_MODAL deja pasar los toques fuera del panel al juego.
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(40)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        }

        return container
    }

    private fun hidePanel() {
        val p = panel ?: return
        voiceIn?.cancel()
        runCatching {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(p.windowToken, 0)
        }
        runCatching { wm.removeView(p) }
        panel = null
    }

    private fun addMessage(text: String, fromUser: Boolean): TextView {
        val tv = TextView(this).apply {
            this.text = if (fromUser) text else OrdisText.forDisplay(Persona.adapt(text))
            setTextIsSelectable(true)
            textSize = 14f
            setTextColor(if (fromUser) Color.BLACK else ContextCompat.getColor(this@BubbleService, R.color.ordis_text))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(
                    if (fromUser) ContextCompat.getColor(this@BubbleService, R.color.ordis_accent)
                    else Color.argb(255, 30, 48, 66)
                )
            }
        }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(6)
            gravity = if (fromUser) Gravity.END else Gravity.START
            if (fromUser) leftMargin = dp(40) else rightMargin = dp(40)
        }
        messages.addView(tv, lp)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        return tv
    }

    /** Fin de oración: . ! ? … (con cierres opcionales como * " ») seguido de espacio, o un salto de línea. */
    private val sentenceEnd = Regex("[.!?…]+[*\"»)\\]]*\\s+|\\n+")

    private fun send(override: String? = null) {
        Persona.load(this)
        markInteraction()
        if (busy) return
        val q = (override ?: input.text.toString()).trim()
        if (q.isEmpty()) return
        input.setText("")
        // «Mirá Ordis»: captura de pantalla + pregunta.
        val lookMatch = LOOK_CMD.find(q)
        val look = lookMatch != null
        val lookQuestion = if (look) q.substring(lookMatch!!.range.last + 1).trim()
            .ifBlank { "¿Qué ves en mi pantalla y qué me recomendás?" } else q
        if (look && !OrdisEyeService.isOn && Build.VERSION.SDK_INT >= 30) {
            addMessage(q, fromUser = true)
            addMessage("Operador, para mirar tu pantalla activá «Ordis: Mirá Ordis» en Accesibilidad (una sola vez y queda). Si aparece bloqueado, andá a Info de la app de Ordis, tocá los tres puntos y «Permitir configuración restringida». Después repetí el pedido.", fromUser = false)
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                toast("Abrí Ajustes > Accesibilidad > Ordis: Mirá Ordis.")
            }
            return
        }
        if (look && !OrdisEyeService.isOn && !capture.isActive) {
            pendingLook = q
            addMessage(q, fromUser = true)
            addMessage("Operador, Ordis necesita permiso para ver tu pantalla. Elegí «Pantalla completa» y tocá Iniciar; se pide una vez por sesión.", fromUser = false)
            try {
                startActivity(Intent(this, CaptureConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } catch (e: Exception) {
                pendingLook = null
                toast("No se pudo pedir el permiso de captura.")
            }
            return
        }
        if (override == null || !look) addMessage(q, fromUser = true)
        val pending = addMessage(Persona.thinking, fromUser = false)
        busy = true
        sendBtn.isEnabled = false
        voiceOut?.stop()

        // Estado del streaming (sólo se toca en el hilo principal).
        var spokenUpTo = 0
        var spokeAny = false
        var lastText = ""
        fun canSpeak() = Prefs.voiceEnabled(this@BubbleService) && voiceIn?.isListening != true
        fun speakUpTo(text: String, end: Int) {
            if (end <= spokenUpTo) return
            val piece = text.substring(spokenUpTo, end)
            spokenUpTo = end
            if (piece.isBlank() || !canSpeak()) return
            voiceOut?.speakSentence(piece, flush = !spokeAny)
            spokeAny = true
        }
        fun onPartialMain(acc: String) {
            if (!busy) return
            lastText = acc
            pending.text = OrdisText.forDisplay(acc)
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            // Leemos cada oración completa apenas llega.
            var end = spokenUpTo
            for (m in sentenceEnd.findAll(acc, spokenUpTo)) end = m.range.last + 1
            speakUpTo(acc, end)
        }

        scope.launch {
            val reply = try {
                val image = if (look) {
                    pending.text = Persona.looking
                    grabScreen()
                } else null
                if (look && image == null) {
                    OrdisBrain.Reply("Operador, Ordis no pudo ver la pantalla. Intentá de nuevo; si sigue, cerrá y abrí la burbuja para dar el permiso otra vez.")
                } else {
                    if (look) pending.text = Persona.thinking
                    brain.ask(lookQuestion, image) { acc -> pending.post { onPartialMain(acc) } }
                }
            } catch (e: Exception) {
                OrdisBrain.Reply("Ordis tuvo un error: ${e.message ?: e.javaClass.simpleName}")
            }
            // Algún pedazo puede seguir encolado en post(): con busy=false se ignora y acá queda el texto final.
            val answer = if (reply.ok) reply.text else Persona.adapt(reply.text)
            pending.text = OrdisText.forDisplay(answer)
            busy = false
            sendBtn.isEnabled = true
            if (answer.startsWith(lastText.take(spokenUpTo))) {
                speakUpTo(answer, answer.length) // resto final (o todo, si no hubo streaming)
            } else if (!spokeAny && canSpeak()) {
                voiceOut?.speak(answer)
                spokeAny = true
            }
            if (!spokeAny && panel == null) showSubtitleTimed(OrdisText.forSpeech(answer))
            if (reply.offers.isNotEmpty()) {
                reply.offers.forEach { addOfferCard(it) }
                // Con el panel cerrado (mantener para hablar), el mensaje del más barato queda copiado.
                if (panel == null) copyWhisper(reply.offers.first())
            }
            if (Prefs.showTimings(this@BubbleService)) reply.timingLine()?.let { addTimingLine(it) }
            reply.timingLine()?.let { Log.i("OrdisTiming", it) }
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    /** Oculta todo lo de Ordis, saca la captura y lo vuelve a mostrar. */
    private suspend fun grabScreen(): ByteArray? {
        val views = listOfNotNull(bubble, panel)
        val before = views.map { it.visibility }
        views.forEach { it.visibility = View.INVISIBLE }
        subs?.setHidden(true)
        return try {
            kotlinx.coroutines.delay(180)
            if (OrdisEyeService.isOn) OrdisEyeService.grab() else capture.grab()
        } finally {
            views.forEachIndexed { i, v -> v.visibility = before[i] }
            subs?.setHidden(false)
        }
    }

    private fun onCaptureResult(intent: Intent) {
        val code = intent.getIntExtra(EXTRA_CODE, 0)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            else intent.getParcelableExtra(EXTRA_DATA)
        val q = pendingLook
        pendingLook = null
        if (code == android.app.Activity.RESULT_OK && data != null) {
            captureFgs = true
            try { startInForeground() } catch (e: Exception) { captureFgs = false }
            val ok = captureFgs && capture.start(code, data)
            if (!ok) {
                captureFgs = false
                startInForeground()
                if (panelView != null) addMessage("Operador, no pude activar la captura de pantalla en este teléfono.", fromUser = false)
                else toast("No pude activar la captura de pantalla.")
                return
            }
            if (q != null) send(q)
        } else {
            startInForeground()
            if (q != null) {
                if (panelView != null) addMessage("Sin permiso, Ordis no puede mirar la pantalla. Cuando quieras, decí «Mirá Ordis» de nuevo.", fromUser = false)
                else toast("Sin permiso de captura.")
            }
        }
    }

    /** Tarjeta con el vendedor más barato de warframe.market y un botón para copiar el mensaje de compra. */
    private fun addOfferCard(offer: com.rimupixel.ordis.brain.Market.Offer) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(6), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.argb(255, 22, 38, 54))
                setStroke(dp(1), ContextCompat.getColor(this@BubbleService, R.color.ordis_gold))
            }
        }
        row.addView(TextView(this).apply {
            text = "🛒 ${offer.itemEs}\n${offer.seller} · ${offer.platinum} p · ${if (offer.ingame) "en el juego" else "en línea"}"
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@BubbleService, R.color.ordis_text))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(headerButton("📋 Copiar") { copyWhisper(offer) })
        messages.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6); rightMargin = dp(40) })
    }

    private fun copyWhisper(offer: com.rimupixel.ordis.brain.Market.Offer) {
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("warframe.market", offer.whisper))
            toast("Copiado: mensaje para ${offer.seller} (${offer.platinum} p). Pegalo en el chat del juego.")
        }.onFailure { toast("No se pudo copiar el mensaje.") }
    }

    /** Línea chica y gris debajo de la respuesta de Ordis. */
    private fun addTimingLine(text: String) {
        val tv = TextView(this).apply {
            this.text = text
            textSize = 11f
            setTextColor(Color.argb(170, 180, 190, 200))
            setPadding(dp(10), dp(2), dp(10), 0)
        }
        messages.addView(
            tv,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.START }
        )
    }

    // ---------- Voz ----------

    private fun voiceLabel() = if (Prefs.voiceEnabled(this)) "🔊 Voz" else "🔇 Voz"

    private fun headerButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 12f
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(8), paddingTop, dp(8), paddingBottom)
        setOnClickListener { markInteraction(); onClick() }
    }

    /** Mantener apretado para hablar; un toque corto deja el micrófono abierto hasta tocar de nuevo. */
    private fun onMicTouch(v: View, ev: MotionEvent): Boolean {
        markInteraction()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val vin = voiceIn
                if (vin != null && vin.isListening) {
                    // Segundo toque en modo "tocar": terminar.
                    vin.stop()
                    micIgnoreUp = true
                    return true
                }
                micIgnoreUp = false
                micTapMode = false
                micDownAt = SystemClock.uptimeMillis()
                if (!startListening()) micIgnoreUp = true
            }
            MotionEvent.ACTION_UP -> {
                if (micIgnoreUp) { micIgnoreUp = false; return true }
                val held = SystemClock.uptimeMillis() - micDownAt
                if (held >= HOLD_THRESHOLD_MS) {
                    voiceIn?.stop() // soltó: mandamos lo dicho
                } else {
                    micTapMode = true // toque corto: sigue escuchando
                    toast("Te escucho, Operador. Tocá 🎤 de nuevo para terminar.")
                }
                v.performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (!micIgnoreUp && !micTapMode) voiceIn?.stop()
            }
        }
        return true
    }

    /** Devuelve true si empezó a escuchar. */
    private fun startListening(): Boolean {
        voiceOut?.stop()
        if (!hasMicPermission()) {
            notifyUser("Operador, Ordis no tiene permiso para usar el micrófono. Abrí la app Ordis y tocá «Dar permiso de micrófono».")
            return false
        }
        if (Build.VERSION.SDK_INT >= 34 && !hasMicType) {
            // Intentamos sumar el tipo "microphone" al servicio; si Android no lo deja, avisamos.
            runCatching { startInForeground() }
            if (!hasMicType) toast("Si el micrófono no responde, abrí la app Ordis un momento y volvé.")
        }
        val vin = voiceIn ?: VoiceInput(
            this,
            onPartial = { t0 ->
                val t = SpeechFix.apply(t0)
                input.setText(t); input.setSelection(input.text.length)
                if (pttActive) showPttSubtitle("🎤 $t")
            },
            onFinal = { t0 ->
                val t = SpeechFix.apply(t0)
                if (t.isNotBlank()) input.setText(t)
                micTapMode = false
                val wasPtt = pttActive
                pttActive = false
                bubble?.alpha = baseAlpha()
                val q = input.text.toString().trim()
                if (wasPtt) {
                    if (q.isNotEmpty()) showPttSubtitle("Vos: $q", autoHideMs = 20_000L)
                    else showPttSubtitle("No te escuché bien, Operador.", autoHideMs = 2_500L)
                }
                if (q.isNotEmpty()) send()
            },
            onError = { msg ->
                micTapMode = false
                val wasPtt = pttActive
                pttActive = false
                bubble?.alpha = baseAlpha()
                if (msg != null) {
                    if (wasPtt && Prefs.subtitlesEnabled(this) && panel == null) showPttSubtitle(msg, autoHideMs = 2_500L)
                    else toast(msg)
                } else if (wasPtt) subs?.hide()
            },
            onStateChange = { listening -> updateMicButton(listening); setListenLook(listening) },
        ).also { voiceIn = it }
        if (!vin.isAvailable()) {
            notifyUser("Operador, este teléfono no tiene un servicio de reconocimiento de voz disponible. Instalá o activá la app de Google.")
            return false
        }
        vin.start()
        return vin.isListening
    }

    /** Mensaje en el chat; con el panel cerrado también se ve (subtítulo o toast). */
    private fun notifyUser(text: String) {
        addMessage(text, fromUser = false)
        if (panel == null) showSubtitleTimed(text)
    }

    private fun updateMicButton(listening: Boolean) {
        if (!::micBtn.isInitialized) return
        micBtn.text = if (listening) "⏺" else "🎤"
        if (listening) input.hint = "Escuchando…" else input.hint = Persona.hint
    }

    // ---------- Charla de Ordis (lore) ----------

    private fun markInteraction() {
        lastInteraction = SystemClock.elapsedRealtime()
    }

    private fun loreIntervalMs(): Long = Prefs.loreIntervalMin(this) * 60_000L * loreBackoff

    /**
     * Temporizador: revisa cada 30 s como mucho (así un cambio de intervalo en la app se nota),
     * y dispara cuando pasó un intervalo desde el último pedido. Si algo lo impide, reintenta en 60 s.
     */
    private fun startLoreLoop() {
        if (loreJob?.isActive == true) return
        loreJob = scope.launch {
            lastLoreAttempt = SystemClock.elapsedRealtime() // el primer dato llega después de un intervalo
            var retryAt = 0L
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                if (!Prefs.loreEnabled(this@BubbleService) || Prefs.apiKey(this@BubbleService).isBlank()) {
                    // Apagada (o sin key): al prenderla espera un intervalo completo.
                    lastLoreAttempt = now
                    retryAt = 0L
                    delay(30_000L)
                    continue
                }
                val due = maxOf(lastLoreAttempt + loreIntervalMs(), retryAt)
                if (now < due) {
                    delay(minOf(due - now, 30_000L))
                    continue
                }
                val why = loreBlocker()
                if (why != null) {
                    Log.i("OrdisLore", "dato postergado: $why")
                    retryAt = now + LORE_RETRY_MS
                    continue
                }
                retryAt = 0L
                runLore(manual = false)
            }
        }
    }

    /** Motivo para postergar el dato automático, o null si se puede hablar. */
    private fun loreBlocker(): String? {
        val now = SystemClock.elapsedRealtime()
        return when {
            loreInFlight -> "ya hay un dato en camino"
            now - lastAutoSpeech < AUTO_GAP_MS -> "Ordis acaba de decir otra cosa"
            pendingNotices.isNotEmpty() -> "hay avisos en vivo esperando"
            busy -> "pregunta en curso"
            voiceIn?.isListening == true -> "micrófono escuchando"
            voiceOut?.isSpeaking == true -> "Ordis está hablando"
            now - lastInteraction < LORE_QUIET_MS -> "interacción reciente"
            else -> null
        }
    }

    /** Botón «Contame algo ahora» de la app. */
    private fun loreNow() {
        val now = SystemClock.elapsedRealtime()
        when {
            Prefs.apiKey(this).isBlank() -> toast("Ordis necesita una API key de Gemini para contar datos.")
            loreInFlight -> toast("Ordis ya está buscando un dato, Operador…")
            busy -> toast("Ordis está respondiendo una pregunta; probá en un momento.")
            now - lastManualLore < LORE_MANUAL_MIN_GAP_MS -> toast("Un segundo, Operador: Ordis está ordenando sus bancos de memoria.")
            else -> {
                lastManualLore = now
                toast("Ordis está revisando sus bancos de memoria…")
                scope.launch { runLore(manual = true) }
            }
        }
    }

    /** Un pedido de lore (una sola llamada a Gemini como mucho). */
    private suspend fun runLore(manual: Boolean) {
        if (loreInFlight) return
        loreInFlight = true
        val started = SystemClock.elapsedRealtime()
        lastLoreAttempt = started
        try {
            val result = OrdisLore.generate(
                Prefs.apiKey(this), Prefs.model(this), Prefs.loreRecent(this)
            )
            when (result) {
                is OrdisLore.Result.Line -> {
                    loreBackoff = 1
                    Prefs.addLoreRecent(this, result.title)
                    // Si mientras tanto el Operador empezó a usar a Ordis, el dato automático se descarta.
                    val interrupted = busy || voiceIn?.isListening == true || lastInteraction > started
                    if (!manual && interrupted) {
                        Log.i("OrdisLore", "dato descartado: el Operador está usando a Ordis")
                    } else {
                        Log.i("OrdisLore", "dato de «${result.title}»")
                        showLore(result.text)
                    }
                }
                OrdisLore.Result.RateLimited -> {
                    loreBackoff = 2
                    if (manual) toast("Se alcanzó el límite gratuito de Gemini; Ordis va a esperar más entre datos.")
                }
                is OrdisLore.Result.Skip -> {
                    Log.i("OrdisLore", "dato omitido: ${result.reason}")
                    if (manual) toast("Ordis no encontró un dato esta vez. Probá de nuevo en un rato.")
                }
            }
        } finally {
            loreInFlight = false
        }
    }

    /** Muestra el dato en el chat (con 📜, no se lee el ícono) y lo dice en voz alta si la voz está activa. */
    private fun showLore(text: String) {
        lastAutoSpeech = SystemClock.elapsedRealtime()
        if (panelView == null) panelView = buildPanel()
        addMessage("📜 $text", fromUser = false)
        val speak = Prefs.voiceEnabled(this) && voiceIn?.isListening != true && !busy
        if (speak) voiceOut?.speak(text)
        else if (panel == null) showSubtitleTimed("📜 " + OrdisText.forSpeech(text))
        if (panel == null && bubbleState == BubbleState.NORMAL) pulseBubble(whileSpeaking = speak)
    }

    /** Late la burbuja (escala y transparencia) mientras Ordis habla con el panel cerrado. */
    private fun pulseBubble(whileSpeaking: Boolean) {
        val v = bubble ?: return
        stopPulse()
        pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 450
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val f = it.animatedValue as Float
                v.scaleX = 1f - 0.14f * f
                v.scaleY = 1f - 0.14f * f
                v.alpha = 1f - 0.4f * f
            }
            start()
        }
        pulseJob = scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            delay(3_000L) // mínimo (y margen para que arranque la voz)
            while (whileSpeaking && voiceOut?.isSpeaking == true && SystemClock.elapsedRealtime() - t0 < 45_000L) {
                delay(250L)
            }
            pulseAnim?.cancel()
            pulseAnim = null
            bubble?.let { b -> b.scaleX = 1f; b.scaleY = 1f; b.alpha = baseAlpha() }
        }
    }

    private fun stopPulse() {
        pulseJob?.cancel()
        pulseJob = null
        pulseAnim?.cancel()
        pulseAnim = null
        if (listenAnim != null) return // el aro de "escuchando" manda
        bubble?.let { b -> b.scaleX = 1f; b.scaleY = 1f; b.alpha = baseAlpha() }
    }

    // ---------- Avisos en vivo (warframestat) y recordatorio de reinicio ----------

    /**
     * Revisa el estado del mundo cada 10 min (siempre, con la burbuja activa) y guarda lo nuevo.
     * Lo dice cuando el Operador no está escribiendo ni hablando, y separado del lore.
     * Cada cosa va en su try: un error de red o de datos nunca tira la burbuja.
     */
    private fun startLiveLoop() {
        if (liveJob?.isActive == true) return
        liveJob = scope.launch {
            // Al arrancar, un rato de silencio antes de hablar solo.
            lastAutoSpeech = SystemClock.elapsedRealtime()
            var nextCheck = 0L
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                val ctx = this@BubbleService
                if (Prefs.liveEnabled(ctx) && now >= nextCheck) {
                    nextCheck = now + if (runCatching { checkWorld() }.onFailure {
                            Log.w("OrdisLive", "no se pudo revisar el estado del mundo: ${it.message}")
                        }.isSuccess) LIVE_CHECK_MS else LIVE_RETRY_MS
                }
                if (!Prefs.liveEnabled(ctx)) pendingNotices.clear()
                runCatching { announcePending() }.onFailure { Log.w("OrdisLive", "aviso fallido: ${it.message}") }
                runCatching { maybeResetReminder() }.onFailure { Log.w("OrdisLive", "recordatorio fallido: ${it.message}") }
                delay(20_000L)
            }
        }
    }

    private suspend fun checkWorld() {
        val root = withContext(Dispatchers.IO) { WorldWatch.fetch() }
        val enabled = listOf(
            WorldWatch.BARO, WorldWatch.ALERTS, WorldWatch.INVASIONS, WorldWatch.TESHIN,
            WorldWatch.ARCHON, WorldWatch.EVENTS, WorldWatch.CETUS_NIGHT, WorldWatch.SP_FISSURES,
            WorldWatch.FORTUNA_WARM, WorldWatch.DEIMOS_CYCLE
        ).filter { Prefs.liveType(this, it) }.toSet()
        val nowMs = System.currentTimeMillis()
        val result = WorldWatch.scan(root, enabled, nowMs)
        val firstEver = !Prefs.hasLiveSeen(this)
        val seen = Prefs.liveSeen(this)
        seen.entries.removeAll { it.value < nowMs - 3_600_000L }
        if (!firstEver) {
            for (n in result.notices) {
                if (n.key !in seen && pendingNotices.none { it.key == n.key }) pendingNotices += n
            }
        }
        // Todo lo vigente queda como visto (también lo de tipos apagados: al prenderlos no llueven avisos viejos).
        seen.putAll(result.activeKeys)
        Prefs.setLiveSeen(this, seen)
        Log.i("OrdisLive", "revisado: ${result.notices.size} vigentes, ${pendingNotices.size} por avisar" +
            if (firstEver) " (primera vez: sólo se memorizan)" else "")
    }

    /** Motivo para no hablar solo ahora, o null si se puede. */
    private fun autoBlocker(): String? {
        val now = SystemClock.elapsedRealtime()
        return when {
            busy -> "pregunta en curso"
            loreInFlight -> "hay un dato de lore en camino"
            voiceIn?.isListening == true -> "micrófono escuchando"
            voiceOut?.isSpeaking == true -> "Ordis está hablando"
            now - lastInteraction < LORE_QUIET_MS -> "interacción reciente"
            now - lastAutoSpeech < AUTO_GAP_MS -> "Ordis acaba de decir otra cosa"
            else -> null
        }
    }

    private fun announcePending() {
        val nowMs = System.currentTimeMillis()
        pendingNotices.removeAll { it.expiresAt in 1..(nowMs + 60_000L) }
        if (pendingNotices.isEmpty() || autoBlocker() != null) return
        val batch = pendingNotices.toList()
        pendingNotices.clear()
        val spoken = batch.take(LIVE_MAX_SPOKEN)
        val rest = batch.drop(LIVE_MAX_SPOKEN)
        if (panelView == null) panelView = buildPanel()
        rest.forEach { addMessage("📡 ${it.text()}", fromUser = false) }
        var text = spoken.joinToString(" ") { it.text() }
        if (rest.isNotEmpty()) text += " Hay ${rest.size} ${if (rest.size == 1) "aviso más" else "avisos más"} en el chat."
        showAuto("📡", text)
    }

    private fun maybeResetReminder() {
        if (!Prefs.resetReminder(this)) return
        val nowMs = System.currentTimeMillis()
        val every = Prefs.resetHours(this) * 3_600_000L
        if (nowMs - Prefs.resetLast(this) < every) return
        if (pendingNotices.isNotEmpty() || autoBlocker() != null) return
        Prefs.setResetLast(this, nowMs)
        showAuto("⏰", WorldWatch.resetReminder(nowMs))
    }

    /** Dice algo por iniciativa propia: al chat con su ícono, en voz si está prendida, si no en subtítulo. */
    private fun showAuto(icon: String, raw: String) {
        val text = Persona.adapt(raw)
        lastAutoSpeech = SystemClock.elapsedRealtime()
        if (panelView == null) panelView = buildPanel()
        addMessage("$icon $text", fromUser = false)
        val speak = Prefs.voiceEnabled(this) && voiceIn?.isListening != true && !busy
        if (speak) voiceOut?.speak(text)
        else if (panel == null) showSubtitleTimed("$icon " + OrdisText.forSpeech(text))
        if (panel == null && bubbleState == BubbleState.NORMAL) pulseBubble(whileSpeaking = speak)
    }

    private fun toast(msg: String) {
        runCatching { Toast.makeText(this, Persona.adapt(msg), Toast.LENGTH_SHORT).show() }
    }
}
