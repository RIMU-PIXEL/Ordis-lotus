package com.rimupixel.ordis.brain

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/** Estado del mundo en vivo desde api.warframestat.us (PC). */
object WorldStateClient {
    private const val URL_ES = "https://api.warframestat.us/pc/?language=es"
    private const val URL_DEFAULT = "https://api.warframestat.us/pc/"
    private const val MAX_CHARS = 6000

    /** Palabras clave (sin tildes, en minúscula) -> claves del JSON de warframestat. */
    private val TOPICS: List<Pair<List<String>, List<String>>> = listOf(
        listOf("baro", "ki'teer", "kiteer", "comerciante del vacio", "void trader") to listOf("voidTrader"),
        listOf("fisura", "fisuras", "fissure", "reliquia", "reliquias") to listOf("fissures"),
        listOf("sortie", "incursion", "incursiones") to listOf("sortie"),
        listOf("arconte", "archon") to listOf("archonHunt"),
        listOf("ciclo", "ciclos", "cetus", "llanuras", "eidolon", "noche", "dia") to listOf("cetusCycle"),
        listOf("ciclo", "ciclos", "vallis", "orb", "fortuna") to listOf("vallisCycle"),
        listOf("ciclo", "ciclos", "cambion", "deimos", "fass", "vome", "necralisk") to listOf("cambionCycle"),
        listOf("ciclo", "ciclos", "tierra", "earth") to listOf("earthCycle"),
        listOf("ciclo", "ciclos", "zariman") to listOf("zarimanCycle"),
        listOf("nightwave", "onda nocturna", "ondanocturna", "nora") to listOf("nightwave"),
        listOf("alerta", "alertas", "alert") to listOf("alerts"),
        listOf("invasion", "invasiones") to listOf("invasions"),
        listOf("steel path", "camino de acero", "acero", "teshin") to listOf("steelPath"),
        listOf("duviri", "circuito", "circuit", "espiral") to listOf("duviriCycle"),
    )

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /** Devuelve las claves relevantes del estado del mundo para la pregunta (vacío si no es "en vivo"). */
    fun relevantKeys(question: String): Set<String> {
        val q = " " + norm(question).replace(Regex("[^a-z0-9' ]"), " ") + " "
        val keys = linkedSetOf<String>()
        for ((words, k) in TOPICS) {
            if (words.any { w -> q.contains(" $w ") || (w.length >= 5 && q.contains(w)) }) keys.addAll(k)
        }
        return keys
    }

    fun fetchSummary(keys: Set<String>): String? {
        if (keys.isEmpty()) return null
        val raw = runCatching { Http.get(URL_ES) }.getOrElse { Http.get(URL_DEFAULT) }
        val root = JSONObject(raw)
        val sb = StringBuilder()
        sb.append("Hora del estado del mundo: ").append(root.optString("timestamp")).append('\n')
        for (k in keys) {
            val v = root.opt(k) ?: continue
            sb.append("\n## ").append(k).append('\n')
            sb.append(summarize(k, v)).append('\n')
        }
        return sb.toString().take(MAX_CHARS)
    }

    private fun summarize(key: String, v: Any): String = when (key) {
        "fissures" -> (v as? JSONArray)?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.joinToString("\n") { f ->
                "- ${f.optString("tier")} | ${f.optString("missionType")} | ${f.optString("node")} | " +
                    "${f.optString("enemy")} | acero=${f.optBoolean("isHard")} | tormenta=${f.optBoolean("isStorm")} | " +
                    "quedan ${f.optString("eta")}"
            }
        } ?: v.toString()
        "voidTrader" -> (v as? JSONObject)?.let { b ->
            val inv = b.optJSONArray("inventory")
            val items = if (inv != null) (0 until inv.length()).mapNotNull { inv.optJSONObject(it) }
                .joinToString("\n") { "  · ${it.optString("item")} (${it.optInt("ducats")} ducados, ${it.optInt("credits")} cr)" } else ""
            "activo=${b.optBoolean("active")} | ubicación=${b.optString("location")} | " +
                "llega=${b.optString("startString")} | se va=${b.optString("endString")}" +
                if (items.isNotEmpty()) "\nInventario:\n$items" else ""
        } ?: v.toString()
        "sortie", "archonHunt" -> (v as? JSONObject)?.let { s ->
            val vs = s.optJSONArray("variants") ?: s.optJSONArray("missions")
            val list = if (vs != null) (0 until vs.length()).mapNotNull { vs.optJSONObject(it) }.joinToString("\n") {
                "  · ${it.optString("missionType", it.optString("type"))} en ${it.optString("node")}" +
                    (it.optString("modifier").takeIf { m -> m.isNotBlank() }?.let { m -> " — $m" } ?: "")
            } else ""
            "jefe=${s.optString("boss")} | facción=${s.optString("faction")} | quedan ${s.optString("eta")}\n$list"
        } ?: v.toString()
        else -> compact(v).take(1500)
    }

    private fun compact(v: Any): String = when (v) {
        is JSONObject -> {
            val drop = setOf("id", "activation", "expiry", "rewardTypes", "asString")
            val keys = v.keys().asSequence().filter { it !in drop }.toList()
            keys.joinToString(" | ") { k -> "$k=${compact(v.opt(k) ?: "")}" }
        }
        is JSONArray -> (0 until v.length()).joinToString("; ", "[", "]") { compact(v.opt(it) ?: "") }
        else -> v.toString()
    }
}
