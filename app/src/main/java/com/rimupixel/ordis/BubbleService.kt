package com.rimupixel.ordis

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.InputType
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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.rimupixel.ordis.brain.OrdisBrain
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

        const val ACTION_STOP = "com.rimupixel.ordis.STOP"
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
    private var busy = false

    private val brain by lazy {
        OrdisBrain({ Prefs.apiKey(applicationContext) }, { Prefs.model(applicationContext) })
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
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
        scope.cancel()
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
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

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
        header.addView(Button(this).apply {
            text = "Limpiar"
            isAllCaps = false
            textSize = 12f
            setOnClickListener {
                brain.reset()
                messages.removeAllViews()
                addMessage("Memoria de la conversación borrada. ¿En qué más puedo ayudar, Operador?", fromUser = false)
            }
        })
        header.addView(Button(this).apply {
            text = "Apagar"
            isAllCaps = false
            textSize = 12f
            setOnClickListener { stopSelf() }
        })
        header.addView(Button(this).apply {
            text = "✕"
            textSize = 14f
            setOnClickListener { hidePanel() }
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
        root.addView(inputRow)

        // Contenedor que cierra el panel con la tecla Atrás
        val container = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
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
        runCatching {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(p.windowToken, 0)
        }
        runCatching { wm.removeView(p) }
        panel = null
    }

    private fun addMessage(text: String, fromUser: Boolean): TextView {
        val tv = TextView(this).apply {
            this.text = text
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

    private fun send() {
        if (busy) return
        val q = input.text.toString().trim()
        if (q.isEmpty()) return
        input.setText("")
        addMessage(q, fromUser = true)
        val pending = addMessage("Ordis está pensando… *bzzt*", fromUser = false)
        busy = true
        sendBtn.isEnabled = false
        scope.launch {
            val answer = try {
                brain.ask(q)
            } catch (e: Exception) {
                "Ordis tuvo un error: ${e.message ?: e.javaClass.simpleName}"
            }
            pending.text = answer
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            busy = false
            sendBtn.isEnabled = true
        }
    }
}
