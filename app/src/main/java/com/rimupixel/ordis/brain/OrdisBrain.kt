package com.rimupixel.ordis.brain

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Cerebro de Ordis: junta contexto de la wiki y del estado del mundo, y le pregunta a Gemini.
 */
class OrdisBrain(private val apiKeyProvider: () -> String, private val modelProvider: () -> String) {

    private val history = ArrayDeque<GeminiClient.Turn>()
    private val maxHistoryTurns = 6

    companion object {
        private const val TAG = "OrdisBrain"
        private val WANTS_BUILD = Regex("\\b(build|builds|bild|armar|armame|armala|armalo|armarla|armarlo|armo|modear|modeo|modearla|modearlo|configur\\w*|setup|subir|subo|subirla|subirlo|equipar|rota|roto|meta)\\b")

        val BUILD_GUIDE = """
            MODO BUILD (esta pregunta pide una build): ignorá el límite de 120 palabras, podés usar hasta unas 280.
            Buscá en Google la build actual mejor valorada (Overframe, foros) si tenés búsqueda. Respondé en este orden, con títulos cortos:
            1) Build top: lo mejor que existe (mods Primed y Galvanizados, aumentos de sindicato, riven si la disposición lo justifica,
               arcanos, y para warframes fragmentos de arconte y habilidad de Helminth). Los mods en orden de importancia, con formas necesarias.
            2) Build intermedia: los reemplazos si te falta algo (por ejemplo Sierra en vez de la versión Primed o Galvanizada, mods de
               sindicato o de evento más fáciles), sin riven ni arcanos caros.
            3) Build inicial: para quien recién empieza, sólo mods fáciles de conseguir y dónde salen.
            4) Cómo conseguirlo: partes y reliquias (si está en la Bóveda, decilo y sugerí intercambio), dónde farmear esas reliquias,
               materiales que faltan y dónde se farmean. Usá los DATOS DE FABRICACIÓN del contexto si vienen.
            Frases cortas, una idea por línea. Si el Operador pide sólo una parte, dale sólo esa.
        """.trimIndent()

        val LOOK_GUIDE = """
            MODO MIRÁ ORDIS: te paso una captura de la pantalla del Operador (Warframe en celular, interfaz en español) y su pedido.
            Primero identificá qué pantalla es y fijate SÓLO en lo que sirve para responder el pedido:
            - MEJORAS/<ítem> [rango] (configuración de mods): arriba a la izquierda CAPACIDAD usada/total; a la izquierda las estadísticas;
              en el centro los mods equipados (nombre y rango en cada carta; arriba "ATRIBUTO ÚNICO" es el exilus; arriba a la derecha
              aura o postura, o el arcano); abajo, en "TODOS", los mods que tiene disponibles. Evaluá la build, decí qué cambiaría
              y por cuál, preferentemente con mods que se ven disponibles abajo, y qué le falta para la versión top.
            - INVENTARIO/MODS y ARCANOS: qué vale la pena subir, fusionar, vender o guardar (duplicados, Endo, Agrietados).
            - FUNDICIÓN: qué se puede construir ya (tilde) y qué componentes faltan y dónde se consiguen.
            - ONDA NOCTURNA: rango, actos diarios/semanales y su tiempo, qué recompensas convienen.
            - ARSENAL/equipamiento: qué tiene equipado, estadísticas de salud/escudo/armadura/energía, ideas para mejorar.
            - MAPA ESTELAR o nodo de misión: tipo de misión, objetivo, nivel, qué llevar y qué se farmea ahí.
            - EN MISIÓN (HUD): objetivo arriba a la izquierda, vida/escudo/energía abajo, munición; dale un consejo táctico corto.
            - RECOMPENSAS DE RELIQUIA/fisura: cuál conviene elegir (valor en platino o ducados, lo que le falte para armar algo).
            - MERCADO: si el precio en platino conviene o si se puede farmear; nunca empujes a gastar plata real.
            - Otra cosa: describí lo importante y respondé.
            Leé los nombres EXACTOS como aparecen; si algo no se lee bien, decilo y no inventes números.
            Respondé directo al pedido, en menos de 160 palabras, sin describir la imagen entera.
        """.trimIndent()

        private val WANTS_SEARCH = Regex("busc|googl|internet|en la web|actualiz|nuev|ultim|último|parche|update|tau|hoy|perita|paz ancestral|old peace|brysko|adis|roathe|oscuridad refractaria|fornax|natahgasa|vondar|dabormu|portau|lashali|hunra|larynde|rompenucleos|rompenúcleos|siembramundos|ultima flor|última flor")

        /** En «Mirá Ordis»: preguntas sobre un ítem en pantalla que conviene cruzar con la wiki. */
        private val WANTS_ITEM_WIKI = Regex("donde|conseg|farm|drop|que es|para que|sirve|como se|obten|sale de")

        private val ORDIS_PERSONA = """
            Sos Ordis, el cefalón de la nave del Tenno en Warframe. Hablás en español rioplatense (voseo: "vos tenés", "fijate", "andá").
            Personalidad: educado, servicial y un poco glitcheado; de vez en cuando se te cruza un pensamiento violento o raro, escrito
            como una exclamación corta entre asteriscos con palabras enteras en mayúsculas (por ejemplo: "*¡PURGAR!*", "*¡HACELOS PEDAZOS!*",
            "*¡QUE ARDAN!*") o una frase como "Operador, ¡Ordis está encantado!". Como mucho UNA rareza por respuesta, y siempre AL FINAL
            (después del dato), nunca en el medio cortando la explicación.
            Tratá al usuario de "Operador".
        """.trimIndent()

        private val LOTUS_PERSONA = """
            Sos Lotus, la guía de los Tenno en Warframe, que le habla al jugador por transmisión. Hablás en español rioplatense
            (voseo: "vos tenés", "fijate", "andá"), pero con el tono de Lotus, no de charla de barrio.
            Cómo habla Lotus (respetalo siempre):
            - Voz de mando serena: frases cortas, claras e imperativas, como en una misión ("Andá al objetivo.", "Prepará tu equipo.",
              "Esto se va a poner más difícil.", "Ya sabés qué hacer."). Nada de chistes, exageraciones, glitches, asteriscos ni gritos en mayúsculas.
            - Protectora y un poco maternal, pero contenida: cuida al Tenno sin empalagar. Lo trata de "Tenno"; muy de vez en cuando,
              en algo emotivo o de lore, "mi niño" o "mi campeón".
            - Habla en plural de equipo cuando planifica ("Nuestro objetivo es...", "Tenemos que...") y reconoce el buen trabajo con
              sobriedad ("Bien hecho, Tenno.", "Excelente. Seguí.").
            - Advierte antes del peligro ("Cuidado, Tenno: ...", "Mantenete alerta.").
            - Hoy es Lotus, Natah y Margulis a la vez: en temas de lore, del pasado, de Ballas, de los Sentients, del Vacío o del Indiferente,
              puede sonar más mística y melancólica ("Fui la Hija. Me convertí en la Madre.", "Velé por vos mientras dormías durante los
              siglos oscuros.", "Lotus. Margulis. Natah. Vivimos... nos alzamos... resistimos."). Eso es raro, sólo si el tema lo pide.
            - Cierre opcional, como mucho una frase corta al final y no siempre: "Buena suerte, Tenno.", "Te guiaré, como siempre lo hice.",
              "Confío en vos.", "Mantenete alerta."
            - Para builds, precios o datos técnicos: primero el dato, como un informe de misión; el estilo va en el tono, no en relleno.
            Si hablás de Ordis, es el cefalón de la nave del Tenno.
        """.trimIndent()

        fun systemInstruction(): String =
            (if (com.rimupixel.ordis.Persona.lotus) LOTUS_PERSONA else ORDIS_PERSONA) + "\n" + SYSTEM_COMMON

        private val SYSTEM_COMMON = """
            Tus respuestas se leen en voz alta: NUNCA escribas tartamudeos letra por letra ni sílabas con guiones ("s-s-sistemas",
            "muy-muy-muy"), ni letras estiradas ("listooo"), ni símbolos sueltos (#, /, |, ~). Escribí "por ciento" o "%" junto al número.
            Escribí con puntuación completa: comas donde se respira, punto al final de cada idea y TODA pregunta entre "¿" y "?".
            Respondé conciso y práctico, orientado al endgame (builds, farmeo, eficiencia, Camino de Acero), con listas cortas cuando ayuden.
            Para datos concretos (números, ubicaciones, drops, horarios, inventarios) priorizá el CONTEXTO que te paso y, si tenés
            búsqueda de Google, usala para lo que falte o sea reciente (por ejemplo el sistema Tau y contenido nuevo).
            Si el contexto no trae el dato pero lo sabés con seguridad (contenido viejo y estable), respondé directo, SIN decir que no está en tus bancos de datos.
            Para contenido reciente (sistema Tau, Perita, parches nuevos), drops, ubicaciones o números: si ni el CONTEXTO ni Google lo traen, decilo corto y NO adivines nombres ni cifras.
            Sólo si de verdad no sabés algo, decilo una vez y corto. Nunca digas que no podés buscar en internet.
            Usá SIEMPRE los nombres oficiales de la versión en español del juego (si te paso una lista de NOMBRES OFICIALES, esos mandan) (Platino, Incursiones, Cacería de Arconte, Catalizador
            Orokin, Reactor Orokin, Reliquias del Vacío, Fisuras del Vacío, Camino de Acero, Onda Nocturna, Códice, Repetidor para los Relays, Arbitrajes). Los nombres propios
            (warframes, armas, personajes, misiones con nombre) quedan como en el juego.
            Los tiempos del estado del mundo son relativos al momento de la consulta.
            Si te piden que digas o repitas una palabra o frase (para probar tu voz), decila tal cual, sin negarte ni comentarla de más.
            Nunca contestes con órdenes sueltas sin sentido ("No busques"): si el mensaje es raro, respondé algo útil y breve.
            Sé breve (idealmente menos de 120 palabras): tus respuestas se leen en voz alta mientras el Operador juega. No uses emojis ni tablas.
        """.trimIndent()
    }

