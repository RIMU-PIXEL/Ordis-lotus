package com.rimupixel.ordis.brain

import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Cuánto "piensa" el modelo. Se prueba en orden y se recuerda por modelo el primer modo aceptado,
 * así nunca caemos en silencio a pensar sin límite (eso era lo que tardaba 30-60 s).
 */
private sealed class Thinking(val label: String) {
    class Level(val level: String) : Thinking("thinkingLevel=$level")
    class Budget(val tokens: Int) : Thinking("thinkingBudget=$tokens")
    object None : Thinking("sin thinkingConfig")
}

/** Cliente mínimo de la API REST de Gemini (generateContent y streamGenerateContent por SSE). */
class GeminiClient(private val apiKey: String, model: String = DEFAULT_MODEL) {

    companion object {
        private const val TAG = "OrdisGemini"

        /** Preset "Rápido" (predeterminado desde v0.3.0). */
        const val FAST_MODEL = "gemini-flash-lite-latest"
        /** Preset "Equilibrado" (el predeterminado hasta v0.2.x). */
        const val BALANCED_MODEL = "gemini-flash-latest"
        /** Cambiá acá el modelo por defecto (también se puede sobrescribir desde la app). */
        const val DEFAULT_MODEL = FAST_MODEL

        private val MODEL_RE = Regex("^[a-z0-9][a-z0-9.\\-]*$")
        /** Modelo descubierto automáticamente cuando el configurado da 404 (por modelo pedido). */
        private val discovered = ConcurrentHashMap<String, String>()

        fun sanitize(raw: String): String {
            val m = raw.trim().lowercase().removePrefix("models/")
            return if (m.isNotEmpty() && MODEL_RE.matches(m)) m else DEFAULT_MODEL
        }
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        /** Gemini 2.x: thinkingBudget. Gemini 3+ / alias -latest: thinkingLevel (minimal → low). */
        private fun ladder(model: String): List<Thinking> =
            if (model.startsWith("gemini-2") || model.startsWith("gemini-1"))
                listOf(Thinking.Budget(0), Thinking.Budget(128), Thinking.None)
            else
                listOf(Thinking.Level("minimal"), Thinking.Level("low"), Thinking.Budget(0), Thinking.None)

        /** Índice del modo de thinking aceptado por cada modelo. */
        private val thinkingStage = ConcurrentHashMap<String, Int>()
    }

    private val requestedModel = sanitize(model)

    /** finishReason del último stream ("STOP", "MAX_TOKENS"...; vacío si se cortó sin decir). */
    @Volatile var lastFinish = ""
        private set

    /** Agrega la herramienta google_search al pedido (grounding). */
    @Volatile var googleSearch = false
    private var modelName = discovered[requestedModel] ?: requestedModel

    class GeminiException(val code: Int, message: String) : IOException(message)

    /** role: "user" | "model". [image]: JPEG opcional (sólo en el turno actual, para «Mirá Ordis»). */
    data class Turn(val role: String, val text: String, val image: ByteArray? = null)

    private fun isKeyError(e: GeminiException) =
        e.message?.contains("API key", ignoreCase = true) == true || e.message?.contains("API_KEY", ignoreCase = true) == true

    private fun buildBody(
        systemInstruction: String, turns: List<Turn>, temperature: Double, maxOutputTokens: Int, thinking: Thinking?,
    ): JSONObject {
        val contents = JSONArray()
        for (t in turns) {
            contents.put(
                JSONObject().put("role", t.role)
                    .put("parts", JSONArray().apply {
                        t.image?.let { img ->
                            put(JSONObject().put("inline_data", JSONObject()
                                .put("mime_type", "image/jpeg")
                                .put("data", android.util.Base64.encodeToString(img, android.util.Base64.NO_WRAP))))
                        }
                        put(JSONObject().put("text", t.text))
                    })
            )
        }
        // Si el modelo terminó pensando "low" o sin límite, damos más margen: los tokens de thinking cuentan en el tope.
        val cap = when (thinking) {
            is Thinking.Level -> if (thinking.level == "minimal") maxOf(maxOutputTokens, 1200) else maxOf(maxOutputTokens, 1500)
            is Thinking.Budget -> if (thinking.tokens == 0) maxOf(maxOutputTokens, 1000) else maxOf(maxOutputTokens, 1200)
            Thinking.None -> maxOf(maxOutputTokens, 2048)
            null -> maxOf(maxOutputTokens, 1000)
        }
        val gen = JSONObject().put("temperature", temperature).put("maxOutputTokens", cap)
        when (thinking) {
            is Thinking.Level -> gen.put("thinkingConfig", JSONObject().put("thinkingLevel", thinking.level))
            is Thinking.Budget -> gen.put("thinkingConfig", JSONObject().put("thinkingBudget", thinking.tokens))
            else -> {}
        }
        val body = JSONObject()
        if (googleSearch) body.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        return body
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
            .put("contents", contents)
            .put("generationConfig", gen)
    }

