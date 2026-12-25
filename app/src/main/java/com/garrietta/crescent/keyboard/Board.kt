package com.garrietta.crescent.keyboard

import com.garrietta.crescent.R
import com.garrietta.crescent.core.Templates

/** What a key does. The last two stand in the empty side of a one-thumb layout: bring the keys over, and back to both thumbs. */
enum class KeyKind {
    CHAR, SHIFT, DELETE, ENTER, SPACE, SYMBOLS, SYMBOLS_MORE, LETTERS, EMOJI, COMMAND, FLIP, WIDE;

    /** Not for typing: only a touch right on it counts, never one that lands near. */
    val aside: Boolean get() = this == FLIP || this == WIDE
}

/** The keys of the edit board. */
enum class Command(val icon: Int, val label: String) {
    UNDO(R.drawable.ic_undo, "Undo"),
    REDO(R.drawable.ic_redo, "Redo"),
    ALL(R.drawable.ic_selectall, "Select all"),
    CUT(R.drawable.ic_cut, "Cut"),
    COPY(R.drawable.ic_copy, "Copy"),
    PASTE(R.drawable.ic_paste, "Paste"),
    SELECT(R.drawable.ic_select, "Select"),
    HOME(R.drawable.ic_wordleft, "Line start"),
    END(R.drawable.ic_wordright, "Line end"),
    LEFT(R.drawable.ic_leftarrow, "Left"),
    RIGHT(R.drawable.ic_rightarrow, "Right"),
    UP(R.drawable.ic_up, "Up"),
    DOWN(R.drawable.ic_down, "Down"),
    DELETE_WORD(R.drawable.ic_delete, "Delete word");

    /** Arrows speak for themselves; the others carry their name under the icon. */
    val arrow: Boolean get() = this == LEFT || this == RIGHT || this == UP || this == DOWN
    /** Held down, it repeats. */
    val repeats: Boolean get() = arrow || this == DELETE_WORD || this == UNDO || this == REDO
}

/** Tools that can sit on the arc round the space bar, and on the word line's tray. */
enum class Tool(val id: String, val icon: Int, val label: String) {
    CLIPBOARD("clip", R.drawable.ic_clip, "Clipboard"),
    EMOJI("emoji", R.drawable.ic_emoji, "Emoji"),
    VOICE("voice", R.drawable.ic_mic, "Voice"),
    EDIT("edit", R.drawable.ic_edit, "Edit"),
    LAYOUT("layout", R.drawable.ic_layout, "Layout"),
    SETTINGS("settings", R.drawable.ic_sliders, "Settings"),
    SWITCH("switch", R.drawable.ic_globe, "Other keyboard"),
    HIDE("hide", R.drawable.ic_hide, "Hide");

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }

        /** The five on the arc: whatever is stored, repaired to five different tools. */
        fun arc(stored: String): List<Tool> {
            val picked = stored.split(',').mapNotNull { of(it.trim()) }.distinct().take(5)
            return (picked + listOf(CLIPBOARD, EMOJI, VOICE, EDIT, LAYOUT, SETTINGS, SWITCH).filter { it !in picked }).take(5)
        }
    }
}

/** What is written on a key and what holding it offers. */
class KeyCap(
    val kind: KeyKind,
    val label: String,
    val hint: String? = null,
    val alts: List<String> = emptyList(),
    val icon: Int = 0,
    val command: Command? = null,
    /** A quieter stone, for keys that aren't typed. */
    val quiet: Boolean = kind != KeyKind.CHAR && kind != KeyKind.SPACE && kind != KeyKind.ENTER,
    val name: String = label,
) {
    val isLetter: Boolean get() = kind == KeyKind.CHAR && label.length == 1 && label[0].isLetter()
}

/** A set of keys. The first three live on the fitted layout; the rest are plain grids. */
enum class Board(val fitted: Boolean) {
    LETTERS(true), SYMBOLS(true), SYMBOLS_MORE(true), NUMBER(false), PHONE(false), DATETIME(false), PIN(false), EDIT(false)
}

/** Key caps for every slot of the fitted layout (slots come from core.Templates), and the grids. */
object Pages {
    private fun ch(label: String, hint: String? = null, vararg more: String): KeyCap {
        val alts = ArrayList<String>()
        if (hint != null) alts.add(hint)
        alts.addAll(more)
        return KeyCap(KeyKind.CHAR, label, hint, alts)
    }

