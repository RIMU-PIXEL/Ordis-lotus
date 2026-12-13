package com.rimupixel.ordis.brain

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek

/**
 * «Avisos en vivo»: compara el estado del mundo (warframestat) con lo que Ordis ya avisó
 * y arma los avisos nuevos. Sin Gemini: frases fijas, así no gasta cuota ni falla por 429.
 * Todo lo que es Android (prefs, voz, burbuja) queda en BubbleService.
 */
object WorldWatch {
    private const val URL_ES = "https://api.warframestat.us/pc/?language=es"
    private const val URL_DEFAULT = "https://api.warframestat.us/pc/"

    /** Tipos de aviso (también son los nombres de las preferencias). */
    const val BARO = "baro"
    const val ALERTS = "alerts"
    const val INVASIONS = "invasions"
    const val TESHIN = "teshin"
    const val ARCHON = "archon"
    const val EVENTS = "events"
    const val CETUS_NIGHT = "cetus_night"
    const val SP_FISSURES = "sp_fissures"
    const val FORTUNA_WARM = "fortuna_warm"
    const val DEIMOS_CYCLE = "deimos_cycle"

    /** Recompensas de invasión que valen un aviso (sin tildes, minúscula; español e inglés). */
    private val GOOD_REWARDS = listOf(
        "catalizador", "catalyst", "reactor", "forma", "exilus", "adaptador", "adapter",
        "arcano", "arcane", "riven", "umbra", "potato"
    )

    data class Notice(
        /** Clave única (no se repite el aviso). */
        val key: String,
        val type: String,
        /** Hasta cuándo vale la pena avisarlo (epoch ms); 0 si no se sabe. */
        val expiresAt: Long,
        /** Lo que dice Ordis, armado a la hora en que lo dice («hace 3 minutos», «quedan...»). */
        val render: (now: Long) -> String,
    ) {
        fun text(now: Long = System.currentTimeMillis()) = render(now)
    }

    data class Result(val notices: List<Notice>, val activeKeys: Map<String, Long>)

    /** Descarga el estado del mundo. Llamar desde Dispatchers.IO. */
    fun fetch(): JSONObject {
        val raw = runCatching { Http.get(URL_ES) }.getOrElse { Http.get(URL_DEFAULT) }
        return JSONObject(raw)
    }

    /**
     * Arma todos los avisos posibles del estado actual (de los tipos habilitados).
     * activeKeys: todas las claves vigentes con su vencimiento (para recordar qué ya se vio).
     */
    fun scan(root: JSONObject, enabled: Set<String>, nowMs: Long = System.currentTimeMillis()): Result {
        val out = mutableListOf<Notice>()
        val keys = linkedMapOf<String, Long>()
        fun add(n: Notice) {
            keys[n.key] = if (n.expiresAt > 0) n.expiresAt else nowMs + 7 * 86_400_000L
            if (n.type in enabled && (n.expiresAt == 0L || n.expiresAt > nowMs + 60_000L)) out += n
        }
        runCatching { baro(root, nowMs)?.let(::add) }
        runCatching { alerts(root, nowMs).forEach(::add) }
        runCatching { invasions(root, nowMs).forEach(::add) }
        runCatching { teshin(root, nowMs)?.let(::add) }
        runCatching { archon(root, nowMs)?.let(::add) }
        runCatching { events(root, nowMs).forEach(::add) }
        runCatching { cetusNight(root, nowMs)?.let(::add) }
        runCatching { spFissures(root, nowMs).forEach(::add) }
        runCatching { fortunaWarm(root, nowMs)?.let(::add) }
        runCatching { deimosCycle(root, nowMs)?.let(::add) }
        return Result(out, keys)
    }

    // ---------- tipos ----------

    private fun baro(root: JSONObject, now: Long): Notice? {
        val t = root.optJSONObject("voidTrader") ?: return null
        val from = time(t.optString("activation")); val to = time(t.optString("expiry"))
        if (from == 0L || to == 0L || now < from || now >= to) return null
        val where = t.optString("location").ifBlank { "un relé" }
        return Notice(
            "baro:" + t.optString("id") + ":" + from, BARO, to) { now ->
            "Operador, Baro Ki'Teer ${ago(from, now, "llegó")} a $where. Se va en ${left(to, now)}. " +
                "Traiga sus ducados."
        }
    }

    private fun alerts(root: JSONObject, now: Long): List<Notice> =
        objects(root.optJSONArray("alerts")).mapNotNull { a ->
            val m = a.optJSONObject("mission") ?: return@mapNotNull null
            val from = time(a.optString("activation")); val to = time(a.optString("expiry"))
            val reward = rewardText(m.optJSONObject("reward"))
            val what = listOfNotNull(
                m.optString("type").takeIf { it.isNotBlank() },
                m.optString("faction").takeIf { it.isNotBlank() }?.let { "contra $it" }
            ).joinToString(" ")
            Notice("alert:" + a.optString("id"), ALERTS, to) { now ->
                "Operador, alerta ${ago(from, now, "nueva")} en ${m.optString("node")}" +
                    (if (what.isNotBlank()) ": $what" else "") +
                    (if (reward.isNotBlank()) ", recompensa $reward" else "") +
                    (if (to > 0) ". Termina en ${left(to, now)}." else ".")
            }
        }

