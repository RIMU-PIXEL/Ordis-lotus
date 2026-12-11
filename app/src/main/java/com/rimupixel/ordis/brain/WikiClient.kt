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

    /** Intenta un extracto en texto plano; si la wiki no tiene TextExtracts, usa el wikitext. */
    fun fetchPage(title: String, maxChars: Int = MAX_CHARS_PER_PAGE): Page? {
        val extract = runCatching { fetchExtract(title) }.getOrNull()
        val text = if (!extract.isNullOrBlank()) extract else runCatching { fetchWikitext(title) }.getOrNull()
        if (text.isNullOrBlank()) return null
        return Page(title, cleanup(text).take(maxChars))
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
