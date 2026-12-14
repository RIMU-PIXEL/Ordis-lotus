package com.rimupixel.ordis.brain

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

/**
 * Wiki de Warframe en español hecha por la comunidad (warframe.fandom.com/es, CC BY-SA).
 * Sólo de apoyo para la Charla: lore clásico contado con los términos que usan los jugadores hispanos.
 * El contenido nuevo ahí suele ser un esbozo, así que si el texto es corto no se usa.
 */
object FanWikiEs {
    private const val API = "https://warframe.fandom.com/es/api.php"
    private const val MIN_CHARS = 400

    fun fetchLore(title: String, maxChars: Int = 900): WikiClient.Page? {
        val url = API.toHttpUrl().newBuilder()
            .addQueryParameter("action", "parse")
            .addQueryParameter("page", title)
            .addQueryParameter("prop", "wikitext")
            .addQueryParameter("redirects", "1")
            .addQueryParameter("format", "json")
            .addQueryParameter("formatversion", "2")
            .build().toString()
        val parse = JSONObject(Http.get(url)).optJSONObject("parse") ?: return null
        val wt = when (val w = parse.opt("wikitext")) {
            is String -> w
            is JSONObject -> w.optString("*")
            else -> return null
        }
        val text = clean(wt)
        if (text.length < MIN_CHARS) return null
        return WikiClient.Page(parse.optString("title", title), text.take(maxChars))
    }

    /** Quita plantillas {{...}} (anidadas), tablas, refs, etiquetas y marcado; deja texto corrido. */
    internal fun clean(wt: String): String {
        val sb = StringBuilder()
        var depth = 0
        var i = 0
        while (i < wt.length) {
            when {
                wt.startsWith("{{", i) -> { depth++; i += 2 }
                wt.startsWith("}}", i) && depth > 0 -> { depth--; i += 2 }
                wt.startsWith("{|", i) && depth == 0 -> {
                    val end = wt.indexOf("|}", i)
                    i = if (end < 0) wt.length else end + 2
                }
                else -> { if (depth == 0) sb.append(wt[i]); i++ }
            }
        }
        return sb.toString()
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<ref[^>]*/>"), "")
            .replace(Regex("<ref[^>]*>.*?</ref>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<gallery.*?</gallery>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<[^>]+>"), "")
            .replace(Regex("\\[\\[(?:File|Image|Archivo|Imagen|Categoría|Category):[^\\]]*\\]\\]"), "")
            .replace(Regex("\\[\\[([^\\]|]*\\|)?([^\\]]*)\\]\\]"), "$2")
            .replace(Regex("\\[https?://\\S+\\s*([^\\]]*)\\]"), "$1")
            .replace(Regex("'{2,}"), "")
            .replace(Regex("(?m)^=+\\s*([^=]+?)\\s*=+\\s*$"), "$1:")
            .replace(Regex("(?m)^[*#:;]+\\s*"), "")
            .replace(Regex("[ \t]+"), " ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }
}