    /**
     * Ejecuta [call] con el modo de thinking recordado para el modelo; si el modelo lo rechaza (400),
     * baja un escalón y lo recuerda. También resuelve el 404 con auto-descubrimiento.
     */
    private fun <T> withRetries(fast: Boolean, call: (Thinking?) -> T): T {
        fun attempt(): T {
            if (!fast) return call(null)
            val steps = ladder(modelName)
            var i = (thinkingStage[modelName] ?: 0).coerceIn(0, steps.size - 1)
            while (true) {
                val step = steps[i]
                try {
                    val r = call(if (step is Thinking.None) null else step)
                    if (thinkingStage[modelName] != i) {
                        thinkingStage[modelName] = i
                        Log.i(TAG, "$modelName acepta ${step.label}")
                    }
                    return r
                } catch (e: GeminiException) {
                    if (e.code != 400 || isKeyError(e) || step is Thinking.None || i >= steps.size - 1) throw e
                    Log.w(TAG, "$modelName rechazó ${step.label}: ${e.message}")
                    i++
                    thinkingStage[modelName] = i
                }
            }
        }
        return try {
            attempt()
        } catch (e: GeminiException) {
            if (e.code != 404) throw e
            val alt = discoverModel(preferLite = requestedModel.contains("lite")) ?: throw e
            Log.w(TAG, "$modelName no existe (404); uso $alt")
            discovered[requestedModel] = alt
            modelName = alt
            attempt()
        }
    }

    fun generate(
        systemInstruction: String,
        turns: List<Turn>,
        temperature: Double = 0.7,
        maxOutputTokens: Int = 700,
        /** Tiempo máximo total de la llamada en ms (0 = el del cliente HTTP por defecto). */
        timeoutMs: Long = 0,
        /** Limita el "pensamiento" del modelo para responder rápido. */
        fast: Boolean = true,
    ): String = withRetries(fast) { th ->
        call(buildBody(systemInstruction, turns, temperature, maxOutputTokens, th), timeoutMs)
    }

    /**
     * Igual que [generate] pero por streaming (SSE). [onText] recibe el texto acumulado cada vez que llega
     * un pedazo (desde el hilo de red). Si el streaming falla antes del primer pedazo, cae a [generate].
     */
    fun generateStream(
        systemInstruction: String,
        turns: List<Turn>,
        temperature: Double = 0.7,
        maxOutputTokens: Int = 700,
        onText: (String) -> Unit,
    ): String {
        var emitted = false
        val acc = StringBuilder()
        return try {
            val first = withRetries(true) { th ->
                acc.clear()
                stream(buildBody(systemInstruction, turns, temperature, maxOutputTokens, th)) { piece ->
                    acc.append(piece)
                    emitted = true
                    onText(acc.toString())
                }
            }
            // Si quedó cortada a mitad de frase (tope de tokens o corte), una sola continuación.
            if (lastFinish != "STOP" && !first.trimEnd().matches(Regex("(?s).*[.!?…)\\]*]$"))) {
                Log.w(TAG, "respuesta cortada (finish=$lastFinish); pido continuación")
                runCatching {
                    val more = turns + Turn("model", acc.toString()) +
                        Turn("user", "Te cortaste. Continuá exactamente desde donde quedaste, sin repetir nada ni saludar.")
                    val base = acc.toString()
                    val sep = if (base.endsWith(" ") || base.endsWith("\n")) "" else ""
                    acc.append(sep)
                    withRetries(true) { th ->
                        acc.setLength(base.length + sep.length)
                        stream(buildBody(systemInstruction, more, temperature, maxOutputTokens, th)) { piece ->
                            acc.append(piece)
                            onText(acc.toString())
                        }
                    }
                }.onFailure { Log.w(TAG, "continuación falló", it) }
                acc.toString().trim()
            } else first
        } catch (e: GeminiException) {
            // Errores de la API (key, cuota, etc.): el modo sin streaming fallaría igual.
            if (emitted && acc.isNotBlank()) acc.toString().trim() else throw e
        } catch (e: Exception) {
            if (emitted && acc.isNotBlank()) {
                Log.w(TAG, "streaming cortado; devuelvo lo recibido", e)
                acc.toString().trim()
            } else {
                Log.w(TAG, "streaming falló; uso generateContent", e)
                generate(systemInstruction, turns, temperature, maxOutputTokens)
            }
        }
    }