    private fun quiet(label: String, vararg more: String) = KeyCap(KeyKind.CHAR, label, null, more.toList(), quiet = true)
    private fun cmd(c: Command) = KeyCap(KeyKind.COMMAND, c.label, icon = c.icon, command = c)

    val SPACE = KeyCap(KeyKind.SPACE, " ", name = "Space")
    val ENTER = KeyCap(KeyKind.ENTER, "\n", name = "Enter")
    val DELETE = KeyCap(KeyKind.DELETE, "", icon = R.drawable.ic_delete, name = "Delete")
    val SHIFT = KeyCap(KeyKind.SHIFT, "", icon = R.drawable.ic_shift, name = "Shift")
    val EMOJI = KeyCap(KeyKind.EMOJI, "", icon = R.drawable.ic_emoji, name = "Emoji")
    val TO_LEFT = KeyCap(KeyKind.FLIP, "", icon = R.drawable.ic_left, name = "Move the keys to the left thumb")
    val TO_RIGHT = KeyCap(KeyKind.FLIP, "", icon = R.drawable.ic_right, name = "Move the keys to the right thumb")
    val TO_SPLIT = KeyCap(KeyKind.WIDE, "", icon = R.drawable.ic_layout, name = "Back to the split keyboard")
    val TO_CURVED = KeyCap(KeyKind.WIDE, "", icon = R.drawable.ic_curved, name = "Back to both thumbs")
    private val LETTERS = KeyCap(KeyKind.LETTERS, "ABC", name = "Letters")
    private val SYMBOLS = KeyCap(KeyKind.SYMBOLS, "123", name = "Numbers and symbols")
    private val MORE = KeyCap(KeyKind.SYMBOLS_MORE, "=\\<", name = "More symbols")

    private fun common(m: MutableMap<String, KeyCap>, letters: Boolean) {
        m["r2c8"] = DELETE
        m["r3c0"] = if (letters) SYMBOLS else LETTERS
        m["r3c1"] = EMOJI
        m["r3c2"] = if (letters) ch(",", null, ";", ":", "!", "?", "'", "\"") else ch(",", null, "/", "\\")
        m["r3c3"] = SPACE
        m["r3c3L"] = SPACE
        m["r3c3R"] = SPACE
        m["r3c4"] = ch(".", null, "?", "!", "…", "-", "@", "/")
        m["r3c5"] = ENTER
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
        m["r0c1"] = ch("w", "2", "ŵ")
        m["r0c2"] = ch("e", "3", "é", "è", "ê", "ë", "ē", "ę")
        m["r0c3"] = ch("r", "4", "®")
        m["r0c4"] = ch("t", "5", "þ", "™")
        m["r0c5"] = ch("y", "6", "ý", "ÿ", "¥")
        m["r0c6"] = ch("u", "7", "ú", "ù", "û", "ü", "ū")
        m["r0c7"] = ch("i", "8", "í", "ì", "î", "ï", "ī")
        m["r0c8"] = ch("o", "9", "ó", "ò", "ô", "ö", "õ", "ø", "œ")
        m["r0c9"] = ch("p", "0", "π", "§")
        m["r1c0"] = ch("a", "@", "á", "à", "â", "ä", "ã", "å", "æ")
        m["r1c1"] = ch("s", "#", "ß", "š", "ś")
        m["r1c2"] = ch("d", "&", "ð")
        m["r1c3"] = ch("f", "*")
        m["r1c4"] = ch("g", "-", "_", "ğ")
        m["r1c5"] = ch("h", "+")
        m["r1c6"] = ch("j", "=")
        m["r1c7"] = ch("k", "(")
        m["r1c8"] = ch("l", ")", "ł", "£")
        m["r2c0"] = SHIFT
        m["r2c1"] = ch("z", "_", "ž", "ź", "ż")
        m["r2c2"] = ch("x", "$", "€", "£", "¥", "¢")
        m["r2c3"] = ch("c", "\"", "ç", "ć", "č", "©")
        m["r2c4"] = ch("v", "'")
        m["r2c5"] = ch("b", ":")
        m["r2c6"] = ch("n", ";", "ñ", "ń")
        m["r2c7"] = ch("m", "/", "µ")
        common(m, true)
        twins(m)
        m
    }

