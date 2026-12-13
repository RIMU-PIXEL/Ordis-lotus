package com.rimupixel.ordis.brain

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

/** Consulta la wiki oficial de Warframe (MediaWiki API). */
object WikiClient {
    private const val API = "https://wiki.warframe.com/api.php"
    private const val MAX_CHARS_PER_PAGE = 2500

    data class Page(val title: String, val text: String)

    fun search(query: String, limit: Int = 3): List<String> {
        if (query.isBlank()) return emptyList()
        val url = API.toHttpUrl().newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("list", "search")
            .addQueryParameter("srsearch", query)
            .addQueryParameter("srlimit", limit.toString())
            .addQueryParameter("format", "json")
            .addQueryParameter("formatversion", "2")
            .build().toString()
        val json = JSONObject(Http.get(url))
        val arr = json.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.optString("title")?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        }
        return out
    }

    /** De los candidatos, devuelve los que son títulos reales de la wiki (siguiendo redirecciones), en el mismo orden. */
    fun existingTitles(candidates: List<String>): List<String> {
        val c = candidates.filter { it.isNotBlank() }.distinct().take(40)
        if (c.isEmpty()) return emptyList()
        val url = API.toHttpUrl().newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("titles", c.joinToString("|"))
            .addQueryParameter("redirects", "1")
            .addQueryParameter("format", "json")
            .addQueryParameter("formatversion", "2")
            .build().toString()
        val q = JSONObject(Http.get(url)).optJSONObject("query") ?: return emptyList()
        val map = HashMap<String, String>()
        for (key in listOf("normalized", "redirects")) {
            val arr = q.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { map[it.optString("from")] = it.optString("to") }
        }
        val found = HashSet<String>()
        q.optJSONArray("pages")?.let { arr ->
            for (i in 0 until arr.length()) {
                val pg = arr.optJSONObject(i) ?: continue
                if (!pg.has("missing") && !pg.has("invalid")) found.add(pg.optString("title"))
            }
        }
        return c.mapNotNull { orig ->
            var t = orig
            repeat(3) { map[t]?.let { t = it } }
            t.takeIf { it in found }
        }.distinct()
    }

    /** Intenta un extracto en texto plano; si la wiki no tiene TextExtracts, usa el wikitext. */
    fun fetchPage(title: String, maxChars: Int = MAX_CHARS_PER_PAGE): Page? {
        val extract = runCatching { fetchExtract(title) }.getOrNull()
        val text = if (!extract.isNullOrBlank()) extract else runCatching { fetchWikitext(title) }.getOrNull()
        if (text.isNullOrBlank()) return null
        return Page(title, cleanup(text).take(maxChars))
    }

    /**
     * Para la «Charla de Ordis»: extracto en texto plano de una página, priorizando las secciones
     * «Lore» o «Trivia» (al azar si hay ambas). Si la sección es larga, arranca en un párrafo al azar
     * para variar el dato. Devuelve null si no hay texto.
     */
    fun fetchLoreExtract(title: String, maxChars: Int = 1500, random: kotlin.random.Random = kotlin.random.Random): Page? {
        val full = fetchExtract(title)?.let { cleanup(it) }
        if (full.isNullOrBlank()) return null
        val sections = listOf("Lore", "Trivia").mapNotNull { section(full, it) }.filter { it.length >= 250 }
        val body = if (sections.isNotEmpty()) sections[random.nextInt(sections.size)] else full
        var start = 0
        if (body.length > maxChars + 300) {
            val limit = body.length - maxChars
            val breaks = Regex("\n+").findAll(body).map { it.range.last + 1 }.filter { it in 1..limit }.toList()
            if (breaks.isNotEmpty() && random.nextBoolean()) start = breaks[random.nextInt(breaks.size)]
        }
        val text = body.substring(start).replace(Regex("(?m)^=+\\s*([^=]+?)\\s*=+\\s*$"), "$1:").trim().take(maxChars)
        return if (text.isBlank()) null else Page(title, text)
    }

    /** Texto de la sección "== name ==" (con sus subsecciones) hasta la próxima sección de nivel 2. */
    private fun section(extract: String, name: String): String? {
        val m = Regex("(?m)^==\\s*${Regex.escape(name)}\\s*==\\s*$").find(extract) ?: return null
        val rest = extract.substring(m.range.last + 1)
        val next = Regex("(?m)^==[^=].*==\\s*$").find(rest)
        return (if (next != null) rest.substring(0, next.range.first) else rest).trim()
    }

    private fun fetchExtract(title: String): String? {
        val url = API.toHttpUrl().newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("prop", "extracts")
            .addQueryParameter("explaintext", "1")
            .addQueryParameter("redirects", "1")
            .addQueryParameter("titles", title)
            .addQueryParameter("format", "json")
            .addQueryParameter("formatversion", "2")
            .build().toString()
        val pages = JSONObject(Http.get(url)).optJSONObject("query")?.optJSONArray("pages") ?: return null
        if (pages.length() == 0) return null
        return pages.optJSONObject(0)?.optString("extract")
    }

    private fun fetchWikitext(title: String): String? {
        val url = API.toHttpUrl().newBuilder()
            .addQueryParameter("action", "parse")
            .addQueryParameter("page", title)
            .addQueryParameter("prop", "wikitext")
            .addQueryParameter("redirects", "1")
            .addQueryParameter("format", "json")
            .addQueryParameter("formatversion", "2")
            .build().toString()
        val parse = JSONObject(Http.get(url)).optJSONObject("parse") ?: return null
        // formatversion=2 devuelve wikitext como string; v1 como objeto {"*": ...}
        val wt = parse.opt("wikitext")
        return when (wt) {
            is String -> wt
            is JSONObject -> wt.optString("*")
            else -> null
        }
    }

    private fun cleanup(s: String): String =
        s.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<ref[^>]*/>"), "")
            .replace(Regex("<ref[^>]*>.*?</ref>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("\\[\\[(?:File|Image|Archivo):[^\\]]*\\]\\]"), "")
            .replace(Regex("\\[\\[([^\\]|]*\\|)?([^\\]]*)\\]\\]"), "$2")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
}
