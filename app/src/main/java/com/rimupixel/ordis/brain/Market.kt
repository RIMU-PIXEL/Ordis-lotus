package com.rimupixel.ordis.brain

import android.util.Log
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject

/**
 * Precios de warframe.market (PC). Lista de ítems (nombres en inglés y español) cacheada en memoria
 * por 12 h; precios en vivo por ítem con /v2/orders/item/{slug}/top.
 */
object Market {
    private const val TAG = "OrdisMarket"
    private const val API = "https://api.warframe.market/v2"

    private class Item(val slug: String, val nameEs: String, val nameEn: String, val en: String, val es: String, val enTok: Set<String>, val esTok: Set<String>)

    /** Vendedor más barato de un ítem, con el mensaje listo para pegar en el chat del juego. */
    data class Offer(val itemEs: String, val seller: String, val platinum: Int, val ingame: Boolean, val whisper: String)

    /** Resultado de una búsqueda de precios: bloque para Gemini + ofertas para copiar. */
    data class Prices(val context: String, val offers: List<Offer>) { companion object { val EMPTY = Prices("", emptyList()) } }

    @Volatile private var items: List<Item> = emptyList()
    @Volatile private var loadedAt = 0L

    /** ¿La pregunta habla de precios / platino / vender? */
    val WANTS_PRICE = Regex("\\b(precio\\w*|platino|plat|plats|vale|valen|vales|market|mercado|vend\\w*|compr\\w*|cuanto sale|cuanto cuesta|caro|cara|barato|barata|tradear|trade\\w*)\\b")

    private fun norm(s: String) = OfficialNames.norm(s)
    private fun tokens(s: String) = norm(s).split(' ').filter { it.length > 1 && it != "de" && it != "del" && it != "la" && it != "el" }.toSet()

    private fun ensureItems(): List<Item> {
        val now = System.currentTimeMillis()
        if (items.isNotEmpty() && now - loadedAt < 12 * 3_600_000L) return items
        val raw = Http.get("$API/items", mapOf("Language" to "es"))
        val arr = JSONObject(raw).getJSONArray("data")
        val out = ArrayList<Item>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val i18n = o.optJSONObject("i18n") ?: continue
            val en = i18n.optJSONObject("en")?.optString("name").orEmpty()
            val es = i18n.optJSONObject("es")?.optString("name").orEmpty().ifBlank { en }
            if (en.isBlank()) continue
            out += Item(o.optString("slug"), es, en, norm(en), norm(es), tokens(en), tokens(es))
        }
        items = out.sortedByDescending { maxOf(it.en.length, it.es.length) }
        loadedAt = now
        return items
    }

    /** Ítems cuyo nombre (inglés o español) aparece entero en [text]; los más largos primero, sin solaparse. */
    private fun mentioned(text: String, max: Int): List<Item> {
        var t = " " + norm(text) + " "
        val found = mutableListOf<Item>()
        for (it in ensureItems()) {
            if (found.size >= max) break
            val hit = listOf(it.en, it.es).firstOrNull { n -> n.length >= 4 && t.contains(" $n ") } ?: continue
            found += it
            t = t.replace(" $hit ", " | ")
        }
        return found
    }

    /** El ítem que mejor coincide con un nombre leído en pantalla (por palabras). */
    private fun bestMatch(name: String): Item? {
        val q = tokens(name)
        if (q.isEmpty()) return null
        val n = norm(name)
        ensureItems().firstOrNull { it.en == n || it.es == n }?.let { return it }
        var best: Item? = null; var score = 0.0
        for (it in items) {
            for (tok in listOf(it.enTok, it.esTok)) {
                if (tok.isEmpty()) continue
                val inter = q.count { it in tok }
                val s = inter.toDouble() / (q.size + tok.size - inter)
                if (s > score) { score = s; best = it }
            }
        }
        return if (score >= 0.6) best else null
    }

    private fun priceLine(item: Item): Pair<String, Offer?>? = runCatching {
        val d = JSONObject(Http.get("$API/orders/item/${item.slug}/top")).getJSONObject("data")
        fun list(k: String) = d.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
        val sellOrders = list("sell").filter { it.optInt("platinum") > 0 }
        val sell = sellOrders.map { it.optInt("platinum") }
        val buy = list("buy").map { it.optInt("platinum") }.filter { it > 0 }
        if (sell.isEmpty() && buy.isEmpty()) return@runCatching "- ${item.nameEs}: sin órdenes activas ahora" to null
        // El más barato; a igual precio, el que está en el juego.
        val best = sellOrders.minWithOrNull(compareBy<JSONObject>({ it.optInt("platinum") },
            { if (it.optJSONObject("user")?.optString("status") == "ingame") 0 else 1 }))
        val offer = best?.let { o ->
            val user = o.optJSONObject("user")
            val name = user?.optString("ingameName").orEmpty()
            if (name.isBlank()) null else {
                val rank = if (o.has("rank")) " (rank ${o.optInt("rank")})" else ""
                val p = o.optInt("platinum")
                Offer(item.nameEs, name, p, user?.optString("status") == "ingame",
                    "/w $name Hi! I want to buy: \"${item.nameEn}$rank\" for $p platinum. (warframe.market)")
            }
        }
        val line = buildString {
            append("- ").append(item.nameEs).append(": ")
            if (sell.isNotEmpty()) append("venden desde ${sell.min()} p (las 5 más baratas: ${sell.sorted().take(5).joinToString("/")})")
            if (buy.isNotEmpty()) { if (sell.isNotEmpty()) append("; "); append("compran hasta ${buy.max()} p") }
        }
        line to offer
    }.onFailure { e -> Log.w(TAG, "precio de ${item.slug} falló", e) }.getOrNull()

    private suspend fun block(found: List<Item>): Prices {
        if (found.isEmpty()) return Prices.EMPTY
        val res = coroutineScope { found.map { async { priceLine(it) } }.awaitAll() }.filterNotNull()
        if (res.isEmpty()) return Prices.EMPTY
        val ctx = "\n### Precios en warframe.market (PC, jugadores en línea, ahora)\n" + res.joinToString("\n") { it.first } +
            "\n(Usá estos precios; decí cuál conviene y redondeá. 'p' = platino. El mensaje para comprarle al vendedor más barato " +
            "aparece aparte con un botón de copiar: no escribas el mensaje ni el nombre del vendedor.)\n"
        return Prices(ctx, res.mapNotNull { it.second })
    }

    /** Precios de los ítems nombrados en [text] (pregunta + títulos de wiki). */
    suspend fun contextForText(text: String, max: Int = 4): Prices =
        runCatching { block(mentioned(text, max)) }.onFailure { Log.w(TAG, "market", it) }.getOrDefault(Prices.EMPTY)

    /** Precios de nombres leídos en una captura (uno por línea). */
    suspend fun contextForNames(names: List<String>, max: Int = 6): Prices = runCatching {
        block(names.mapNotNull { bestMatch(it) }.distinctBy { it.slug }.take(max))
    }.onFailure { Log.w(TAG, "market", it) }.getOrDefault(Prices.EMPTY)
}
