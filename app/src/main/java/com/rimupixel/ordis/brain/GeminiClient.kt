package com.rimupixel.ordis.brain

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Cliente mínimo de la API REST de Gemini (generateContent). */
class GeminiClient(private val apiKey: String, model: String = DEFAULT_MODEL) {

    companion object {
        /** Cambiá acá el modelo por defecto (también se puede sobrescribir desde la app). */
        const val DEFAULT_MODEL = "gemini-2.0-flash"
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private val modelName = model.ifBlank { DEFAULT_MODEL }

    class GeminiException(val code: Int, message: String) : IOException(message)

    data class Turn(val role: String, val text: String) // role: "user" | "model"

    fun generate(
        systemInstruction: String,
        turns: List<Turn>,
        temperature: Double = 0.7,
        maxOutputTokens: Int = 900,
    ): String {
        val contents = JSONArray()
        for (t in turns) {
            contents.put(
                JSONObject()
                    .put("role", t.role)
                    .put("parts", JSONArray().put(JSONObject().put("text", t.text)))
            )
        }
        val body = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject().put("temperature", temperature).put("maxOutputTokens", maxOutputTokens)
            )

        val url = (BASE + modelName + ":generateContent").toHttpUrl().newBuilder()
            .addQueryParameter("key", apiKey)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", Http.USER_AGENT)
            .post(body.toString().toRequestBody(JSON_TYPE))
            .build()

        Http.client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching {
                    JSONObject(raw).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty()
                throw GeminiException(resp.code, msg.ifBlank { "HTTP ${resp.code}" })
            }
            val json = JSONObject(raw)
            val candidates = json.optJSONArray("candidates")
            if (candidates == null || candidates.length() == 0) {
                val reason = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                throw GeminiException(200, if (reason.isNotBlank()) "bloqueado: $reason" else "sin respuesta")
            }
            val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
            val text = sb.toString().trim()
            if (text.isEmpty()) throw GeminiException(200, "respuesta vacía")
            return text
        }
    }
}