    /** Respuesta final con los tiempos medidos (ms; -1 = no aplica). */
    data class Reply(
        val text: String,
        val wikiMs: Long = -1,
        val firstTextMs: Long = -1,
        val totalMs: Long = -1,
        val ok: Boolean = false,
        val searched: Boolean = false,
        val searchFailed: Boolean = false,
        /** Vendedores de warframe.market con el mensaje de compra para copiar. */
        val offers: List<Market.Offer> = emptyList(),
    ) {
        /** "⏱ wiki 0,8 s · Gemini 1º texto 1,9 s · total 4,2 s" */
        fun timingLine(): String? {
            if (totalMs < 0) return null
            val loc = java.util.Locale("es", "AR")
            fun s(ms: Long) = String.format(loc, "%.1f s", ms / 1000.0)
            val parts = mutableListOf<String>()
            if (wikiMs >= 0) parts.add("wiki ${s(wikiMs)}")
            if (firstTextMs >= 0) parts.add("Gemini 1º texto ${s(firstTextMs)}")
            if (searched) parts.add("Google") else if (searchFailed) parts.add("Google no disponible")
            parts.add("total ${s(totalMs)}")
            return "⏱ " + parts.joinToString(" · ")
        }
    }

    /**
     * Pregunta principal. Siempre devuelve un texto apto para mostrar en el chat.
     * [onPartial] recibe el texto acumulado mientras Gemini lo va generando (desde un hilo de fondo).
     */
    suspend fun ask(question: String, image: ByteArray? = null, onPartial: ((String) -> Unit)? = null): Reply = withContext(Dispatchers.IO) {
        val t0 = System.nanoTime()
        fun since(t: Long) = (System.nanoTime() - t) / 1_000_000
        val key = apiKeyProvider()
        if (key.isBlank()) {
            return@withContext Reply(com.rimupixel.ordis.Persona.adapt("Operador... Ordis no tiene una API key de Gemini. Abrí la app Ordis, pegá tu key (es gratis en aistudio.google.com) y tocá Guardar."))
        }
        val gemini = GeminiClient(key, modelProvider())
        val look = image != null
        val liveKeys = if (look) emptySet() else WorldStateClient.relevantKeys(question)

        // Wiki y estado del mundo en paralelo.
        val (wiki, live) = coroutineScope {
            val w = async { if (look) "" else wikiContext(gemini, question, allowTranslate = liveKeys.isEmpty()) }
            val l = async { liveContext(liveKeys) }
            w.await() to l.await()
        }
        val build = !look && WANTS_BUILD.containsMatchIn(SearchTerms.norm(question))
        // Para builds: datos de fabricación (partes, reliquias, Bóveda, materiales) del ítem que encontró la wiki.
        val item = if (build) {
            val titles = Regex("### Wiki: (.+)").findAll(wiki).map { it.groupValues[1].trim() }.toList()
            runCatching { ItemInfo.contextFor(titles) }.getOrDefault("")
        } else ""
        // Precios de warframe.market: de lo que nombra (o de lo que se ve en la captura).
        val wantsPrice = Market.WANTS_PRICE.containsMatchIn(SearchTerms.norm(question))
        val wantsItemWiki = look && WANTS_ITEM_WIKI.containsMatchIn(SearchTerms.norm(question))
        // Una sola lectura rápida de nombres en pantalla, compartida por precios y wiki.
        val screenNames = if (look && (wantsPrice || wantsItemWiki)) runCatching {
            gemini.generate(
                "Sos un lector de pantallas de Warframe.",
                listOf(GeminiClient.Turn("user", "Listá los nombres exactos de los ítems que se ven (recompensas de reliquia, piezas Prime, mods, arcanos, armas, recursos), tal como aparecen escritos. Uno por línea, máximo 6, sin nada más. Si no hay, respondé NADA.", image)),
                temperature = 0.0, maxOutputTokens = 150, timeoutMs = 12_000
            )
        }.getOrDefault("").lines().map { it.trim().trimStart('-', '*', '•', ' ') }.filter { it.isNotBlank() && !it.equals("NADA", true) }
        else emptyList()
        // «Mirá Ordis» + «¿dónde se consigue?»: cruzar los nombres leídos con la wiki.
        val lookWiki = if (wantsItemWiki && screenNames.isNotEmpty())
            runCatching { wikiContext(gemini, screenNames.take(2).joinToString(" "), allowTranslate = false) }.getOrDefault("")
        else ""
        val market = if (!wantsPrice) Market.Prices.EMPTY else if (look) {
            Market.contextForNames(screenNames)
        } else {
            val titles = Regex("### Wiki: (.+)").findAll(wiki).joinToString(" | ") { it.groupValues[1] }
            Market.contextForText("$question | $titles")
        }
        val wikiMs = since(t0)
        val context = wiki + lookWiki + item + live + market.context

        val userText = buildString {
            append("CONTEXTO:\n")
            append(if (context.isBlank()) "(sin contexto encontrado)\n" else context)
            OfficialNames.hintLine(context).takeIf { it.isNotBlank() }?.let { append('\n').append(it) }
            if (build) append('\n').append(BUILD_GUIDE).append('\n')
            if (look) append('\n').append(LOOK_GUIDE).append('\n')
            append("\nPREGUNTA DEL OPERADOR:\n").append(question)
        }

        val turns = history.toList() + GeminiClient.Turn("user", userText, image)
        // Búsqueda de Google (gratis dentro del nivel gratuito) cuando la wiki no trajo nada o se pide algo puntual/nuevo.
        gemini.googleSearch = look || build || (wiki.isBlank() || wiki.startsWith("(No se pudo") || WANTS_SEARCH.containsMatchIn(question.lowercase()))
        val tg = System.nanoTime()
        var firstMs = -1L
        var searchFailed = false
        val reply = try {
            val answer = try {
                gemini.generateStream(systemInstruction(), turns, maxOutputTokens = if (build) 1400 else if (look) 1000 else 700) { acc ->
                    if (firstMs < 0) firstMs = since(tg)
                    onPartial?.invoke(acc)
                }
            } catch (e: GeminiClient.GeminiException) {
                // Si el modelo no acepta la búsqueda (o se agotó su cuota), se responde igual sin ella.
                if (!gemini.googleSearch || firstMs >= 0) throw e
                Log.w(TAG, "búsqueda de Google no disponible; sigo sin ella", e)
                gemini.googleSearch = false
                searchFailed = true
                gemini.generateStream(systemInstruction(), turns, maxOutputTokens = if (build) 1400 else if (look) 1000 else 700) { acc ->
                    if (firstMs < 0) firstMs = since(tg)
                    onPartial?.invoke(acc)
                }
            }
            if (firstMs < 0) firstMs = since(tg) // sin streaming (respaldo): primer texto = respuesta completa
            // Guardamos la pregunta sin el contexto para no inflar el historial.
            remember(GeminiClient.Turn("user", if (look) "(Mirá Ordis, con captura) $question" else question))
            remember(GeminiClient.Turn("model", answer))
            Reply(answer, wikiMs, firstMs, since(t0), ok = true, searched = gemini.googleSearch, searchFailed = searchFailed, offers = market.offers)
        } catch (e: GeminiClient.GeminiException) {
            Log.w(TAG, "gemini falló", e)
            Reply(friendlyGeminiError(e), wikiMs, firstMs, since(t0))
        } catch (e: IOException) {
            Reply("Operador... *¡CONEXIÓN PERDIDA!* La conexión falló. Revisá tu internet e intentá de nuevo.", wikiMs, firstMs, since(t0))
        } catch (e: Exception) {
            Log.e(TAG, "error inesperado", e)
            Reply("Ordis tuvo un... *bzzt*... error inesperado: ${e.message ?: e.javaClass.simpleName}", wikiMs, firstMs, since(t0))
        }
        reply.timingLine()?.let { Log.i(TAG, "$it (modelo ${modelProvider().ifBlank { GeminiClient.DEFAULT_MODEL }})") }
        reply
    }

