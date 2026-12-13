package com.rimupixel.ordis.brain

import java.text.Normalizer

/**
 * Arma la búsqueda para la wiki (en inglés) directamente con las palabras del Operador,
 * sin llamar a Gemini: un glosario chico español→inglés + las palabras que quedan sin "relleno".
 */
object SearchTerms {

    data class Query(
        /** Términos del glosario + palabras restantes (lo primero que se busca). */
        val full: String,
        /** Sólo los términos del glosario (segundo intento). */
        val glossary: String,
        /** Posibles títulos exactos: palabras sueltas y pares (para nombres propios como "Brysko"). */
        val titleCandidates: List<String> = emptyList(),
    )

    /** Frases en español (minúscula, sin tildes) -> nombre en inglés de la wiki. */
    private val GLOSSARY: List<Pair<String, String>> = listOf(
        "catalizador orokin" to "Orokin Catalyst", "catalizadores" to "Orokin Catalyst", "catalizador" to "Orokin Catalyst",
        "reactor orokin" to "Orokin Reactor", "reactores" to "Orokin Reactor", "reactor" to "Orokin Reactor",
        "formas" to "Forma", "forma" to "Forma",
        "rivens" to "Riven Mods", "riven" to "Riven Mods",
        "alertas" to "Alerts", "alerta" to "Alerts",
        "incursiones" to "Sortie", "incursion" to "Sortie", "sortie" to "Sortie",
        "fisuras del vacio" to "Void Fissure", "fisura del vacio" to "Void Fissure", "fisuras" to "Void Fissure", "fisura" to "Void Fissure",
        "reliquias" to "Void Relic", "reliquia" to "Void Relic",
        "comerciante del vacio" to "Baro Ki'Teer", "baro" to "Baro Ki'Teer",
        "caceria de arconte" to "Archon Hunt", "fragmentos de arconte" to "Archon Shard", "fragmento de arconte" to "Archon Shard",
        "arcontes" to "Archon Hunt", "arconte" to "Archon Hunt",
        "camino de acero" to "Steel Path", "camino del acero" to "Steel Path", "esencia de acero" to "Steel Essence",
        "ciclos" to "cycle", "ciclo" to "cycle", "clima" to "cycle",
        "onda nocturna" to "Nightwave",
        "armas exaltadas" to "Exalted Weapon", "arma exaltada" to "Exalted Weapon",
        "sistema tau" to "Tau System", "tau" to "Tau System",
        "invasiones" to "Invasion", "invasion" to "Invasion",
        "lich kuva" to "Kuva Lich", "liches" to "Kuva Lich", "liche" to "Kuva Lich",
        "hermanas de parvos" to "Sisters of Parvos", "hermana de parvos" to "Sisters of Parvos",
        "eidolones" to "Eidolon", "llanuras de eidolon" to "Plains of Eidolon", "llanuras" to "Plains of Eidolon",
        "valle del orbe" to "Orb Vallis", "deriva cambion" to "Cambion Drift",
        "enfoque" to "Focus", "foco" to "Focus",
        "arcanos" to "Arcane Enhancement", "arcano" to "Arcane Enhancement",
        "neurodos" to "Neurodes", "neurodo" to "Neurodes",
        "celulas orokin" to "Orokin Cell", "celula orokin" to "Orokin Cell",
        "plastidos" to "Plastids", "cristal de argon" to "Argon Crystal", "cristales de argon" to "Argon Crystal", "argon" to "Argon Crystal",
        "telurio" to "Tellurium", "sensores neurales" to "Neural Sensors", "sensor neural" to "Neural Sensors",
        "modulo de control" to "Control Module", "modulos de control" to "Control Module",
        "nanoesporas" to "Nano Spores", "nano esporas" to "Nano Spores", "ferrita" to "Ferrite",
        "polimeros" to "Polymer Bundle", "polimero" to "Polymer Bundle", "aleaciones" to "Alloy Plate", "aleacion" to "Alloy Plate",
        "ducados" to "Ducats", "creditos" to "Credits", "platino" to "Platinum",
        "supervivencia" to "Survival", "defensa" to "Defense", "excavacion" to "Excavation",
        "intercepcion" to "Interception", "interceptacion" to "Interception", "disrupcion" to "Disruption",
        "espionaje" to "Spy", "sabotaje" to "Sabotage", "exterminio" to "Exterminate", "asesinato" to "Assassination",
        "blindaje" to "Armor", "armadura" to "Armor", "escudos" to "Shields",
        "cefalon" to "Cephalon",
    ).sortedByDescending { it.first.length }

