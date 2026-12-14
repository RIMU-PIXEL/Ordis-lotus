package com.rimupixel.ordis.voice

/**
 * Limpieza de pronunciación SÓLO para el texto que se lee en voz alta (el chat no cambia).
 *
 * Pasos: símbolos raros → tartamudeos con guiones → letras estiradas → MAYÚSCULAS → diccionario Warframe.
 * Para sumar palabras, agregá una línea a [DICTIONARY] (clave como se escribe, valor como se tiene que leer).
 */
object Pronunciation {

    /** Términos de Warframe → grafía que el TTS en español lee bien. Sin distinguir mayúsculas, palabra entera. */
    val DICTIONARY: Map<String, String> = linkedMapOf(
        "Steel Path" to "Stil Paz",
        "Ki'Teer" to "Ki Tír",
        "Grineer" to "Grínier",
        "Corpus" to "Córpus",
        "Infested" to "Infestádos",
        "Infestados" to "Infestádos",
        "Orokin" to "Orókin",
        "Tenno" to "Téno",
        "Lotus" to "Lóutus",
        "Warframes" to "Uórfreims",
        "Warframe" to "Uórfreim",
        "Orbiter" to "Órbiter",
        "Kuva" to "Cúva",
        "Sentients" to "Séntients",
        "Sentient" to "Séntient",
        "Baro" to "Báro",
        "Teshin" to "Téshin",
        "Rivens" to "Rívens",
        "Riven" to "Ríven",
        "Formas" to "Fórmas",
        "Forma" to "Fórma",
        "Relics" to "Rélics",
        "Relic" to "Rélic",
        "Prime" to "Praim",
        "Catalyst" to "Cátalist",
        "Reactor" to "Reáctor",
        "Archon" to "Árcon",
        "Narmer" to "Nármer",
        "Zariman" to "Zárimán",
        "Cetus" to "Cétus",
        "Fortuna" to "Fortúna",
        "Deimos" to "Dáimos",
        "Nightwave" to "Nait uéiv",
        "Arcanes" to "Árqueíns",
        "Arcane" to "Árqueín",
        "Rhino" to "Ráino",
        "Saryn" to "Sárin",
        "Mesa" to "Mésa",
        "Wisp" to "Uisp",
        "Kahl" to "Kal",
        "Stalker" to "Stóker",
        "Lua" to "Lúa",
        "Cephalon" to "Céfalon",
        "Steel Essence" to "Stil Ésens",
        "Endo" to "Éndo",
        "Kuva Lich" to "Cúva Lich",
        // v0.7: más nombres (warframes, armas, recursos, personajes, lugares).
        "Acrithis" to "Acrítis", "Ventkids" to "Vent kids", "Duviri" to "Dubíri", "Codex" to "Códex",
        "Waverider" to "Uéiv ráider", "Sorties" to "Sórtis", "Sortie" to "Sórti", "Platinum" to "Plátinum",
        "Drifter" to "Drífter", "Dominus Thrax" to "Dóminus Trax", "Tau" to "Táu", "Taubound" to "Táu báund",
        "Archon Hunts" to "Cacerías de Árcon", "Archon Hunt" to "Cacería de Árcon", "Archon Shards" to "Fragmentos de Árcon",
        "Excalibur" to "Excálibur", "Loki" to "Lóki", "Trinity" to "Tríniti", "Ember" to "Émber", "Nyx" to "Nix",
        "Banshee" to "Bánshi", "Oberon" to "Óberon", "Nekros" to "Nécros", "Valkyr" to "Válkir", "Zephyr" to "Zéfir",
        "Vauban" to "Vobán", "Equinox" to "Écuinox", "Chroma" to "Cróma", "Mirage" to "Miráash", "Ivara" to "Ivára",
        "Inaros" to "Ináros", "Titania" to "Titánia", "Nidus" to "Nídus", "Octavia" to "Octávia", "Harrow" to "Hárrou",
        "Khora" to "Kóra", "Revenant" to "Révenant", "Garuda" to "Garúda", "Baruuk" to "Barúk", "Hildryn" to "Híldrin",
        "Wukong" to "Uukóng", "Gauss" to "Gaus", "Grendel" to "Gréndel", "Protea" to "Protéa", "Xaku" to "Sháku",
        "Lavos" to "Lávos", "Sevagoth" to "Sevagóz", "Yareli" to "Yaréli", "Gyre" to "Yáir", "Styanax" to "Stáianax",
        "Voruna" to "Vorúna", "Citrine" to "Sítrin", "Kullervo" to "Kúlervo", "Dagath" to "Dágaz", "Qorvex" to "Kórvex",
        "Koumei" to "Koméi", "Temple" to "Témpel", "Caliban" to "Cáliban",
        "Bramma" to "Bráma", "Acceltra" to "Acséltra", "Ignis Wraith" to "Ígnis Reiz", "Soma" to "Sóma",
        "Rubico" to "Rúbico", "Glaive" to "Gleiv", "Nikana" to "Nikána", "Galatine" to "Gálatin", "Phenmor" to "Fénmor",
        "Laetum" to "Létum", "Felarx" to "Félarks", "Incarnon" to "Incárnon", "Tenet" to "Ténet",
        "Neurodes" to "Niúrouds", "Orokin Cell" to "Orókin Sel", "Argon Crystal" to "Árgon Cristal",
        "Tellurium" to "Telúrium", "Nitain" to "Naitéin", "Plastids" to "Plástids", "Rubedo" to "Rubédo",
        "Alloy Plate" to "Áloi Pleit", "Polymer Bundle" to "Pólimer Bándel", "Ferrite" to "Ferráit",
        "Nano Spores" to "Náno Spors", "Oxium" to "Óksium", "Cryotic" to "Craiótic",
        "Kavat" to "Cávat", "Kubrow" to "Kúbrou", "Necramech" to "Nécramec", "Archwing" to "Árchuing", "Railjack" to "Réilyak",
        "Ordis" to "Órdis", "Simaris" to "Simáris", "Konzu" to "Kónzu", "Nef Anyo" to "Nef Ányo", "Ballas" to "Bálas",
        "Albrecht" to "Álbrecht", "Entrati" to "Entráti", "Eleanor" to "Élinor", "Lettie" to "Léti", "Aoi" to "Aói",
        "Quincy" to "Cuínsi", "Amir" to "Amír", "Hunhow" to "Jánjau", "Natah" to "Náta", "Umbra" to "Úmbra",
        "Maroo" to "Marú", "Darvo" to "Dárvo", "Vox Solaris" to "Vóx Soláris", "Solaris" to "Soláris",
        "Eidolon" to "Aidólon", "Vallis" to "Vális", "Cambion" to "Cámbion", "Sanctum Anatomica" to "Sánctum Anatómica",
    )

