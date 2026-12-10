package com.garrietta.crescent

import com.garrietta.crescent.core.Templates

/** What a key does. */
enum class KeyKind { CHAR, SHIFT, DELETE, ENTER, SPACE, SYMBOLS, SYMBOLS_MORE, EMOJI }

/**
 * The cap printed on a slot for a given page.
 * [hint] is the long-press / flick-down character shown in the corner;
 * [alts] is the full long-press menu.
 */
data class KeyCap(
    val kind: KeyKind,
    val label: String,
    val hint: String? = null,
    val alts: List<String> = emptyList(),
) {
    val text: String get() = label
}

enum class Page { LETTERS, SYMBOLS, SYMBOLS_MORE }

/** Key caps for every slot, per page. Slots come from core.Templates. */
object Pages {
    private fun ch(label: String, hint: String? = null, vararg more: String): KeyCap {
        val alts = ArrayList<String>()
        if (hint != null) alts.add(hint)
        alts.addAll(more)
        return KeyCap(KeyKind.CHAR, label, hint, alts)
    }

    private fun common(m: MutableMap<String, KeyCap>, symbolsLabel: String) {
        m["r2c8"] = KeyCap(KeyKind.DELETE, "⌫")
        m["r3c0"] = KeyCap(KeyKind.SYMBOLS, symbolsLabel)
        m["r3c1"] = KeyCap(KeyKind.EMOJI, "emoji")
        m["r3c2"] = ch(",", null, ";", ":", "!", "?", "'", "\"")
        m["r3c3"] = KeyCap(KeyKind.SPACE, " ")
        m["r3c3L"] = KeyCap(KeyKind.SPACE, " ")
        m["r3c3R"] = KeyCap(KeyKind.SPACE, " ")
        m["r3c4"] = ch(".", null, "?", "!", "…", "-", "@", "/")
        m["r3c5"] = KeyCap(KeyKind.ENTER, "↵")
    }

    /** A letter's second key on the other half (Templates.TWIN) shows whatever its first one does. */
    private fun twins(m: MutableMap<String, KeyCap>) {
        for ((slot, cap) in m.toList()) {
            if (slot.length == 4 && slot[0] == 'r' && slot[1] in '0'..'2' && slot[2] == 'c') m[slot + Templates.TWIN] = cap
        }
    }

    val letters: Map<String, KeyCap> by lazy {
        val m = HashMap<String, KeyCap>()
        m["r0c0"] = ch("q", "1")
        m["r0c1"] = ch("w", "2")
        m["r0c2"] = ch("e", "3", "é", "è", "ê", "ë", "ē")
        m["r0c3"] = ch("r", "4")
        m["r0c4"] = ch("t", "5", "þ")
        m["r0c5"] = ch("y", "6", "ý", "ÿ")
        m["r0c6"] = ch("u", "7", "ú", "ù", "û", "ü")
        m["r0c7"] = ch("i", "8", "í", "ì", "î", "ï")
        m["r0c8"] = ch("o", "9", "ó", "ò", "ô", "ö", "õ", "ø")
        m["r0c9"] = ch("p", "0")
        m["r1c0"] = ch("a", "@", "á", "à", "â", "ä", "ã", "å", "æ")
        m["r1c1"] = ch("s", "#", "ß", "š")
        m["r1c2"] = ch("d", "&")
        m["r1c3"] = ch("f", "*")
        m["r1c4"] = ch("g", "-", "_")
        m["r1c5"] = ch("h", "+")
        m["r1c6"] = ch("j", "=")
        m["r1c7"] = ch("k", "(")
        m["r1c8"] = ch("l", ")")
        m["r2c0"] = KeyCap(KeyKind.SHIFT, "⇧")
        m["r2c1"] = ch("z", "_")
        m["r2c2"] = ch("x", "$")
        m["r2c3"] = ch("c", "\"", "ç")
        m["r2c4"] = ch("v", "'")
        m["r2c5"] = ch("b", ":")
        m["r2c6"] = ch("n", ";", "ñ")
        m["r2c7"] = ch("m", "/")
        common(m, "123")
        twins(m)
        m
    }

    val symbols: Map<String, KeyCap> by lazy {
        val m = HashMap<String, KeyCap>()
        val r0 = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        val r0alts = listOf("¹½⅓¼", "²", "³¾", "⁴", "", "", "", "", "", "ⁿ∅")
        for (i in r0.indices) m["r0c$i"] = ch(r0[i], null, *r0alts[i].map { it.toString() }.toTypedArray())
        val r1 = listOf("@", "#", "$", "_", "&", "-", "+", "(", ")")
        val none = emptyList<String>()
        val r1alts: List<List<String>> = listOf(none, listOf("№"), listOf("€", "£", "¥", "¢"), none, none, listOf("–", "—", "·"), listOf("±"), listOf("<", "[", "{"), listOf(">", "]", "}"))
        for (i in r1.indices) m["r1c$i"] = ch(r1[i], null, *r1alts[i].toTypedArray())
        m["r2c0"] = KeyCap(KeyKind.SYMBOLS_MORE, "=\\<")
        val r2 = listOf("*", "\"", "'", ":", ";", "!", "?")
        val r2alts: List<List<String>> = listOf(listOf("★", "†"), listOf("“", "”", "«", "»"), listOf("‘", "’", "‹", "›"), none, none, listOf("¡"), listOf("¿"))
        for (i in r2.indices) m["r2c${i + 1}"] = ch(r2[i], null, *r2alts[i].toTypedArray())
        common(m, "ABC")
        m["r3c2"] = ch(",", null, "/", "\\")
        twins(m)
        m
    }

    val symbolsMore: Map<String, KeyCap> by lazy {
        val m = HashMap<String, KeyCap>()
        val r0 = listOf("~", "`", "|", "•", "√", "π", "÷", "×", "¶", "∆")
        for (i in r0.indices) m["r0c$i"] = ch(r0[i])
        val r1 = listOf("£", "€", "¥", "^", "°", "=", "{", "}", "\\")
        for (i in r1.indices) m["r1c$i"] = ch(r1[i])
        m["r2c0"] = KeyCap(KeyKind.SYMBOLS_MORE, "?123")
        val r2 = listOf("%", "/", "[", "]", "<", ">", "✓")
        for (i in r2.indices) m["r2c${i + 1}"] = ch(r2[i])
        common(m, "ABC")
        twins(m)
        m
    }

    fun forPage(p: Page): Map<String, KeyCap> = when (p) {
        Page.LETTERS -> letters
        Page.SYMBOLS -> symbols
        Page.SYMBOLS_MORE -> symbolsMore
    }
}