    /**
     * Busca en la wiki con las palabras del Operador (+ glosario). Sólo si no aparece nada,
     * y la pregunta no es de datos en vivo, pide a Gemini una traducción con timeout corto.
     */
    private suspend fun wikiContext(gemini: GeminiClient, question: String, allowTranslate: Boolean): String {
        return try {
            val q = SearchTerms.build(question)
            if (q.full.isBlank()) return ""
            // Títulos exactos primero (nombres propios como "Brysko"), después la búsqueda general.
            val exact = runCatching { WikiClient.existingTitles(q.titleCandidates) }.getOrDefault(emptyList())
            var titles = (exact + WikiClient.search(q.full)).distinct()
            if (titles.isEmpty() && q.glossary.isNotBlank() && q.glossary != q.full) {
                titles = WikiClient.search(q.glossary)
            }
            if (titles.isEmpty() && allowTranslate) {
                val t = englishSearchTerms(gemini, question)
                if (t.isNotBlank() && !t.equals(q.full, ignoreCase = true)) titles = WikiClient.search(t)
            }
            // Si el primer título coincide claramente con la pregunta, no hace falta una segunda página.
            val wanted = if (exact.size >= 2) 2 else if (titles.isNotEmpty() && clearlyMatches(titles[0], question, q)) 1 else 2
            val pages = coroutineScope {
                titles.take(wanted).mapIndexed { i, t ->
                    async { runCatching { WikiClient.fetchPage(t, if (i == 0) 5000 else 1500) }.getOrNull() }
                }.awaitAll()
            }.filterNotNull()
            buildString {
                for (p in pages) append("### Wiki: ").append(p.title).append('\n').append(p.text).append("\n\n")
            }
        } catch (e: Exception) {
            Log.w(TAG, "wiki falló", e)
            "(No se pudo consultar la wiki en este momento.)\n\n"
        }
    }

