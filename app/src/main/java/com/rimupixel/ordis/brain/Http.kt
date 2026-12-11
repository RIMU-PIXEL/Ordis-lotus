package com.rimupixel.ordis.brain

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object Http {
    const val USER_AGENT = "Ordis-Android/0.2 (https://github.com/RIMU-PIXEL/Ordis-lotus)"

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
    fun get(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        fastClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} en $url")
            return resp.body?.string() ?: throw IOException("Respuesta vacía de $url")
        }
    }
}
