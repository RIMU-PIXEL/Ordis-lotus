package com.rimupixel.ordis

/** Arregla lo que el reconocimiento de voz suele escuchar mal («mira gordis», «una will»). */
object SpeechFix {
    private val FIXES: List<Pair<Regex, String>> = listOf(
        Regex("\\b(?:g|h|j)?ordi[sz]?\\b|\\bor\\s?dis\\b|\\bgordi\\b|\\bortis\\b|\\borbis\\b", RegexOption.IGNORE_CASE) to "Ordis",
        Regex("\\b(?:will|wil|güil|guil|buil|bild|bil)\\b", RegexOption.IGNORE_CASE) to "build",
        Regex("\\b(?:lotos|loto|lotus|lótus|lotu|lotas)\\b", RegexOption.IGNORE_CASE) to "Lotus",
        Regex("\\btao\\b", RegexOption.IGNORE_CASE) to "Tau",
        Regex("\\bwills\\b|\\bbilds\\b", RegexOption.IGNORE_CASE) to "builds",
    )

    fun apply(text: String): String {
        var t = text
        for ((re, rep) in FIXES) t = re.replace(t, rep)
        return t
    }
}