    private fun invasions(root: JSONObject, now: Long): List<Notice> =
        objects(root.optJSONArray("invasions")).mapNotNull { inv ->
            if (inv.optBoolean("completed")) return@mapNotNull null
            val rewards = listOf("attacker", "defender").mapNotNull { side ->
                rewardText(inv.optJSONObject(side)?.optJSONObject("reward")).takeIf { it.isNotBlank() }
            }
            val good = rewards.filter { r -> GOOD_REWARDS.any { norm(r).contains(it) } }
            if (good.isEmpty()) return@mapNotNull null
            val from = time(inv.optString("activation"))
            Notice("inv:" + inv.optString("id"), INVASIONS, 0L) { now ->
                "Operador, invasión ${ago(from, now, "nueva")} en ${inv.optString("node")} con ${good.joinToString(" y ")}."
            }
        }

    private fun teshin(root: JSONObject, now: Long): Notice? {
        val sp = root.optJSONObject("steelPath") ?: return null
        val r = sp.optJSONObject("currentReward") ?: return null
        val name = r.optString("name").ifBlank { return null }
        val to = time(sp.optString("expiry"))
        val cost = r.optInt("cost", 0)
        return Notice("teshin:$name:" + sp.optString("activation"), TESHIN, to) { now ->
            "Operador, Teshin rotó su oferta del Camino de Acero: esta semana tiene $name" +
                (if (cost > 0) " por $cost esencias de acero" else "") +
                (if (to > 0) ". Cambia en ${left(to, now)}." else ".")
        }
    }

    private fun archon(root: JSONObject, now: Long): Notice? {
        val a = root.optJSONObject("archonHunt") ?: return null
        val boss = a.optString("boss").ifBlank { return null }
        val to = time(a.optString("expiry"))
        return Notice("archon:" + a.optString("id"), ARCHON, to) { now ->
            "Operador, nueva caza de arcontes: esta semana toca $boss" +
                (if (to > 0) ". Tiene ${left(to, now)} para completarla." else ".")
        }
    }

    private fun events(root: JSONObject, now: Long): List<Notice> =
        objects(root.optJSONArray("events")).mapNotNull { e ->
            val name = e.optString("description").ifBlank { return@mapNotNull null }
            val to = time(e.optString("expiry"))
            val node = e.optString("node")
            Notice("event:" + e.optString("id"), EVENTS, to) { now ->
                "Operador, evento en curso: $name" + (if (node.isNotBlank()) " en $node" else "") +
                    (if (to > 0) ". Termina en ${left(to, now)}." else ".")
            }
        }

    private fun cetusNight(root: JSONObject, now: Long): Notice? {
        val c = root.optJSONObject("cetusCycle") ?: return null
        if (c.optBoolean("isDay", true)) return null
        val from = time(c.optString("activation")); val to = time(c.optString("expiry"))
        if (to == 0L || to <= now) return null
        return Notice("cetus:" + c.optString("id"), CETUS_NIGHT, to) { now ->
            "Operador, ${if (from > 0 && now - from < 5 * 60_000L) "acaba de caer" else "es"} la noche en las Llanuras de Eidolon. " +
                "Quedan ${left(to, now)} para cazar eidolones."
        }
    }

    /** Calor en el Valle Orbis: dura ~6:40, así que también avisa si arranca en menos de 10 min. */
    private fun fortunaWarm(root: JSONObject, now: Long): Notice? {
        val c = root.optJSONObject("vallisCycle") ?: return null
        val from = time(c.optString("activation")); val to = time(c.optString("expiry"))
        if (to == 0L || to <= now) return null
        val warm = c.optBoolean("isWarm", c.optString("state") == "warm")
        if (warm) {
            return Notice("vallis:" + from / 60_000L, FORTUNA_WARM, to) { n ->
                "Operador, hace calor en el Valle Orbis. Quedan ${left(to, n)}."
            }
        }
        if (to - now > 10 * 60_000L) return null
        val warmEnd = to + 400_000L
        return Notice("vallis:" + to / 60_000L, FORTUNA_WARM, warmEnd) { n ->
            if (n < to) "Operador, el Valle Orbis se calienta en ${left(to, n)}. Dura unos 6 minutos y medio."
            else "Operador, hace calor en el Valle Orbis. Quedan ${left(warmEnd, n)}."
        }
    }

