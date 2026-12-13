package com.rimupixel.ordis.brain

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Datos de fabricación de un warframe, arma o compañero (api.warframestat.us/items):
 * partes, reliquias que las sueltan, si está en la Bóveda, materiales, polaridades, maestría y disposición de riven.
 */
object ItemInfo {
    private const val TAG = "ItemInfo"

    /** Texto de contexto para el primer título que sea un ítem fabricable; "" si ninguno. */
    fun contextFor(titles: List<String>): String {
        for (t in titles.take(3)) {
            val item = runCatching { find(t) }.onFailure { Log.w(TAG, "falló $t", it) }.getOrNull() ?: continue
            return describe(item)
        }
        return ""
    }

    private fun find(name: String): JSONObject? {
        val url = "https://api.warframestat.us/items/search/" +
            URLEncoder.encode(name.lowercase(), "UTF-8").replace("+", "%20") + "?language=en"
        val arr = JSONArray(Http.get(url))
        var best: JSONObject? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("name").equals(name, ignoreCase = true)) { best = o; break }
        }
        return best
    }

    private fun describe(o: JSONObject): String = buildString {
        val name = o.optString("name")
        append("### Datos de fabricación: ").append(name).append('\n')
        o.optString("category").takeIf { it.isNotBlank() }?.let { append("Categoría: ").append(it).append('\n') }
        if (o.has("masteryReq")) append("Maestría requerida: ").append(o.optInt("masteryReq")).append('\n')
        if (o.has("disposition")) append("Disposición de riven: ").append(o.optInt("disposition")).append(" de 5\n")
        o.optJSONArray("polarities")?.takeIf { it.length() > 0 }?.let { p ->
            append("Polaridades: ").append((0 until p.length()).joinToString(", ") { p.optString(it) }).append('\n')
        }
        if (o.optBoolean("isPrime")) {
            append(if (o.optBoolean("vaulted")) "EN LA BÓVEDA (vaulted): las reliquias ya no caen; se consiguen por intercambio o en el regreso de Prime Resurgence.\n"
                   else "Fuera de la Bóveda: las reliquias se farmean normalmente.\n")
        }
        o.optInt("buildPrice", 0).takeIf { it > 0 }?.let { append("Costo de fabricación: ").append(it).append(" créditos\n") }
        val comps = o.optJSONArray("components") ?: JSONArray()
        if (comps.length() > 0) append("Partes y cómo se consiguen:\n")
        for (i in 0 until comps.length()) {
            val c = comps.optJSONObject(i) ?: continue
            val cname = c.optString("name")
            val count = c.optInt("itemCount", 1)
            val drops = c.optJSONArray("drops") ?: JSONArray()
            val relics = linkedSetOf<String>()
            val places = linkedSetOf<String>()
            for (j in 0 until drops.length()) {
                val loc = drops.optJSONObject(j)?.optString("location").orEmpty()
                if (loc.isBlank()) continue
                if (loc.contains("Relic")) relics.add(loc.replace(Regex("\\s*\\((Intact|Exceptional|Flawless|Radiant)\\)"), "").replace(" Relic", ""))
                else places.add(loc)
            }
            append("- ").append(if (count > 1) "$count × " else "").append(cname)
            when {
                relics.isNotEmpty() -> append(": reliquias ").append(relics.take(5).joinToString(", "))
                places.isNotEmpty() -> append(": ").append(places.take(3).joinToString("; "))
            }
            append('\n')
        }
        append('\n')
    }
}
