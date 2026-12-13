package com.rimupixel.ordis

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle

/** Pantalla invisible que pide el permiso de captura y se lo pasa a la burbuja. */
class CaptureConsentActivity : Activity() {
    companion object { private const val REQ = 4207 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ)
        } catch (e: Exception) {
            deliver(RESULT_CANCELED, null)
        }
    }

    @Deprecated("API vieja pero simple")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ) deliver(resultCode, data)
    }

    private fun deliver(resultCode: Int, data: Intent?) {
        val i = Intent(this, BubbleService::class.java)
            .setAction(BubbleService.ACTION_CAPTURE_RESULT)
            .putExtra(BubbleService.EXTRA_CODE, resultCode)
        if (data != null) i.putExtra(BubbleService.EXTRA_DATA, data)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
