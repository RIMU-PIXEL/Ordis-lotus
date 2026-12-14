package com.rimupixel.ordis.brain

import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object Http {
    val USER_AGENT = "Ordis-Android/${com.rimupixel.ordis.BuildConfig.VERSION_NAME} (https://github.com/RIMU-PIXEL/Ordis-lotus)"

    /** Cliente único (un solo pool de conexiones): los demás se derivan con newBuilder() y lo comparten. */
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** Cliente con tope total corto para wiki y estado del mundo (no queremos esperar de más). */
    private val fastClient: OkHttpClient by lazy {
        client.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /** GET bloqueante; llamar desde Dispatchers.IO. */
    @Throws(IOException::class)
    fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val rb = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
        headers.forEach { (k, v) -> rb.header(k, v) }
        val req = rb.build()
        fastClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} en $url")
            return resp.body?.string() ?: throw IOException("Respuesta vacía de $url")
        }
    }

    @Volatile private var lastWarm = 0L

    /**
     * Abre de antemano las conexiones TLS a Gemini y a la wiki (pedidos HEAD baratos, asíncronos),
     * para que la primera pregunta no pague el handshake. Como mucho una vez por minuto.
     */
    fun prewarm() {
        val now = System.currentTimeMillis()
        if (now - lastWarm < 60_000) return
        lastWarm = now
        for (url in listOf("https://generativelanguage.googleapis.com/", "https://wiki.warframe.com/api.php")) {
            val req = Request.Builder().url(url).head().header("User-Agent", USER_AGENT).build()
            fastClient.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {}
                override fun onResponse(call: Call, response: Response) { response.close() }
            })
        }
    }
}