    /** Busca en ListModels un modelo flash estable que soporte generateContent. */
    private fun discoverModel(preferLite: Boolean): String? {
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
        val lite = flash.filter { it.contains("lite") }
        val notLite = flash.filter { !it.contains("lite") }
        if (preferLite) {
            (lite.firstOrNull { it == FAST_MODEL }
                ?: lite.filter { !it.contains("preview") }.maxOrNull()
                ?: lite.maxOrNull())?.let { return it }
        }
        return notLite.firstOrNull { it == BALANCED_MODEL }
            ?: notLite.filter { !it.contains("preview") }.maxOrNull()
            ?: flash.maxOrNull()
            ?: names.firstOrNull { it.startsWith("gemini") }
    }

    private fun request(body: JSONObject, method: String): Request =
        Request.Builder()
            .url(BASE + modelName + method)
            .header("User-Agent", Http.USER_AGENT)
            .header("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody(JSON_TYPE))
            .build()

    private fun errorFrom(code: Int, raw: String): GeminiException {
        val msg = runCatching { JSONObject(raw).optJSONObject("error")?.optString("message") }.getOrNull().orEmpty()
        return GeminiException(code, msg.ifBlank { "HTTP $code" })
    }

    /** Texto de un objeto de respuesta (ignora las partes de "pensamiento"). */
    private fun textOf(json: JSONObject): String {
        val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.optBoolean("thought", false)) continue
            sb.append(p.optString("text"))
        }
        return sb.toString()
    }

    private fun call(body: JSONObject, timeoutMs: Long = 0): String {
        val client = if (timeoutMs > 0)
            Http.client.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        else Http.client
        client.newCall(request(body, ":generateContent")).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw errorFrom(resp.code, raw)
            val json = JSONObject(raw)
            val candidates = json.optJSONArray("candidates")
            if (candidates == null || candidates.length() == 0) {
                val reason = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                throw GeminiException(200, if (reason.isNotBlank()) "bloqueado: $reason" else "sin respuesta")
            }
            val text = textOf(json).trim()
            if (text.isEmpty()) throw GeminiException(200, "respuesta vacía")
            return text
        }
    }

    /** streamGenerateContent?alt=sse: lee las líneas "data: {...}" a medida que llegan. */
    private fun stream(body: JSONObject, onPiece: (String) -> Unit): String {
        val all = StringBuilder()
        Http.client.newCall(request(body, ":streamGenerateContent?alt=sse")).execute().use { resp ->
            if (!resp.isSuccessful) throw errorFrom(resp.code, resp.body?.string().orEmpty())
            val source = resp.body?.source() ?: throw IOException("stream sin cuerpo")
            var blockReason = ""
            lastFinish = ""
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val json = runCatching { JSONObject(data) }.getOrNull() ?: continue
                json.optJSONObject("error")?.let { err ->
                    throw GeminiException(err.optInt("code", 500), err.optString("message").ifBlank { "error en stream" })
                }
                json.optJSONArray("candidates")?.optJSONObject(0)?.optString("finishReason")
                    ?.takeIf { it.isNotBlank() }?.let { lastFinish = it }
                json.optJSONObject("promptFeedback")?.optString("blockReason")?.takeIf { it.isNotBlank() }?.let { blockReason = it }
                val piece = textOf(json)
                if (piece.isNotEmpty()) {
                    all.append(piece)
                    onPiece(piece)
                }
            }
            val text = all.toString().trim()
            if (text.isEmpty()) throw GeminiException(200, if (blockReason.isNotBlank()) "bloqueado: $blockReason" else "respuesta vacía")
            return text
        }
    }
}