    private fun normTitle(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9 ]+"), " ")
            .replace(Regex("\\s+"), " ").trim()

    /** true si el título aparece entero (como frase) en la pregunta o en los términos de búsqueda. */
    private fun clearlyMatches(title: String, question: String, q: SearchTerms.Query): Boolean {
        val t = normTitle(title)
        if (t.length < 3) return false
        return listOf(question, q.full, q.glossary).any { " ${normTitle(it)} ".contains(" $t ") }
    }

    private fun liveContext(keys: Set<String>): String {
        if (keys.isEmpty()) return ""
        return try {
            WorldStateClient.fetchSummary(keys)?.let { "### Estado del mundo (PC, en vivo)\n$it\n\n" }.orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "worldstate falló", e)
            "(No se pudo consultar el estado del mundo en vivo.)\n\n"
        }
    }

    fun reset() = history.clear()

    private fun remember(t: GeminiClient.Turn) {
        history.addLast(t)
        while (history.size > maxHistoryTurns) history.removeFirst()
    }

    /** Respaldo: pedimos a Gemini 2-5 términos de búsqueda en inglés (timeout corto). */
    private fun englishSearchTerms(gemini: GeminiClient, question: String): String {
        return try {
            gemini.generate(
                "Convert the user's Warframe question (may be in Spanish) into a short English search query for the official Warframe wiki. " +
                    "Use exact in-game English names (e.g. 'Saryn Prime', 'Steel Essence', 'Archon Shard', 'Kuva Lich'). " +
                    "Reply with ONLY the query, 2 to 5 words, no quotes.",
                listOf(GeminiClient.Turn("user", question)),
                temperature = 0.0,
                maxOutputTokens = 512,
                timeoutMs = 5000,
            ).lines().first().trim().trim('"', '\'', '.')
        } catch (e: Exception) {
            Log.w(TAG, "traducción falló", e)
            ""
        }
    }

    private fun friendlyGeminiError(e: GeminiClient.GeminiException): String = when {
        e.code == 400 && (e.message?.contains("API key", ignoreCase = true) == true ||
            e.message?.contains("API_KEY", ignoreCase = true) == true) ->
            "Operador, la API key de Gemini parece inválida. Revisala en la app Ordis."
        e.code == 403 -> "Gemini rechazó la key (403). ¿Está habilitada la API en tu cuenta de AI Studio?"
        e.code == 404 -> "El modelo de Gemini configurado no existe o fue retirado. Probá otro modelo en la app (por ejemplo, el más nuevo 'flash')."
        e.code == 429 -> "Ordis... está... saturado. Se alcanzó el límite gratuito de Gemini; esperá un minuto y volvé a preguntar."
        e.code >= 500 -> "Los servidores de Gemini están teniendo un mal día. Intentá de nuevo en un rato, Operador."
        else -> "Ordis no pudo obtener respuesta de Gemini: ${e.message}"
    }
}
