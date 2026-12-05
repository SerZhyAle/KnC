package com.sza.knc.desktop.ui

/** A menu label with its `&` marker removed and the mnemonic it marked or was given. */
data class DesktopMenuLabel(val text: String, val mnemonic: Char?)

/**
 * Menu mnemonics: a label may mark its letter with `&`; the other labels of the same menu get the
 * first free letter, word starts first, so every item of a menu stays reachable from the keyboard.
 */
object DesktopMnemonics {
    private const val MARKER = '&'

    fun assign(rawLabels: List<String>): List<DesktopMenuLabel> {
        val used = mutableSetOf<Char>()
        val marked = rawLabels.map { raw ->
            val index = raw.indexOf(MARKER)
            if (index >= 0 && index + 1 < raw.length && raw[index + 1].isLetterOrDigit()) {
                val letter = raw[index + 1]
                used += letter.lowercaseChar()
                DesktopMenuLabel(raw.removeRange(index, index + 1), letter)
            } else {
                null
            }
        }
        return rawLabels.mapIndexed { position, raw ->
            marked[position] ?: run {
                val text = raw.replace(MARKER.toString(), "")
                val letter = freeLetter(text, used)
                if (letter != null) used += letter.lowercaseChar()
                DesktopMenuLabel(text, letter)
            }
        }
    }

    private fun freeLetter(text: String, used: Set<Char>): Char? {
        val wordStarts = text.indices
            .filter { index -> text[index].isLetter() && (index == 0 || !text[index - 1].isLetter()) }
            .map { index -> text[index] }
        val letters = text.filter { it.isLetter() }.toList()
        return (wordStarts + letters).firstOrNull { it.lowercaseChar() !in used }
    }
}
