package com.rimupixel.ordis

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.rimupixel.ordis.brain.GeminiClient

class MainActivity : AppCompatActivity() {

    private lateinit var txtOverlayStatus: TextView
    private lateinit var txtKeyStatus: TextView
    private lateinit var btnOverlay: Button
    private lateinit var btnBubble: Button
    private lateinit var editApiKey: EditText
    private lateinit var editModel: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        txtOverlayStatus = findViewById(R.id.txtOverlayStatus)
        txtKeyStatus = findViewById(R.id.txtKeyStatus)
        btnOverlay = findViewById(R.id.btnOverlay)
        btnBubble = findViewById(R.id.btnBubble)
        editApiKey = findViewById(R.id.editApiKey)
        editModel = findViewById(R.id.editModel)

        editModel.hint = GeminiClient.DEFAULT_MODEL
        editModel.setText(Prefs.model(this))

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
            Prefs.setModel(this, editModel.text.toString())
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
            }
        }

        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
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
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
        }
    }
}