    /** Fass / Vome en el Desierto de Cambion (Deimos), un aviso por ciclo. */
    private fun deimosCycle(root: JSONObject, now: Long): Notice? {
        val c = root.optJSONObject("cambionCycle") ?: return null
        val to = time(c.optString("expiry"))
        if (to == 0L || to <= now) return null
        val st = c.optString("state").lowercase()
        val name = if (st.contains("vome")) "Vome" else if (st.contains("fass")) "Fass" else return null
        return Notice("cambion:" + c.optString("id"), DEIMOS_CYCLE, to) { n ->
            "Operador, en el Desierto de Cambion ahora manda $name. Quedan ${left(to, n)}."
        }
    }

    private fun spFissures(root: JSONObject, now: Long): List<Notice> =
        objects(root.optJSONArray("fissures")).mapNotNull { f ->
            if (!f.optBoolean("isHard") || f.optBoolean("isStorm")) return@mapNotNull null
            val to = time(f.optString("expiry"))
            val from = time(f.optString("activation"))
            Notice("spfis:" + f.optString("id"), SP_FISSURES, to) { now ->
                "Operador, fisura del Camino de Acero ${ago(from, now, "nueva")}: ${f.optString("tier")} " +
                    "${f.optString("missionType")} en ${f.optString("node")}" +
                    (if (to > 0) ", dura ${left(to, now)}." else ".")
            }
        }

    // ---------- reinicio diario / semanal ----------

    /** Recordatorio del reinicio diario (00:00 UTC) y, si falta menos de un día, del semanal (lunes 00:00 UTC). */
    fun resetReminder(nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
        val now = Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC)
        val daily = now.toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC)
        val weekly = now.toLocalDate().with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atStartOfDay(ZoneOffset.UTC)
        val local = daily.withZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
        val sb = StringBuilder("Operador, faltan ${span(ChronoUnit.MILLIS.between(now, daily))} para el reinicio diario, " +
            "a las $local. No olvide sus misiones diarias: incursión, ofrendas de los sindicatos y desafíos de Onda Nocturna.")
        val toWeekly = ChronoUnit.MILLIS.between(now, weekly)
        if (toWeekly <= 86_400_000L) {
            sb.append(" Y el reinicio semanal también es en ${span(toWeekly)}: Teshin, caza de arcontes, Circuito y Onda Nocturna semanal.")
        }
        return sb.toString()
    }

    // ---------- ayudas ----------

    private fun objects(arr: JSONArray?): List<JSONObject> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }

    /** Fecha ISO de warframestat a epoch ms (0 si no se puede leer). */
    fun time(s: String?): Long =
        if (s.isNullOrBlank() || s == "null") 0L else runCatching { Instant.parse(s).toEpochMilli() }.getOrElse {
            runCatching { ZonedDateTime.parse(s).toInstant().toEpochMilli() }.getOrDefault(0L)
        }

    /** «llegó hace 3 minutos» / «nueva» según cuánto hace que empezó. */
    private fun ago(from: Long, now: Long, verb: String): String {
        if (from <= 0) return verb
        val min = ((now - from) / 60_000L).toInt()
        return when {
            min < 1 -> "$verb ahora mismo"
            min == 1 -> "$verb hace 1 minuto"
            min < 60 -> "$verb hace $min minutos"
            else -> verb
        }
    }

    private fun left(to: Long, now: Long): String = span(to - now)

    /** Duración en palabras: «2 horas y 5 minutos», «3 días y 4 horas», «12 minutos». */
    fun span(ms: Long): String {
        val totalMin = maxOf(1L, ms / 60_000L)
        val d = totalMin / 1440; val h = (totalMin % 1440) / 60; val m = totalMin % 60
        fun u(n: Long, one: String, many: String) = "$n ${if (n == 1L) one else many}"
        return when {
            d > 0 -> if (h > 0) "${u(d, "día", "días")} y ${u(h, "hora", "horas")}" else u(d, "día", "días")
            h > 0 -> if (m > 0) "${u(h, "hora", "horas")} y ${u(m, "minuto", "minutos")}" else u(h, "hora", "horas")
            else -> u(m, "minuto", "minutos")
        }
    }

    /** Recompensa de warframestat a texto: «Catalizador Orokin, 10 000 créditos». */
    fun rewardText(r: JSONObject?): String {
        if (r == null) return ""
        val parts = mutableListOf<String>()
        r.optJSONArray("items")?.let { arr -> for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { parts.add(OfficialNames.toSpanish(it)) } }
        objects(r.optJSONArray("countedItems")).forEach { c ->
            val name = c.optString("type").ifBlank { c.optString("key") }
            if (name.isNotBlank()) {
                val n = c.optInt("count", 1)
                val es = OfficialNames.toSpanish(name)
                parts += if (n > 1) "$n $es" else es
            }
        }
        val credits = r.optInt("credits", 0)
        if (credits > 0 && parts.isEmpty()) parts += "$credits créditos"
        return parts.joinToString(", ")
    }

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
}