    /** The bottom row an address needs: @ beside the space bar, and endings on the full stop. */
    val lettersForAddress: Map<String, KeyCap> by lazy {
        HashMap(letters).apply {
            put("r3c2", ch("@", null, "_", "-", "+", ","))
            put("r3c4", ch(".", null, ".com", ".net", ".org", ".edu", "-", "_"))
        }
    }

    val lettersForUrl: Map<String, KeyCap> by lazy {
        HashMap(letters).apply {
            put("r3c2", ch("/", null, "?", "=", "&", "#", ":", "-"))
            put("r3c4", ch(".", null, ".com", ".net", ".org", ".edu", "-", "_"))
        }
    }

    val symbols: Map<String, KeyCap> by lazy {
        val m = HashMap<String, KeyCap>()
        for ((i, cap) in digits.withIndex()) m["r0c$i"] = cap
        val r1 = listOf("@", "#", "$", "_", "&", "-", "+", "(", ")")
        val none = emptyList<String>()
        val r1alts = listOf(none, listOf("№"), listOf("€", "£", "¥", "¢", "₩", "₹"), none, none, listOf("–", "—", "·"),
            listOf("±"), listOf("<", "[", "{"), listOf(">", "]", "}"))
        for (i in r1.indices) m["r1c$i"] = ch(r1[i], null, *r1alts[i].toTypedArray())
        m["r2c0"] = MORE
        val r2 = listOf("*", "\"", "'", ":", ";", "!", "?")
        val r2alts = listOf(listOf("★", "†", "‡"), listOf("“", "”", "„", "«", "»"), listOf("‘", "’", "‚", "‹", "›"), none, none,
            listOf("¡"), listOf("¿", "‽"))
        for (i in r2.indices) m["r2c${i + 1}"] = ch(r2[i], null, *r2alts[i].toTypedArray())
        common(m, false)
        twins(m)
        m
    }

    val symbolsMore: Map<String, KeyCap> by lazy {
        val m = HashMap<String, KeyCap>()
        val r0 = listOf("~", "`", "|", "•", "√", "π", "÷", "×", "¶", "∆")
        for (i in r0.indices) m["r0c$i"] = ch(r0[i])
        val r1 = listOf("£", "€", "¥", "^", "°", "=", "{", "}", "\\")
        val r1alts = mapOf(3 to arrayOf("←", "↑", "→", "↓"), 4 to arrayOf("′", "″"), 5 to arrayOf("≠", "≈", "∞"))
        for (i in r1.indices) m["r1c$i"] = ch(r1[i], null, *(r1alts[i] ?: emptyArray()))
        m["r2c0"] = KeyCap(KeyKind.SYMBOLS, "123", name = "Numbers and symbols")
        val r2 = listOf("%", "/", "[", "]", "<", ">", "✓")
        val r2alts = mapOf(0 to arrayOf("‰"), 4 to arrayOf("≤", "«"), 5 to arrayOf("≥", "»"))
        for (i in r2.indices) m["r2c${i + 1}"] = ch(r2[i], null, *(r2alts[i] ?: emptyArray()))
        common(m, false)
        twins(m)
        m
    }

    /** 1 to 9 and 0: the top row of the 123 page, or a row of their own above the letters. */
    val digits: List<KeyCap> by lazy {
        val more = listOf("¹½⅓¼⅛", "²⅔", "³¾⅜", "⁴", "⅝", "", "⅞", "", "", "ⁿ∅°")
        List(10) { i -> ch(((i + 1) % 10).toString(), null, *more[i].map { it.toString() }.toTypedArray()) }
    }

    /** With a number row, the 123 page has these where its digits were... */
    private val insteadOfDigits by lazy {
        listOf(ch("%", null, "‰"), ch("\\"), ch("/"), ch("=", null, "≠", "≈", "∞"), ch("["), ch("]"),
            ch("<", null, "≤", "«"), ch(">", null, "≥", "»"), ch("{"), ch("}"))
    }
    /** ...and the top letters have these in their corners: the same, but for two that other letters have there already. */
    private const val CORNERS = "%\\|~[]<>{}"

    /** A page as it is on a keyboard with a number row: no digit is on its keys a second time. */
    fun underDigits(page: Map<String, KeyCap>): Map<String, KeyCap> = page.mapValues { (slot, cap) ->
        val i = if (slot.startsWith("r0c")) slot[3].digitToInt() else return@mapValues cap
        when {
            cap.label[0].isDigit() -> insteadOfDigits[i]
            cap.hint != null && cap.hint[0].isDigit() -> ch(cap.label, CORNERS[i].toString(), *cap.alts.drop(1).toTypedArray())
            else -> cap
        }
    }