    private val STOPWORDS = setOf(
        "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del", "al", "a", "en", "y", "o", "que",
        "como", "donde", "cual", "cuales", "es", "son", "para", "por", "con", "sin", "me", "mi", "mis", "te", "tu",
        "tus", "se", "lo", "le", "les", "su", "sus", "hay", "esta", "este", "estan", "ese", "esa", "eso", "esto",
        "mejor", "mejores", "conviene", "consigo", "conseguir", "consigue", "farmear", "farmeo", "farmea", "build",
        "armar", "armo", "decime", "dame", "contame", "explicame", "ordis", "operador", "quiero", "puedo", "tengo",
        "necesito", "sobre", "hola", "cuando", "mas", "cuanto", "cuantos", "cuanta", "cuantas", "cuesta", "sirve",
        "usar", "uso", "hace", "hacer", "hago", "tiene", "tienen", "vale", "pena", "algun", "alguna", "alguno",
        "bueno", "buena", "ahora", "hoy", "actual", "actualmente", "momento", "ya", "si", "no", "muy", "pero",
        "entonces", "ser", "va", "van", "voy", "vos", "che", "porfa", "favor", "gracias", "info", "informacion",
        "saber", "sabes", "todo", "todos", "cosa", "cosas", "mucho", "poco", "algo", "nada", "da", "dan", "sale",
        "builds", "bild", "rota", "roto", "armame", "armala", "armalo", "armarla", "armarlo", "modear", "modeo", "meta",
        "subir", "subo", "subirla", "subirlo", "equipar", "top", "tier", "guia", "configurar", "setup", "full",
        "salen", "aparece", "anda", "andan", "activo", "activa", "activas", "activos", "pasa", "otra", "otro",
    )

    /** Palabras que existen como página pero casi nunca son lo que se pregunta. */
    private val GENERIC = setOf(
        "warframe", "warframes", "arma", "armas", "version", "tenes", "idea", "salio", "nuevo", "nueva", "sistema",
        "mision", "misiones", "juego", "dato", "datos", "registros", "lore", "historia", "busca", "buscame", "google",
    )

    fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    fun build(question: String): Query {
        var text = " " + norm(question).replace(Regex("[^a-z0-9' ]+"), " ").replace(Regex("\\s+"), " ").trim() + " "
        val english = linkedSetOf<String>()
        for ((es, en) in GLOSSARY) {
            if (text.contains(" $es ")) {
                english.add(en)
                text = text.replace(" $es ", " ")
            }
        }
        // Nombres oficiales en español (los ~16 mil del juego) -> inglés de la wiki.
        val (official, officialSingle) = OfficialNames.englishFor(text)
        for ((en, es) in official) {
            english.add(en)
            text = text.replace(" $es ", " ")
        }
        val allRest = text.trim().split(' ')
            .filter { it.isNotBlank() && it !in STOPWORDS && it.length > 1 }
        val rest = allRest.take(5)
        val words = allRest.filter { it.length >= 4 && it !in GENERIC }
        fun cap(w: String) = w.split(' ').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
        val pairs = words.zipWithNext { a, b -> cap("$a $b") }
        val candidates = (pairs + words.map { cap(it) } + english.filter { it.contains(' ') } +
            officialSingle.filter { norm(it) !in STOPWORDS && norm(it) !in GENERIC }).distinct()
        val glossary = english.joinToString(" ")
        val full = (english + rest).joinToString(" ")
        return Query(full.trim(), glossary.trim(), candidates)
    }
}
