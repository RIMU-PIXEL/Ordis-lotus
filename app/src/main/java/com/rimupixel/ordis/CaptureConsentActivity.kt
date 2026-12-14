package com.rimupixel.ordis

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Pantalla invisible que pide el permiso de captura y se lo pasa a la burbuja. */
class CaptureConsentActivity : ComponentActivity() {

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        deliver(res.resultCode, res.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        try {
            consent.launch(mpm.createScreenCaptureIntent())
        } catch (e: Exception) {
            deliver(RESULT_CANCELED, null)
        }
    }

    private fun deliver(resultCode: Int, data: Intent?) {
        val i = Intent(this, BubbleService::class.java)
            .setAction(BubbleService.ACTION_CAPTURE_RESULT)
            .putExtra(BubbleService.EXTRA_CODE, resultCode)
        if (data != null) i.putExtra(BubbleService.EXTRA_DATA, data)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            finish()
        } else {
            finish()
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
    }
}
