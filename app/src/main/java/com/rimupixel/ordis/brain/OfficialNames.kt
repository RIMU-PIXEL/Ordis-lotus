package com.rimupixel.ordis.brain

import android.content.Context
import android.util.Log
import java.text.Normalizer

/**
 * Nombres oficiales del juego inglés -> español (assets/names_es.tsv, ~16 mil).
 * Fuente: Warframe Public Export Plus (browse.wf), datos de Digital Extremes.
 *  - [hintsFor]: qué nombres en inglés aparecen en el contexto de la wiki, con su versión en español.
 *  - [englishFor]: nombres oficiales en español que dijo el Operador, pasados al inglés para buscar en la wiki.
 */
object OfficialNames {
    private const val TAG = "OfficialNames"
    private const val MAX_WORDS = 4

    /** inglés en minúscula -> (inglés original, español) */
    @Volatile private var byEn: Map<String, Pair<String, String>> = emptyMap()
    /** español normalizado (sin tildes, minúscula) -> inglés */
    @Volatile private var byEs: Map<String, String> = emptyMap()
    @Volatile private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            try {
                val en = HashMap<String, Pair<String, String>>(24000)
                val es = HashMap<String, String>(24000)
                context.applicationContext.assets.open("names_es.tsv").bufferedReader().useLines { lines ->
                    for (line in lines) {
                        val tab = line.indexOf('\t')
                        if (tab <= 0) continue
                        val e = line.substring(0, tab)
                        val s = line.substring(tab + 1)
                        en[e.lowercase()] = e to s
                        es.putIfAbsent(norm(s), e)
                    }
                }
                byEn = en; byEs = es
                Log.i(TAG, "nombres cargados: ${en.size}")
            } catch (e: Exception) {
                Log.w(TAG, "no se pudieron cargar los nombres", e)
            }
            loaded = true
        }
    }

    fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9' ]+"), " ").replace(Regex("\\s+"), " ").trim()

    /** Pares "Inglés = Español" para los nombres que aparecen (con mayúscula) en [text]. */
    fun hintsFor(text: String, max: Int = 30): List<Pair<String, String>> {
        val map = byEn
        if (map.isEmpty() || text.isBlank()) return emptyList()
        val words = Regex("[A-Za-z0-9'\\-]+").findAll(text).map { it.value }.toList()
        val found = LinkedHashMap<String, Pair<String, String>>()
        var i = 0
        while (i < words.size && found.size < max) {
            var matched = 0
            if (words[i][0].isUpperCase()) {
                for (n in minOf(MAX_WORDS, words.size - i) downTo 1) {
                    val phrase = words.subList(i, i + n).joinToString(" ")
                    val hit = map[phrase.lowercase()] ?: continue
                    if (n == 1 && phrase.length < 4) continue
                    found.putIfAbsent(hit.first, hit)
                    matched = n
                    break
                }
            }
            i += if (matched > 0) matched else 1
        }
        return found.values.toList()
    }

    /** Nombre exacto en español (o el mismo si no hay). "10 Neural Sensors" -> "10 Sensores neuronales". */
    fun toSpanish(name: String): String {
        val m = Regex("^(\\d+\\s+)?(.+)$").find(name.trim()) ?: return name
        val es = byEn[m.groupValues[2].lowercase()]?.second ?: return name
        return m.groupValues[1] + es
    }

    /** Línea para el prompt, o "" si no hay nombres. */
    fun hintLine(text: String): String {
        val h = hintsFor(text)
        if (h.isEmpty()) return ""
        return "NOMBRES OFICIALES EN ESPAÑOL (usá estos en la respuesta, no el inglés): " +
            h.joinToString("; ") { "${it.first} = ${it.second}" } + "\n"
    }

    /**
     * Busca nombres oficiales en español dentro de [normText] (ya normalizado, con espacios a los lados).
     * Devuelve (inglés, frase española) de las coincidencias de 2+ palabras, y por separado las de una palabra.
     */
    fun englishFor(normText: String): Pair<List<Pair<String, String>>, List<String>> {
        val map = byEs
        if (map.isEmpty()) return emptyList<Pair<String, String>>() to emptyList()
        val words = normText.trim().split(' ').filter { it.isNotBlank() }
        val multi = mutableListOf<Pair<String, String>>()
        val single = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            var matched = 0
            for (n in minOf(MAX_WORDS, words.size - i) downTo 1) {
                val phrase = words.subList(i, i + n).joinToString(" ")
                val en = map[phrase] ?: continue
                if (n == 1) {
                    if (phrase.length >= 6) single.add(en)
                } else multi.add(en to phrase)
                matched = n
                break
            }
            i += if (matched > 1) matched else 1
        }
        return multi to single
    }
}
