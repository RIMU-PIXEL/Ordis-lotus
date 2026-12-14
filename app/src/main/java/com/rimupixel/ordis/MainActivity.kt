package com.rimupixel.ordis

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.RadioGroup
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.rimupixel.ordis.brain.WorldWatch
import com.rimupixel.ordis.voice.VoiceOutput
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var txtOverlayStatus: TextView
    private lateinit var txtKeyStatus: TextView
    private lateinit var btnOverlay: Button
    private lateinit var btnBubble: Button
    private lateinit var btnMic: Button
    private lateinit var txtMicStatus: TextView
    private lateinit var editApiKey: EditText
    private lateinit var editModel: EditText
    private lateinit var groupModel: RadioGroup
    private lateinit var spinnerVoice: Spinner
    private lateinit var txtVoiceStatus: TextView
    private lateinit var seekRate: SeekBar
    private lateinit var seekPitch: SeekBar
    private lateinit var txtRate: TextView
    private lateinit var txtPitch: TextView
    private var voice: VoiceOutput? = null
    /** Nombres de voz en el mismo orden que el spinner ("" = automática). */
    private var voiceNames: List<String> = listOf("")
    private var voicesLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        txtOverlayStatus = findViewById(R.id.txtOverlayStatus)
        txtKeyStatus = findViewById(R.id.txtKeyStatus)
        btnOverlay = findViewById(R.id.btnOverlay)
        btnBubble = findViewById(R.id.btnBubble)
        btnMic = findViewById(R.id.btnMic)
        txtMicStatus = findViewById(R.id.txtMicStatus)
        editApiKey = findViewById(R.id.editApiKey)
        editModel = findViewById(R.id.editModel)

        groupModel = findViewById(R.id.groupModel)
        editModel.setText(Prefs.customModel(this))
        groupModel.check(
            when (Prefs.modelPreset(this)) {
                Prefs.PRESET_BALANCED -> R.id.radioBalanced
                Prefs.PRESET_CUSTOM -> R.id.radioCustom
                else -> R.id.radioFast
            }
        )
        editModel.isEnabled = groupModel.checkedRadioButtonId == R.id.radioCustom
        groupModel.setOnCheckedChangeListener { _, id ->
            editModel.isEnabled = id == R.id.radioCustom
            // Los presets se aplican al instante; el personalizado al tocar Guardar.
            when (id) {
                R.id.radioFast -> Prefs.setModelPreset(this, Prefs.PRESET_FAST)
                R.id.radioBalanced -> Prefs.setModelPreset(this, Prefs.PRESET_BALANCED)
            }
        }

        val checkTimings = findViewById<CheckBox>(R.id.checkTimings)
        checkTimings.isChecked = Prefs.showTimings(this)
        checkTimings.setOnCheckedChangeListener { _, on -> Prefs.setShowTimings(this, on) }

        btnOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            try {
                startActivity(intent)
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            }
        }

        findViewById<Button>(R.id.btnSaveKey).setOnClickListener {
            val key = editApiKey.text.toString().trim()
            if (key.isNotEmpty()) {
                Prefs.setApiKey(this, key)
                editApiKey.setText("")
            }
            val custom = editModel.text.toString()
            Prefs.setModel(this, custom)
            Prefs.setModelPreset(
                this,
                when (groupModel.checkedRadioButtonId) {
                    R.id.radioBalanced -> Prefs.PRESET_BALANCED
                    R.id.radioCustom -> if (Prefs.customModel(this).isNotBlank()) Prefs.PRESET_CUSTOM else Prefs.PRESET_FAST
                    else -> Prefs.PRESET_FAST
                }
            )
            if (groupModel.checkedRadioButtonId == R.id.radioCustom && Prefs.customModel(this).isBlank()) {
                groupModel.check(R.id.radioFast)
                Toast.makeText(this, "Nombre de modelo vacío o inválido: uso el modo Rápido.", Toast.LENGTH_LONG).show()
            }
            Toast.makeText(this, "Guardado. ¡Ordis está encantado!", Toast.LENGTH_SHORT).show()
            refreshUi()
        }

        btnBubble.setOnClickListener {
            if (BubbleService.isRunning) {
                stopService(Intent(this, BubbleService::class.java))
                btnBubble.postDelayed({ refreshUi() }, 300)
            } else {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "Primero dale el permiso «Mostrar sobre otras apps».", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                ContextCompat.startForegroundService(this, Intent(this, BubbleService::class.java))
                btnBubble.postDelayed({ refreshUi() }, 300)
                askBatteryExemption()
            }
        }

        btnMic.setOnClickListener {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }

        setupPersonaSection()
        setupVoiceSection()
        setupLoreSection()
        setupLiveSection()
        setupGameSection()
        requestStartupPermissions()
    }

    override fun onDestroy() {
        testSubs?.hide()
        testSubs = null
        voice?.shutdown()
        voice = null
        super.onDestroy()
    }

    // ---- Voz de Ordis ----

    private fun setupPersonaSection() {
        val group = findViewById<android.widget.RadioGroup>(R.id.radioPersona)
        group.check(if (Prefs.isLotus(this)) R.id.radioLotus else R.id.radioOrdis)
        findViewById<TextView>(R.id.txtVoiceTitle).text = "Voz de ${if (Prefs.isLotus(this)) "Lotus" else "Ordis"}"
        group.setOnCheckedChangeListener { _, id ->
            val p = if (id == R.id.radioLotus) "lotus" else "ordis"
            if (p == Prefs.persona(this)) return@setOnCheckedChangeListener
            Prefs.setPersona(this, p)
            Persona.load(this)
            voice?.stop()
            Toast.makeText(this, if (p == "lotus") "Lotus al habla, Tenno." else "¡Ordis está de vuelta, Operador!", Toast.LENGTH_SHORT).show()
            // Recarga la pantalla para mostrar la voz, velocidad, tono y efecto de la personalidad elegida.
            recreate()
        }
    }

    private fun setupVoiceSection() {
        spinnerVoice = findViewById(R.id.spinnerVoice)
        txtVoiceStatus = findViewById(R.id.txtVoiceStatus)
        seekRate = findViewById(R.id.seekRate)
        seekPitch = findViewById(R.id.seekPitch)
        txtRate = findViewById(R.id.txtRate)
        txtPitch = findViewById(R.id.txtPitch)

        txtVoiceStatus.text = "Cargando voces del teléfono…"
        setVoiceItems(listOf(AUTO_LABEL), listOf(""))

        seekRate.progress = toProgress(Prefs.speechRate(this))
        seekPitch.progress = toPitchProgress(Prefs.pitch(this))
        updateSliderLabels()
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) { updateSliderLabels(); return }
                if (bar === seekRate) Prefs.setSpeechRate(this@MainActivity, fromProgress(progress))
                else Prefs.setPitch(this@MainActivity, fromPitchProgress(progress))
                updateSliderLabels()
            }
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        }
        seekRate.setOnSeekBarChangeListener(listener)
        seekPitch.setOnSeekBarChangeListener(listener)

        // Efecto Ordis (robot): se aplica en la próxima lectura, también en «Probar».
        val switchRobot = findViewById<SwitchCompat>(R.id.switchRobot)
        val seekRobot = findViewById<SeekBar>(R.id.seekRobot)
        val txtRobot = findViewById<TextView>(R.id.txtRobotIntensity)
        fun robotLabel() {
            txtRobot.text = "Intensidad: ${seekRobot.progress}"
            seekRobot.isEnabled = switchRobot.isChecked
            txtRobot.alpha = if (switchRobot.isChecked) 1f else 0.5f
        }
        switchRobot.isChecked = Prefs.robotEffect(this)
        seekRobot.progress = Prefs.robotIntensity(this)
        robotLabel()
        switchRobot.setOnCheckedChangeListener { _, checked ->
            Prefs.setRobotEffect(this, checked)
            voice?.stop()
            robotLabel()
        }
        seekRobot.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) Prefs.setRobotIntensity(this@MainActivity, progress)
                robotLabel()
            }
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        })

        findViewById<Button>(R.id.btnTestVoice).setOnClickListener {
            val v = voice
            if (v == null || !v.isReady) {
                Toast.makeText(this, "El texto a voz del teléfono todavía no está listo.", Toast.LENGTH_SHORT).show()
            } else v.speak(Persona.sample)
        }
        findViewById<Button>(R.id.btnResetVoice).setOnClickListener {
            Prefs.setSpeechRate(this, Prefs.RATE_DEFAULT)
            Prefs.setPitch(this, Prefs.PITCH_DEFAULT)
            seekRate.progress = toProgress(Prefs.RATE_DEFAULT)
            seekPitch.progress = toPitchProgress(Prefs.PITCH_DEFAULT)
            Prefs.setVoiceName(this, "")
            spinnerVoice.setSelection(0)
            Prefs.setRobotEffect(this, !Prefs.isLotus(this))
            Prefs.setRobotIntensity(this, Prefs.ROBOT_INTENSITY_DEFAULT)
            switchRobot.isChecked = !Prefs.isLotus(this)
            seekRobot.progress = Prefs.ROBOT_INTENSITY_DEFAULT
            robotLabel()
            updateSliderLabels()
        }

        spinnerVoice.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!voicesLoaded) return
                val name = voiceNames.getOrNull(position) ?: ""
                if (name != Prefs.voiceName(this@MainActivity)) Prefs.setVoiceName(this@MainActivity, name)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        voice = runCatching {
            VoiceOutput(this) { v -> runOnUiThread { populateVoices(v) } }
        }.getOrNull()
        if (voice == null) txtVoiceStatus.text = "Este teléfono no tiene motor de texto a voz."
    }

    // ---- Charla de Ordis ----

    private fun setupLoreSection() {
        val switchLore = findViewById<SwitchCompat>(R.id.switchLore)
        val group = findViewById<RadioGroup>(R.id.groupLoreInterval)
        val ids = mapOf(2 to R.id.radioLore2, 5 to R.id.radioLore5, 10 to R.id.radioLore10, 15 to R.id.radioLore15)
        fun enableInterval(on: Boolean) {
            for (i in 0 until group.childCount) group.getChildAt(i).isEnabled = on
            findViewById<TextView>(R.id.txtLoreInterval).alpha = if (on) 1f else 0.5f
        }
        switchLore.isChecked = Prefs.loreEnabled(this)
        group.check(ids[Prefs.loreIntervalMin(this)] ?: R.id.radioLore5)
        enableInterval(switchLore.isChecked)
        switchLore.setOnCheckedChangeListener { _, on ->
            Prefs.setLoreEnabled(this, on)
            enableInterval(on)
        }
        group.setOnCheckedChangeListener { _, id ->
            ids.entries.firstOrNull { it.value == id }?.let { Prefs.setLoreIntervalMin(this, it.key) }
        }
        findViewById<Button>(R.id.btnLoreNow).setOnClickListener {
            if (!BubbleService.isRunning) {
                Toast.makeText(this, "Primero iniciá la burbuja, Operador.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val ok = runCatching {
                startService(Intent(this, BubbleService::class.java).setAction(BubbleService.ACTION_LORE_NOW))
            }.isSuccess
            if (!ok) Toast.makeText(this, "No se pudo hablar con la burbuja.", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- Avisos en vivo ----

    private fun setupLiveSection() {
        val switchLive = findViewById<SwitchCompat>(R.id.switchLive)
        val types = linkedMapOf(
            WorldWatch.BARO to R.id.chkLiveBaro,
            WorldWatch.ALERTS to R.id.chkLiveAlerts,
            WorldWatch.INVASIONS to R.id.chkLiveInvasions,
            WorldWatch.TESHIN to R.id.chkLiveTeshin,
            WorldWatch.ARCHON to R.id.chkLiveArchon,
            WorldWatch.EVENTS to R.id.chkLiveEvents,
            WorldWatch.CETUS_NIGHT to R.id.chkLiveCetus,
            WorldWatch.SP_FISSURES to R.id.chkLiveSpFissures,
            WorldWatch.FORTUNA_WARM to R.id.chkLiveFortuna,
            WorldWatch.DEIMOS_CYCLE to R.id.chkLiveDeimos,
        )
        fun enableTypes(on: Boolean) {
            types.values.forEach { findViewById<CheckBox>(it).isEnabled = on }
        }
        switchLive.isChecked = Prefs.liveEnabled(this)
        enableTypes(switchLive.isChecked)
        switchLive.setOnCheckedChangeListener { _, on ->
            Prefs.setLiveEnabled(this, on)
            enableTypes(on)
        }
        for ((type, id) in types) {
            val box = findViewById<CheckBox>(id)
            box.isChecked = Prefs.liveType(this, type)
            box.setOnCheckedChangeListener { _, on -> Prefs.setLiveType(this, type, on) }
        }

        val switchReset = findViewById<SwitchCompat>(R.id.switchReset)
        val groupHours = findViewById<RadioGroup>(R.id.groupResetHours)
        val hourIds = mapOf(1 to R.id.radioReset1, 2 to R.id.radioReset2, 4 to R.id.radioReset4)
        fun enableHours(on: Boolean) {
            for (i in 0 until groupHours.childCount) groupHours.getChildAt(i).isEnabled = on
        }
        switchReset.isChecked = Prefs.resetReminder(this)
        groupHours.check(hourIds[Prefs.resetHours(this)] ?: R.id.radioReset2)
        enableHours(switchReset.isChecked)
        switchReset.setOnCheckedChangeListener { _, on ->
            Prefs.setResetReminder(this, on)
            enableHours(on)
        }
        groupHours.setOnCheckedChangeListener { _, id ->
            hourIds.entries.firstOrNull { it.value == id }?.let { Prefs.setResetHours(this, it.key) }
        }
    }

    // ---- En el juego: subtítulos, mantener para hablar, ocultar ----

    private fun setupGameSection() {
        val switchSubs = findViewById<SwitchCompat>(R.id.switchSubs)
        val groupSize = findViewById<RadioGroup>(R.id.groupSubsSize)
        val sizeIds = mapOf(14 to R.id.radioSubs14, 18 to R.id.radioSubs18, 22 to R.id.radioSubs22, 28 to R.id.radioSubs28)
        fun enableSize(on: Boolean) {
            for (i in 0 until groupSize.childCount) groupSize.getChildAt(i).isEnabled = on
            findViewById<TextView>(R.id.txtSubsSize).alpha = if (on) 1f else 0.5f
        }
        switchSubs.isChecked = Prefs.subtitlesEnabled(this)
        groupSize.check(sizeIds[Prefs.subtitlesSize(this)] ?: R.id.radioSubs18)
        enableSize(switchSubs.isChecked)
        switchSubs.setOnCheckedChangeListener { _, on ->
            Prefs.setSubtitlesEnabled(this, on)
            enableSize(on)
        }
        groupSize.setOnCheckedChangeListener { _, id ->
            sizeIds.entries.firstOrNull { it.value == id }?.let { Prefs.setSubtitlesSize(this, it.key) }
        }
        findViewById<Button>(R.id.btnTestSubs).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Primero dale el permiso «Mostrar sobre otras apps».", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val overlay = testSubs ?: SubtitleOverlay(this, getSystemService(WINDOW_SERVICE) as android.view.WindowManager)
                .also { testSubs = it }
            overlay.show("Operador, así se ven los subtítulos de Ordis entre tiro y tiro.", 3_500L)
        }

        val switchPtt = findViewById<SwitchCompat>(R.id.switchPtt)
        switchPtt.isChecked = Prefs.pushToTalk(this)
        switchPtt.setOnCheckedChangeListener { _, on -> Prefs.setPushToTalk(this, on) }

        val groupHide = findViewById<RadioGroup>(R.id.groupHide)
        groupHide.check(if (Prefs.hideMode(this) == Prefs.HIDE_TAB) R.id.radioHideTab else R.id.radioHideGhost)
        groupHide.setOnCheckedChangeListener { _, id ->
            Prefs.setHideMode(this, if (id == R.id.radioHideTab) Prefs.HIDE_TAB else Prefs.HIDE_GHOST)
        }
    }

    private var testSubs: SubtitleOverlay? = null

    private fun populateVoices(v: VoiceOutput) {
        if (isFinishing || isDestroyed) return
        val voices = v.spanishVoices()
        val auto = VoiceOutput.pickDefault(voices, female = Prefs.isLotus(this))
        val labels = mutableListOf(
            if (auto != null) "$AUTO_LABEL: ${VoiceOutput.label(auto)}" else "$AUTO_LABEL (predeterminada del teléfono)"
        )
        val names = mutableListOf("")
        for (vc in voices) { labels.add(VoiceOutput.label(vc)); names.add(vc.name) }
        setVoiceItems(labels, names)
        val saved = Prefs.voiceName(this)
        val idx = names.indexOf(saved)
        spinnerVoice.setSelection(if (idx >= 0) idx else 0)
        voicesLoaded = true
        txtVoiceStatus.text = when {
            voices.isEmpty() -> "No hay voces en español instaladas: se usa la voz por defecto del teléfono."
            saved.isNotEmpty() && idx < 0 -> "La voz guardada ya no está instalada; se usa la automática."
            else -> "${voices.size} voces en español. Elegí una y tocá «Probar». «Probable masculina/femenina» es una estimación por el nombre."
        }
    }

    private fun setVoiceItems(labels: List<String>, names: List<String>) {
        voiceNames = names
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerVoice.adapter = adapter
    }

    private fun updateSliderLabels() {
        txtRate.text = String.format(Locale.US, "Velocidad: %.2f", fromProgress(seekRate.progress))
        txtPitch.text = String.format(Locale.US, "Tono: %.2f", fromPitchProgress(seekPitch.progress))
    }

    private fun toProgress(value: Float): Int = Math.round((value - Prefs.TTS_MIN) * 100f).coerceIn(0, 80)
    private fun fromProgress(p: Int): Float = Prefs.TTS_MIN + p / 100f
    private fun toPitchProgress(value: Float): Int = Math.round((value - Prefs.PITCH_MIN) * 100f).coerceIn(0, 100)
    private fun fromPitchProgress(p: Int): Float = Prefs.PITCH_MIN + p / 100f

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && !hasMic() &&
            !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
        ) {
            // Denegado "para siempre": abrimos los ajustes de la app.
            Toast.makeText(this, "Activá «Micrófono» en Permisos.", Toast.LENGTH_LONG).show()
            runCatching {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
        refreshUi()
        refreshServiceMicType()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        refreshServiceMicType()
    }

    private fun refreshUi() {
        val overlayOk = Settings.canDrawOverlays(this)
        txtOverlayStatus.text = if (overlayOk) "✔ Permiso de superposición concedido" else "✖ Falta el permiso de superposición"
        btnOverlay.isEnabled = !overlayOk

        val key = Prefs.apiKey(this)
        txtKeyStatus.text = if (key.isNotEmpty()) {
            "✔ API key guardada (…${key.takeLast(4)})"
        } else {
            "✖ Todavía no guardaste una API key"
        }
        btnBubble.text = if (BubbleService.isRunning) "Detener burbuja" else "Iniciar burbuja"

        val micOk = hasMic()
        txtMicStatus.text = if (micOk) "✔ Permiso de micrófono concedido (voz)" else "✖ Falta el permiso de micrófono (para hablarle a Ordis)"
        btnMic.isEnabled = !micOk
    }

    private fun hasMic() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * En Android 14 el servicio sólo puede sumar el tipo "microphone" con la app en primer plano.
     * Si la burbuja ya estaba corriendo sin ese tipo, la "re-arrancamos" ahora (no se pierde el chat).
     */
    private fun refreshServiceMicType() {
        if (Build.VERSION.SDK_INT >= 34 && BubbleService.isRunning && !BubbleService.hasMicType && hasMic()) {
            runCatching { ContextCompat.startForegroundService(this, Intent(this, BubbleService::class.java)) }
        }
    }

    private var batteryAsked = false

    /** Pide que Android no duerma a Ordis (Motorola y otros cortan servicios en segundo plano). Una vez por apertura. */
    private fun askBatteryExemption() {
        if (batteryAsked) return
        val pm = getSystemService(android.os.PowerManager::class.java) ?: return
        if (pm.isIgnoringBatteryOptimizations(packageName)) return
        batteryAsked = true
        runCatching {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))
            )
        }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    private fun requestStartupPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        if (!hasMic()) needed.add(Manifest.permission.RECORD_AUDIO)
        if (needed.isNotEmpty()) ActivityCompat.requestPermissions(this, needed.toTypedArray(), 42)
    }

    companion object {
        private const val REQ_MIC = 43
        private const val AUTO_LABEL = "Automática"
        private const val SAMPLE_LINE = "Operador, Ordis está listo. Todos los sistemas del Orbiter funcionan."
    }
}