    // ------------------------------------------------------------------ grids

    private fun n(d: Int, vararg more: String) = KeyCap(KeyKind.CHAR, d.toString(), null, more.toList())

    /**
     * A grid board: rows of caps, null where there is no key. [left] and [right] are used on the
     * split keyboard (digits always under the right thumb), [one] everywhere else.
     */
    class Grid(val one: List<List<KeyCap?>>, val left: List<List<KeyCap?>>, val right: List<List<KeyCap?>>)

    private val pad3: List<List<KeyCap?>> = listOf(listOf(n(1), n(2), n(3)), listOf(n(4), n(5), n(6)), listOf(n(7), n(8), n(9)))

    fun grid(b: Board): Grid = when (b) {
        Board.PHONE -> phone
        Board.DATETIME -> date
        Board.PIN -> pin
        Board.EDIT -> edit
        else -> number
    }

    private val number by lazy {
        Grid(
            one = listOf(pad3[0] + DELETE, pad3[1] + quiet("-", "+", "*", "/", "="), pad3[2] + quiet(",", ":", ";", " "),
                listOf(LETTERS, n(0), quiet(".", "%", "€", "$", "£"), ENTER)),
            left = listOf(listOf(quiet("+"), quiet("-"), quiet("*")), listOf(quiet("/"), quiet("("), quiet(")")),
                listOf(quiet(","), quiet("."), quiet("=")), listOf(LETTERS, quiet("%"), quiet("$", "€", "£", "¥"))),
            right = pad3 + listOf(listOf(DELETE, n(0), ENTER)),
        )
    }

    private val phone by lazy {
        Grid(
            one = listOf(pad3[0] + DELETE, pad3[1] + quiet("+"), pad3[2] + quiet("-", "(", ")", "/", ".", ",", ";", "N"),
                listOf(quiet("*"), n(0, "+"), quiet("#"), ENTER)),
            left = listOf(listOf(quiet("+"), quiet("("), quiet(")")), listOf(quiet("-"), quiet("/"), quiet(".")),
                listOf(quiet("*"), quiet("#"), quiet(",")), listOf(LETTERS, quiet("N"), quiet(";"))),
            right = pad3 + listOf(listOf(DELETE, n(0, "+"), ENTER)),
        )
    }

    private val date by lazy {
        Grid(
            one = listOf(pad3[0] + DELETE, pad3[1] + quiet("/"), pad3[2] + quiet(":"), listOf(LETTERS, n(0), quiet("-", ".", ",", " "), ENTER)),
            left = listOf(listOf(quiet("/"), quiet("-"), quiet(".")), listOf(quiet(":"), quiet(","), SPACE), listOf(LETTERS, null, null)),
            right = pad3 + listOf(listOf(DELETE, n(0), ENTER)),
        )
    }

    private val pin by lazy {
        Grid(one = pad3 + listOf(listOf(DELETE, n(0), ENTER)), left = emptyList(), right = pad3 + listOf(listOf(DELETE, n(0), ENTER)))
    }

    private val edit by lazy {
        Grid(
            one = listOf(
                listOf(cmd(Command.UNDO), cmd(Command.REDO), cmd(Command.ALL), DELETE),
                listOf(cmd(Command.HOME), cmd(Command.UP), cmd(Command.END), cmd(Command.CUT)),
                listOf(cmd(Command.LEFT), cmd(Command.SELECT), cmd(Command.RIGHT), cmd(Command.COPY)),
                listOf(LETTERS, cmd(Command.DOWN), SPACE, cmd(Command.PASTE)),
            ),
            left = listOf(
                listOf(cmd(Command.UNDO), cmd(Command.REDO), cmd(Command.ALL)),
                listOf(cmd(Command.CUT), cmd(Command.COPY), cmd(Command.PASTE)),
                listOf(LETTERS, DELETE, SPACE),
            ),
            right = listOf(
                listOf(cmd(Command.HOME), cmd(Command.UP), cmd(Command.END)),
                listOf(cmd(Command.LEFT), cmd(Command.SELECT), cmd(Command.RIGHT)),
                listOf(cmd(Command.DELETE_WORD), cmd(Command.DOWN), ENTER),
            ),
        )
    }
}