    /** Siglas que se dejan en mayúsculas (se deletrean) o se reemplazan por una palabra. */
    private val ACRONYMS: Map<String, String> = mapOf(
        "MR" to "maestría",
        "XP" to "XP",
        "PC" to "PC",
        "DPS" to "DPS",
        "HP" to "HP",
        "AFK" to "AFK",
        "AI" to "AI",
        "IA" to "IA",
        "PS" to "PS",
    )

    private const val L = "\\p{L}"
    private const val NOT_WORD_BEFORE = "(?<![\\p{L}\\p{N}'])"
    private const val NOT_WORD_AFTER = "(?![\\p{L}\\p{N}])"

    private val URL = Regex("https?://\\S+")
    private val ELLIPSIS = Regex("(\\.\\s*){2,}|…+")
    private val DASH_PAUSE = Regex("\\s*[—–]+\\s*")
    private val TIMES_PREFIX = Regex("(?<![\\p{L}\\p{N}])[xX×]\\s?(\\d+)(?![\\p{L}\\p{N}])")
    private val TIMES_SUFFIX = Regex("(?<![\\p{L}\\p{N}])(\\d+)\\s?[xX×](?![\\p{L}\\p{N}])")
    private val PLUS_NUMBER = Regex("\\+\\s?(?=\\d)")
    private val PERCENT = Regex("\\s*%")
    private val SLASH_BETWEEN_NUMBERS = Regex("(\\d)\\s*/\\s*(\\d)")
    private val SYMBOLS = Regex("[#/|_~<>\\[\\]{}^=\\\\@]")
    private val REPEATED_PUNCT = Regex("([!¡?¿,;:])\\1+")
    /** Palabras unidas por guiones: "S-sssiistemas", "muy-muy-MUY", "Sí-í-í". */
    private val HYPHEN_CHAIN = Regex("$NOT_WORD_BEFORE$L+(?:-$L+)+$NOT_WORD_AFTER")
    /** Misma letra 3 o más veces seguidas: "LISTOOOO", "sss". */
    private val LETTER_RUN = Regex("($L)\\1{2,}", RegexOption.IGNORE_CASE)
    private val DOUBLE_VOWEL = Regex("([aeiouáéíóú])\\1", RegexOption.IGNORE_CASE)
    private val CAPS_WORD = Regex("$NOT_WORD_BEFORE\\p{Lu}{2,}$NOT_WORD_AFTER")
    private val ROMAN = Regex("^[IVX]+$")
    private val SPACES = Regex("[ \\t]+")
    private val COMMA_FIX = Regex("\\s+([,.;:!?])")
    private val COMMA_DUP = Regex(",(\\s*,)+")
    private val COMMA_BEFORE_STOP = Regex(",\\s*([.!?])")

