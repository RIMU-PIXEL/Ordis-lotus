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
import androidx.core.content.ContextCompat
import com.rimupixel.ordis.brain.Http
import com.rimupixel.ordis.brain.OrdisBrain
import com.rimupixel.ordis.voice.VoiceInput
import com.rimupixel.ordis.voice.VoiceOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
        private const val HOLD_THRESHOLD_MS = 400L
        private const val CHANNEL_ID = "ordis_bubble"
        private const val NOTIF_ID = 1
    }

    private lateinit var wm: WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var bubble: View? = null
    private lateinit var bubbleParams: WindowManager.LayoutParams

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

    private val brain by lazy {
        OrdisBrain({ Prefs.apiKey(applicationContext) }, { Prefs.model(applicationContext) })
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        voiceOut = runCatching { VoiceOutput(this) }.getOrNull()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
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
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        hasMicType = false
        scope.cancel()
        voiceIn?.release()
        voiceIn = null
        voiceOut?.shutdown()
        voiceOut = null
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
            val special = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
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

    private fun screenWidth() = resources.displayMetrics.widthPixels
    private fun screenHeight() = resources.displayMetrics.heightPixels

    // ---------- Burbuja ----------

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble() {
        val size = dp(58)
        val view = ImageView(this).apply {
            setImageResource(R.drawable.ic_ordis)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(this@BubbleService, R.color.ordis_bg))
                setStroke(dp(2), ContextCompat.getColor(this@BubbleService, R.color.ordis_gold))
            }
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
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false

        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = bubbleParams.x; startY = bubbleParams.y
                    touchX = ev.rawX; touchY = ev.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - touchX
                    val dy = ev.rawY - touchY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        bubbleParams.x = (startX + dx).toInt()
                        bubbleParams.y = (startY + dy).toInt().coerceIn(0, maxOf(0, screenHeight() - size))
                        runCatching { wm.updateViewLayout(view, bubbleParams) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) snapToEdge(view, size) else togglePanel()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) snapToEdge(view, size)
                    true
                }
                else -> false
            }
        }

        wm.addView(view, bubbleParams)
        bubble = view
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

    // ---------- Panel de chat ----------

    private fun togglePanel() {
        if (panel == null) showPanel() else hidePanel()
    }

    private fun showPanel() {
        if (panel != null) return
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
                    "Operador... Ordis necesita una API key de Gemini. Abrí la app y guardala, por favor."
                else
                    "¡Operador! Ordis está encantado de verte. ¿Qué necesitás saber?",
                fromUser = false
            )
        }
        input.requestFocus()
        input.postDelayed({
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 150)
    }

    private fun buildPanel(): View {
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
            text = "ORDIS"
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
            hint = "Preguntale a Ordis…"
            setTextColor(textColor)
            setHintTextColor(Color.argb(140, 230, 244, 247))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 3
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
            this.text = if (fromUser) text else OrdisText.forDisplay(text)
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

    private fun send() {
        if (busy) return
        val q = input.text.toString().trim()
        if (q.isEmpty()) return
        input.setText("")
        addMessage(q, fromUser = true)
        val pending = addMessage("Ordis está pensando… *bzzt*", fromUser = false)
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
                brain.ask(q) { acc -> pending.post { onPartialMain(acc) } }
            } catch (e: Exception) {
                OrdisBrain.Reply("Ordis tuvo un error: ${e.message ?: e.javaClass.simpleName}")
            }
            // Algún pedazo puede seguir encolado en post(): con busy=false se ignora y acá queda el texto final.
            val answer = reply.text
            pending.text = OrdisText.forDisplay(answer)
            busy = false
            sendBtn.isEnabled = true
            if (answer.startsWith(lastText.take(spokenUpTo))) {
                speakUpTo(answer, answer.length) // resto final (o todo, si no hubo streaming)
            } else if (!spokeAny && canSpeak()) {
                voiceOut?.speak(answer)
            }
            if (Prefs.showTimings(this@BubbleService)) reply.timingLine()?.let { addTimingLine(it) }
            reply.timingLine()?.let { Log.i("OrdisTiming", it) }
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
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
        setOnClickListener { onClick() }
    }

    /** Mantener apretado para hablar; un toque corto deja el micrófono abierto hasta tocar de nuevo. */
    private fun onMicTouch(v: View, ev: MotionEvent): Boolean {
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
            addMessage(
                "Operador, Ordis no tiene permiso para usar el micrófono. Abrí la app Ordis y tocá «Dar permiso de micrófono».",
                fromUser = false
            )
            return false
        }
        if (Build.VERSION.SDK_INT >= 34 && !hasMicType) {
            // Intentamos sumar el tipo "microphone" al servicio; si Android no lo deja, avisamos.
            runCatching { startInForeground() }
            if (!hasMicType) toast("Si el micrófono no responde, abrí la app Ordis un momento y volvé.")
        }
        val vin = voiceIn ?: VoiceInput(
            this,
            onPartial = { t -> input.setText(t); input.setSelection(input.text.length) },
            onFinal = { t ->
                if (t.isNotBlank()) input.setText(t)
                micTapMode = false
                if (input.text.isNotBlank()) send()
            },
            onError = { msg -> micTapMode = false; if (msg != null) toast(msg) },
            onStateChange = { listening -> updateMicButton(listening) },
        ).also { voiceIn = it }
        if (!vin.isAvailable()) {
            addMessage(
                "Operador, este teléfono no tiene un servicio de reconocimiento de voz disponible. Instalá o activá la app de Google.",
                fromUser = false
            )
            return false
        }
        vin.start()
        return vin.isListening
    }

    private fun updateMicButton(listening: Boolean) {
        if (!::micBtn.isInitialized) return
        micBtn.text = if (listening) "⏺" else "🎤"
        if (listening) input.hint = "Escuchando…" else input.hint = "Preguntale a Ordis…"
    }

    private fun toast(msg: String) {
        runCatching { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
    }
}
