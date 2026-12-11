package com.rimupixel.ordis.brain

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Cliente mínimo de la API REST de Gemini (generateContent). */
class GeminiClient(private val apiKey: String, model: String = DEFAULT_MODEL) {

    companion object {
        /** Cambiá acá el modelo por defecto (también se puede sobrescribir desde la app). */
        const val DEFAULT_MODEL = "gemini-flash-latest"
        private val MODEL_RE = Regex("^[a-z0-9][a-z0-9.\\-]*$")
        /** Modelo descubierto automáticamente cuando el configurado da 404. */
        @Volatile private var discovered: String? = null

        fun sanitize(raw: String): String {
            val m = raw.trim().lowercase().removePrefix("models/")
            return if (m.isNotEmpty() && MODEL_RE.matches(m)) m else DEFAULT_MODEL
        }
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        /** Se pone en false si el modelo rechaza thinkingConfig (ej. modelos que sólo piensan). */
        @Volatile private var thinkingConfigOk = true
    }

    private var modelName = discovered ?: sanitize(model)

    class GeminiException(val code: Int, message: String) : IOException(message)

    data class Turn(val role: String, val text: String) // role: "user" | "model"

    fun generate(
        systemInstruction: String,
        turns: List<Turn>,
        temperature: Double = 0.7,
        maxOutputTokens: Int = 4096,
        /** Tiempo máximo total de la llamada en ms (0 = el del cliente HTTP por defecto). */
        timeoutMs: Long = 0,
        /** Pide no "pensar" (thinkingBudget=0) para responder más rápido, si el modelo lo admite. */
        fast: Boolean = true,
    ): String {
        val contents = JSONArray()
        for (t in turns) {
            contents.put(
                JSONObject()
                    .put("role", t.role)
                    .put("parts", JSONArray().put(JSONObject().put("text", t.text)))
            )
        }
        fun body(withThinking: Boolean): JSONObject {
            val gen = JSONObject().put("temperature", temperature).put("maxOutputTokens", maxOutputTokens)
            if (withThinking) gen.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            return JSONObject()
                .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
                .put("contents", contents)
                .put("generationConfig", gen)
        }

        fun attempt(): String {
            val useThinking = fast && thinkingConfigOk
            return try {
                call(body(useThinking), timeoutMs)
            } catch (e: GeminiException) {
                // Algunos modelos no aceptan thinkingBudget=0: reintentamos sin eso y lo recordamos.
                if (useThinking && e.code == 400 && e.message?.contains("API key", ignoreCase = true) != true) {
                    thinkingConfigOk = false
                    call(body(false), timeoutMs)
                } else throw e
            }
        }

        return try {
            attempt()
        } catch (e: GeminiException) {
            if (e.code != 404) throw e
            val alt = discoverModel() ?: throw e
            discovered = alt
            modelName = alt
            attempt()
        }
    }

    /** Busca en ListModels un modelo flash estable que soporte generateContent. */
    private fun discoverModel(): String? {
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200")
            .header("User-Agent", Http.USER_AGENT)
            .header("x-goog-api-key", apiKey)
            .get().build()
        val names = mutableListOf<String>()
        runCatching {
            Http.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("models") ?: return null
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                    if (!methods.contains("generateContent")) continue
                    names.add(m.optString("name").removePrefix("models/"))
                }
            }
        }
        val bad = listOf("image", "tts", "live", "audio", "embedding", "thinking", "exp")
        val flash = names.filter { it.contains("flash") && bad.none { b -> it.contains(b) } }
        return flash.firstOrNull { it == "gemini-flash-latest" }
            ?: flash.filter { !it.contains("lite") && !it.contains("preview") }.maxOrNull()
            ?: flash.maxOrNull()
            ?: names.firstOrNull { it.startsWith("gemini") }
    }

    private fun call(body: JSONObject, timeoutMs: Long = 0): String {
        val req = Request.Builder()
            .url(BASE + modelName + ":generateContent")
            .header("User-Agent", Http.USER_AGENT)
            .header("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody(JSON_TYPE))
            .build()

        val client = if (timeoutMs > 0)
            Http.client.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        else Http.client
        client.newCall(req).execute().use { resp ->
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