    /** Palabras reales con vocal doble al principio (no se tocan aunque vengan con tartamudeo). */
    private val REAL_DOUBLE_VOWEL = listOf("lee", "cree", "coo", "zoo", "poo", "dee", "vee", "pree", "ree", "noo")

    private val dictRegex: List<Pair<Regex, String>> by lazy {
        DICTIONARY.entries
            .sortedByDescending { it.key.length }
            .map { (k, v) ->
                val pattern = Regex.escape(k)
                Regex("$NOT_WORD_BEFORE$pattern$NOT_WORD_AFTER", setOf(RegexOption.IGNORE_CASE)) to v
            }
    }

    fun forTts(input: String): String {
        var t = input.replace('’', '\'').replace('‘', '\'')
        t = symbols(t)
        t = HYPHEN_CHAIN.replace(t) { collapseChain(it.value) }
        t = LETTER_RUN.replace(t) { if (ROMAN.matches(it.value)) it.value else it.groupValues[1] }
        t = CAPS_WORD.replace(t) { m -> caps(m.value) }
        for ((re, v) in dictRegex) t = re.replace(t, Regex.escapeReplacement(v))
        return tidy(t)
    }

    private fun symbols(s: String): String {
        var t = URL.replace(s, " el enlace ")
        t = ELLIPSIS.replace(t, ", ")
        t = DASH_PAUSE.replace(t, ", ")
        t = TIMES_PREFIX.replace(t, " por $1 ")
        t = TIMES_SUFFIX.replace(t, "$1 veces")
        t = PLUS_NUMBER.replace(t, " más ")
        t = PERCENT.replace(t, " por ciento")
        t = SLASH_BETWEEN_NUMBERS.replace(t, "$1 de $2")
        t = t.replace("&", " y ")
        t = SYMBOLS.replace(t, " ")
        t = REPEATED_PUNCT.replace(t, "$1")
        return t
    }

    /**
     * "S-sssiistemas" → "sistemas", "s-s-sistemas" → "sistemas", "Sí-í-í" → "Sí", "muy-muy-MUY" → "MUY".
     * Las palabras con guion que no parecen tartamudeo quedan separadas por espacio.
     */
    private fun collapseChain(chain: String): String {
        val parts = chain.split('-').toMutableList()
        var stuttered = false
        // Prefijos de tartamudeo: parte corta que empieza igual que la siguiente, o parte repetida.
        var i = 0
        while (i < parts.size - 1) {
            val a = parts[i].lowercase()
            val b = parts[i + 1].lowercase()
            val repeated = a == b
            val prefix = b.length > a.length &&
                ((a.length <= 2 && b.startsWith(a.first())) || (a.length <= 4 && b.startsWith(a)))
            if (repeated || prefix) {
                parts.removeAt(i)
                stuttered = true
                if (i > 0) i--
            } else i++
        }
        // Ecos al final: "Sí-í-í".
        while (parts.size > 1) {
            val prev = parts[parts.size - 2].lowercase()
            val last = parts.last().lowercase()
            if (last.length <= 2 && prev.endsWith(last)) {
                parts.removeAt(parts.size - 1); stuttered = true
            } else break
        }
        if (!stuttered) return parts.joinToString(" ")
        return parts.joinToString(" ") { fixStutteredWord(it) }
    }

    /** En una palabra tartamudeada, "sssiistemas" → "sistemas" (sólo al principio de la palabra). */
    private fun fixStutteredWord(w: String): String {
        var x = LETTER_RUN.replace(w) { it.groupValues[1] }
        // Consonante inicial repetida: "ssistemas" → "sistemas" (no "ll"/"rr" que son válidas).
        if (x.length > 2 && x[0].equals(x[1], ignoreCase = true) && x[0].lowercaseChar() !in "lrc" && x[0].isLetter()) {
            x = x.substring(1)
        }
        val head = x.take(4).lowercase()
        if (REAL_DOUBLE_VOWEL.none { head.startsWith(it) }) {
            val m = DOUBLE_VOWEL.find(x)
            if (m != null && m.range.first <= 2) x = x.removeRange(m.range.first, m.range.first + 1)
        }
        return x
    }

    private fun caps(word: String): String {
        ACRONYMS[word]?.let { return it }
        if (ROMAN.matches(word)) return word
        return word.lowercase()
    }

    private fun tidy(s: String): String {
        var t = SPACES.replace(s, " ")
        t = COMMA_FIX.replace(t, "$1")
        t = COMMA_DUP.replace(t, ",")
        t = COMMA_BEFORE_STOP.replace(t, "$1")
        t = t.lines().joinToString("\n") { it.trim().trimStart(',', ' ') }
        return t.trim()
    }
}
