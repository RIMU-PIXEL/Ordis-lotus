package com.rimupixel.ordis

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan

/** Limpieza del texto de Ordis: para mostrar (sin asteriscos, glitches en cursiva) y para leer en voz alta. */
object OrdisText {

    private val BULLET = Regex("(?m)^\\s*[*\\-•]\\s+")
    private val HEADING = Regex("(?m)^\\s*#{1,6}\\s*")
    private val LINK = Regex("\\[([^\\]]+)]\\((?:[^)]+)\\)")
    private val CODE = Regex("`+")
    /** **negrita** o *cursiva/glitch* (una sola línea). */
    private val EMPHASIS = Regex("\\*\\*(.+?)\\*\\*|\\*([^*\\n]+?)\\*")
    private val EMOJI = Regex(
        "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{1F1E6}-\\x{1F1FF}\\x{FE0F}\\x{200D}\\x{20E3}]"
    )

    /** Texto para el chat: sin asteriscos; *glitch* en cursiva y **algo** en negrita. */
    fun forDisplay(raw: String): CharSequence {
        val text = raw.replace(HEADING, "").replace(BULLET, "• ").replace(LINK, "$1").replace(CODE, "")
        val out = SpannableStringBuilder()
        var last = 0
        for (m in EMPHASIS.findAll(text)) {
            out.append(text.substring(last, m.range.first))
            val bold = m.groups[1]?.value
            val inner = bold ?: m.groups[2]?.value.orEmpty()
            val start = out.length
            out.append(inner)
            out.setSpan(
                StyleSpan(if (bold != null) Typeface.BOLD else Typeface.ITALIC),
                start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            last = m.range.last + 1
        }
        out.append(text.substring(last))
        // Asteriscos sueltos que hayan quedado.
        var i = out.indexOf("*")
        while (i >= 0) {
            out.delete(i, i + 1)
            i = out.indexOf("*")
        }
        return out
    }

    /** Texto para TTS: sin markdown, sin asteriscos ni emojis (los glitches se leen igual). */
    fun forSpeech(raw: String): String =
        raw.replace(HEADING, "")
            .replace(BULLET, "")
            .replace(LINK, "$1")
            .replace(CODE, "")
            .replace("*", "")
            .replace("_", " ")
            .replace(EMOJI, "")
            .replace("•", "")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{2,}"), "\n")
            .trim()
}
