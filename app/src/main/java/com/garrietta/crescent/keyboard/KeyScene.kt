package com.garrietta.crescent.keyboard

import com.garrietta.crescent.core.KeyCells
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.TouchDecoder
import com.garrietta.crescent.design.Space
import com.garrietta.crescent.layout.DisplayMm
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Placed
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** One key as it is drawn and touched. Pixels, y down, in the keyboard view. */
class SceneKey(
    val id: String,
    val cap: KeyCap,
    val cluster: Int,
    val row: Int,
    /** Centre and half size of the stone, and its turn in degrees clockwise. */
    val cx: Float,
    val cy: Float,
    val hw: Float,
    val hh: Float,
    val rot: Float,
    /** Direction to the light in the stone's own frame, and how thick the lit crescent is. */
    val lightX: Float,
    val lightY: Float,
    val lit: Float,
    /** The area whose touches belong to this key (x, y pairs), or null for just the stone. */
    val cell: FloatArray?,
    /** Where this person's taps for it land. */
    val aimX: Float,
    val aimY: Float,
    /** How far the ends of a wide stone stand above its middle, px: it bends with its row. */
    val bend: Float = 0f,
) {
    private val c = cos(Math.toRadians(rot.toDouble())).toFloat()
    private val s = sin(Math.toRadians(rot.toDouble())).toFloat()

    /** Whether [o] is drawn on the very same stone, whatever it says. */
    fun sameStone(o: SceneKey) = cx == o.cx && cy == o.cy && hw == o.hw && hh == o.hh && rot == o.rot && bend == o.bend &&
        lightX == o.lightX && lightY == o.lightY && lit == o.lit && cap.quiet == o.cap.quiet && (cap.kind == KeyKind.ENTER) == (o.cap.kind == KeyKind.ENTER)

    /** (x, y) in the stone's frame: along its row, and down it. */
    fun u(x: Float, y: Float) = (x - cx) * c + (y - cy) * s
    fun v(x: Float, y: Float) = -(x - cx) * s + (y - cy) * c

    /** Distance outside the stone; negative inside. */
    fun outside(x: Float, y: Float): Float = max(abs(u(x, y)) - hw, abs(v(x, y)) - hh)

    /** A copy with another cap (shift page, address row): the geometry is shared. */
    fun with(cap: KeyCap) = SceneKey(id, cap, cluster, row, cx, cy, hw, hh, rot, lightX, lightY, lit, cell, aimX, aimY, bend)
}

/** A stretch of the word line: one across the keyboard, or one above each half. */
class LineSpan(val left: Float, val right: Float) {
    val width get() = right - left
}

/**
 * A keyboard, worked out and ready to draw: every key's place and light, the word line, the two
 * pads of the split keyboard. Immutable, so it is built off the main thread and simply swapped in.
 */
class KeyScene(
    val board: Board,
    val mode: Mode,
    val width: Int,
    val height: Int,
    val keys: List<SceneKey>,
    /** Top of the word line and of the highest key. */
    val lineTop: Float,
    val keysTop: Float,
    val spans: List<LineSpan>,
    /** Outlines of the split keyboard's pads (x, y pairs); empty when one plate covers everything. */
    val pads: List<FloatArray>,
    private val originX: Int,
    private val pxPerMmX: Float,
    private val pxPerMmY: Float,
    private val decoder: Array<TouchDecoder.Key>,
) {
    val byId: Map<String, SceneKey> = keys.associateBy { it.id }
    private val aside = keys.filter { it.cap.kind.aside }
    private val decoderIndex: Map<String, Int> = decoder.indices.associateBy { decoder[it].slot }
    val split get() = mode == Mode.SPLIT

    /** Display millimetres (y up from the bottom of the screen), the frame everything is learned in. */
    fun mmX(x: Float): Double = (x + originX) / pxPerMmX.toDouble()
    fun mmY(y: Float): Double = (height - y) / pxPerMmY.toDouble()
    val pxPerMm: Float get() = pxPerMmX

    /**
     * The key at a point: the stone it is well inside of, else the touch area it is in, else the
     * nearest stone within [reach] px. Touch areas follow where this person's taps land, so one may
     * take the rim of the stone next to it, but never its middle: what is plainly hit is typed.
     */
    fun literal(x: Float, y: Float, reach: Float): SceneKey? {
        for (k in aside) if (k.outside(x, y) <= 0) return k
        for (k in keys) if (k.outside(x, y) <= -TouchDecoder.CORE.toFloat() * min(k.hw, k.hh)) return k
        for (k in keys) if (k.cell != null && inside(k.cell, x, y)) return k
        var best: SceneKey? = null
        var d = Float.MAX_VALUE
        for (k in keys) {
            if (k.cap.kind.aside) continue
            val o = k.outside(x, y)
            if (o < d) {
                d = o
                best = k
            }
        }
        return if (d <= reach) best else null
    }

    /**
     * The key a tap means. Well inside a stone it is that stone, whatever the language says. Nearer
     * an edge, where this person really hits each letter is weighed against what fits the word.
     */
    fun meant(x: Float, y: Float, reach: Float, models: Map<String, DoubleArray>, prior: (() -> DoubleArray?)?): SceneKey? {
        val hit = literal(x, y, reach) ?: return null
        if (board != Board.LETTERS || prior == null || !hit.cap.isLetter) return hit
        val li = decoderIndex[hit.id] ?: return hit
        val half = min(hit.hw, hit.hh)
        val depth = -hit.outside(x, y) / half
        if (depth >= TouchDecoder.CORE) return hit
        val p = prior()
        val keysNow = if (models.isEmpty()) decoder else Array(decoder.size) { i -> models[decoder[i].slot]?.let { decoder[i].withAim(it) } ?: decoder[i] }
        val pick = TouchDecoder.decide(keysNow, li, depth.toDouble(), mmX(x), mmY(y), p, if (p == null) 0.0 else LANGUAGE_WEIGHT)
        return byId[decoder[pick].slot] ?: hit
    }

    /**
     * Where a swipe aims for each letter: its stone, moved half way to where taps on it land. A
     * letter on both halves uses the key nearer the swipe's middle (tx, ty).
     */
    fun letterCentres(tx: Float, ty: Float): Map<Char, FloatArray> {
        val out = HashMap<Char, FloatArray>()
        for (k in keys) {
            if (!k.cap.isLetter) continue
            val x = k.cx + SWIPE_AIM_SHARE * (k.aimX - k.cx)
            val y = k.cy + SWIPE_AIM_SHARE * (k.aimY - k.cy)
            val ch = k.cap.label[0].lowercaseChar()
            val was = out[ch]
            if (was == null || hypot(x - tx, y - ty) < hypot(was[0] - tx, was[1] - ty)) out[ch] = floatArrayOf(x, y)
        }
        return out
    }

    /** A typical letter key's width, for the swipe decoder. */
    val letterWidth: Float by lazy {
        val w = keys.filter { it.cap.isLetter }.map { min(2 * it.hw, 2.8f * it.hh) }.sorted()
        if (w.isEmpty()) width / 10f else w[w.size / 2]
    }

    /** The same places with other caps: changing page never moves a key. */
    fun withCaps(b: Board, caps: Map<String, KeyCap>): KeyScene {
        val ks = keys.map { k -> caps[k.id]?.let { if (it === k.cap) k else k.with(it) } ?: k }
        return KeyScene(b, mode, width, height, ks, lineTop, keysTop, spans, pads, originX, pxPerMmX, pxPerMmY, decoder)
    }

    companion object {
        const val LANGUAGE_WEIGHT = 0.6
        const val SWIPE_AIM_SHARE = 0.5f

        fun inside(poly: FloatArray, x: Float, y: Float): Boolean {
            var ins = false
            var j = poly.size - 2
            var i = 0
            while (i < poly.size) {
                val yi = poly[i + 1]
                val yj = poly[j + 1]
                if ((yi > y) != (yj > y) && x < (poly[j] - poly[i]) * (y - yi) / (yj - yi) + poly[i]) ins = !ins
                j = i
                i += 2
            }
            return ins
        }
    }
}

/** Everything a scene is made from. Nothing in it may be changed while a scene is being built. */
class SceneSpec(
    val board: Board,
    val mode: Mode,
    /** The fitted layout, and the same keys at the size and place their stones are drawn (typing-test fit). */
    val placed: Array<Placed>,
    val stones: Array<Placed>,
    val cells: KeyCells.Result?,
    /** {offX, offY, varXX, varYY, varXY, n} per slot, mm: where taps land and how they spread. */
    val aim: Map<String, DoubleArray>,
    val caps: Map<String, KeyCap>,
    val display: DisplayMm,
    val pitchX: Double,
    val pitchY: Double,
    /** Thumb pivots, mm: where the light comes from. */
    val leftX: Double,
    val leftY: Double,
    val rightX: Double,
    val rightY: Double,
    val widthPx: Int,
    val originX: Int,
    val navPx: Int,
    val density: Float,
    val numberRow: Boolean,
    /** Light from straight above (the Pebble finish) instead of from the thumbs. */
    val lightAbove: Boolean,
    /** The split keyboard is two pads with the app between them; false: one plate across the screen. */
    val open: Boolean = true,
    /** The two-thumb layout to go back to from a one-thumb one; null leaves out the keys beside it. */
    val wide: Mode? = null,
)

object SceneBuilder {
    private const val LIT_NEAR = 5.4f
    private const val LIT_FAR = 1.7f
    private const val PAD_KEY_MM = 14.4
    /** The least a stone keeps from the edge of the glass, dp. */
    private const val EDGE = 1.5f
    private const val PAD_MARGIN_MM = 1.4

    /** A key before its light is worked out: mm, y up. */
    private class Raw(val id: String, val cap: KeyCap, val q: Placed, val stone: Placed, val cluster: Int, val cell: DoubleArray?)

    fun build(s: SceneSpec): KeyScene {
        val raw = if (s.board.fitted) fitted(s) else grid(s)
        val px = s.display.pxPerMmX
        val py = s.display.pxPerMmY
        val dp = s.density
        // the highest corner decides how tall the keyboard is
        var topMm = 0.0
        for (r in raw) topMm = max(topMm, r.stone.y + abs(cos(r.stone.rot)) * r.stone.h / 2 + abs(sin(r.stone.rot)) * r.stone.w / 2)
        val head = (Space.LINE_TOP + Space.LINE + Space.LINE_GAP) * dp
        val height = Math.ceil((topMm * py + head).toDouble()).toInt()
        val keysTop = (height - topMm * py).toFloat()
        val lineTop = keysTop - (Space.LINE_GAP + Space.LINE) * dp

        // stones may lean into each other on the arc: hold a gap between all of them
        val caps = raw.map { r ->
            val hw = max(4f * dp, (r.stone.w * px).toFloat() / 2 - Space.KEY_GAP * dp / 2)
            val hh = max(4f * dp, (r.stone.h * py).toFloat() / 2 - Space.ROW_GAP * dp / 2)
            var x = (r.stone.x * px - s.originX).toFloat()
            var half = hw
            // a stone fitted out over the edge of the glass ends at it, and stays whole
            val turn = r.stone.rot.toFloat()
            val reach = abs(cos(turn)) * hw + abs(sin(turn)) * hh
            val over = max(EDGE * dp - (x - reach), x + reach - (s.widthPx - EDGE * dp))
            if (over > 0 && over < hw) {
                half = hw - over / 2 / abs(cos(turn))
                x += if (x < s.widthPx / 2f) over / 2 else -over / 2
            }
            StoneGap.Cap(x, (height - r.stone.y * py).toFloat(), (-Math.toDegrees(r.stone.rot)).toFloat(),
                half, hh, 100 * dp, STONE_ROUND, half * 0.72f, hh * 0.8f)
        }
        if (s.board.fitted) StoneGap.enforce(caps, 2.6f * dp)

        // how far each key is from the thumb that types it, within its half
        val dist = DoubleArray(raw.size)
        val lo = doubleArrayOf(Double.MAX_VALUE, Double.MAX_VALUE)
        val hi = doubleArrayOf(0.0, 0.0)
        for ((i, r) in raw.withIndex()) {
            val side = side(s.mode, r.cluster)
            dist[i] = hypot(pivotX(s, side) - r.stone.x, pivotY(s, side) - r.stone.y)
            lo[side] = min(lo[side], dist[i])
            hi[side] = max(hi[side], dist[i])
        }
        val letter = raw.map { it.stone.w }.sorted().let { it[it.size / 2] }
        val keys = raw.mapIndexed { i, r ->
            val side = side(s.mode, r.cluster)
            val rot = -r.stone.rot // clockwise on screen
            val ang = if (s.lightAbove) -Math.PI / 2 - rot
            else atan2(-(pivotY(s, side) - r.stone.y), pivotX(s, side) - r.stone.x) - rot
            val far = ((dist[i] - lo[side]) / max(1.0, hi[side] - lo[side])).coerceIn(0.0, 1.0)
            val lit = if (s.lightAbove) 1.3f else LIT_NEAR - (LIT_NEAR - LIT_FAR) * far.pow(0.75).toFloat()
            val c = caps[i]
            val aim = s.aim[r.id]
            SceneKey(
                r.id, r.cap, r.cluster, r.q.row, c.cx, c.cy, c.hw, c.hh, Math.toDegrees(rot).toFloat(),
                cos(ang).toFloat(), sin(ang).toFloat(), lit * dp,
                r.cell?.let { m -> FloatArray(m.size) { j -> if (j % 2 == 0) (m[j] * px - s.originX).toFloat() else (height - m[j] * py).toFloat() } },
                c.cx + ((aim?.get(0) ?: 0.0) * px).toFloat(), c.cy - ((aim?.get(1) ?: 0.0) * py).toFloat(),
                if (r.stone.w < WIDE * letter) 0f else (turning(raw, r) * c.hw * c.hw / px / 2).toFloat().coerceIn(-0.15f * c.hh, 0.15f * c.hh),
            )
        }
        val decoder = raw.filter { it.id in s.caps }.map { r ->
            val ch = if (r.cap.isLetter) r.cap.label[0] else '\u0000'
            TouchDecoder.Key(r.id, ch, r.q.x, r.q.y, r.q.rot, r.q.w / 2, r.q.h / 2, s.aim[r.id])
        }.toTypedArray()

        val split = s.mode == Mode.SPLIT
        val spans: List<LineSpan>
        val pads: List<FloatArray>
        val edge = 6 * dp
        if (split) {
            val l = keys.filter { it.cluster == 0 }
            val r = keys.filter { it.cluster == 1 }
            val lx = l.maxOfOrNull { it.cx + it.hw } ?: 0f
            val rx = r.minOfOrNull { it.cx - it.hw } ?: s.widthPx.toFloat()
            spans = listOf(LineSpan(edge, max(lx, edge + 150 * dp)), LineSpan(min(rx, s.widthPx - edge - 150 * dp), s.widthPx - edge))
            pads = if (s.open) listOfNotNull(pad(false, l, spans[0], s.widthPx, height, dp), pad(true, r, spans[1], s.widthPx, height, dp)) else emptyList()
        } else {
            spans = listOf(LineSpan(edge, s.widthPx - edge))
            pads = emptyList()
        }
        return KeyScene(s.board, s.mode, s.widthPx, height, keys + aside(s, keys, dp), lineTop, keysTop, spans, pads, s.originX, px, py, decoder)
    }

    /**
     * What stands in the empty side of a one-thumb layout, beside the top two rows where the most
     * room is: bring the keys over here, and back to both thumbs. The other hand is usually right
     * there, holding the phone. Left out when the keys need the room.
     */
    private fun aside(s: SceneSpec, keys: List<SceneKey>, dp: Float): List<SceneKey> {
        if (s.wide == null || !s.board.fitted || (s.mode != Mode.ONE_RIGHT && s.mode != Mode.ONE_LEFT)) return emptyList()
        val right = s.mode == Mode.ONE_RIGHT
        val beside = (0..1).map { row ->
            val end = keys.filter { it.row == row }.let { r -> if (right) r.minByOrNull { it.cx } else r.maxByOrNull { it.cx } } ?: return emptyList()
            val free = corners(end, 0f).minOf { (x, _) -> if (right) x else s.widthPx - x }
            if (free < ASIDE_ROOM * dp) return emptyList()
            end to free
        }
        val x = (if (beside.minOf { it.second } > 2 * ASIDE_ROOM * dp) 34f else 26f) * dp
        val caps = listOf(if (s.wide == Mode.SPLIT) Pages.TO_SPLIT else Pages.TO_CURVED, if (right) Pages.TO_LEFT else Pages.TO_RIGHT)
        return caps.mapIndexed { i, cap ->
            val cx = if (right) x else s.widthPx - x
            val cy = beside[i].first.cy
            SceneKey(if (i == 0) "wide" else "flip", cap, 0, ASIDE_ROW, cx, cy, 19 * dp, 20 * dp, 0f, 0f, if (s.lightAbove) -1f else 1f,
                (if (s.lightAbove) 1.3f else LIT_FAR) * dp, null, cx, cy)
        }
    }

    /** The row the two keys beside a one-thumb layout are given, apart from the number row's -1. */
    const val ASIDE_ROW = -2
    /** Free width a row must leave for them, dp. */
    private const val ASIDE_ROOM = 60f

    const val STONE_ROUND = 0.86f
    /** Stones this much wider than a letter bend with their row. */
    private const val WIDE = 1.8

    private fun side(mode: Mode, cluster: Int) = when (mode) {
        Mode.ONE_LEFT -> 0
        Mode.ONE_RIGHT -> 1
        else -> cluster.coerceIn(0, 1)
    }

    private fun pivotX(s: SceneSpec, side: Int) = if (side == 0) s.leftX else s.rightX
    private fun pivotY(s: SceneSpec, side: Int) = if (side == 0) s.leftY else s.rightY

    private fun fitted(s: SceneSpec): List<Raw> {
        val out = ArrayList<Raw>(s.placed.size + 10)
        val size = min(s.placed.size, s.stones.size)
        for (i in 0 until size) {
            val q = s.placed[i]
            val cap = s.caps[q.slot] ?: continue
            out.add(Raw(q.slot, cap, q, s.stones[i], q.cluster, s.cells?.tiles?.get(q.slot)))
        }
        if (s.numberRow && s.board == Board.LETTERS) {
            // a digit over each letter of the top row, on the same arc
            for (r in out.toList()) {
                val n = digitOver(r.id) ?: continue
                val k = r.stone
                val h = k.h * 0.76
                val off = k.h / 2 + h / 2
                // further in on a curve there is a little less room for each
                val w = k.w * (1 - off * turning(out, r)).coerceIn(0.85, 1.1)
                val d = Placed("n$n", k.x - sin(k.rot) * off, k.y + cos(k.rot) * off, k.rot, w, h, k.cluster, -1, k.gx)
                out.add(Raw("n$n", Pages.digits[n], d, d, k.cluster, corners(d)))
            }
        }
        return out
    }

    /** How fast a row turns where [r] is, radians per mm to the right: more than nothing where its ends rise. */
    private fun turning(all: List<Raw>, r: Raw): Double {
        val row = all.filter { it.q.row == r.q.row }.sortedBy { it.stone.x }
        // the key next to it, if there is one: across the gap of the split keyboard is another row
        fun next(i: Int) = row.getOrNull(i)?.stone?.takeIf { abs(it.x - r.stone.x) < 0.7 * (it.w + r.stone.w) } ?: r.stone
        val a = next(row.indexOf(r) - 1)
        val b = next(row.indexOf(r) + 1)
        val far = hypot(b.x - a.x, b.y - a.y)
        return if (far < 1) 0.0 else (b.rot - a.rot) / far
    }

    /** Column of a top-row slot; null for other keys and for a letter's second key. */
    fun digitOver(slot: String): Int? =
        if (slot.length == 4 && slot.startsWith("r0c") && !slot.endsWith(Templates.TWIN)) slot[3].digitToIntOrNull() else null

    private fun corners(q: Placed): DoubleArray {
        val c = cos(q.rot)
        val s = sin(q.rot)
        val out = DoubleArray(8)
        val x = doubleArrayOf(-q.w / 2, q.w / 2, q.w / 2, -q.w / 2)
        val y = doubleArrayOf(-q.h / 2, -q.h / 2, q.h / 2, q.h / 2)
        for (i in 0 until 4) {
            out[2 * i] = q.x + x[i] * c - y[i] * s
            out[2 * i + 1] = q.y + x[i] * s + y[i] * c
        }
        return out
    }

    /** Number, phone, date, PIN and edit boards: even rows where the letters were. */
    private fun grid(s: SceneSpec): List<Raw> {
        val g = Pages.grid(s.board)
        val w = s.widthPx / s.display.pxPerMmX.toDouble()
        val x00 = s.originX / s.display.pxPerMmX.toDouble()
        val base = s.placed.minOfOrNull { it.y - it.h / 2 } ?: 2.0
        val rowH = max(9.0, s.pitchY * if (w < 100) 1.02 else 1.1)
        val out = ArrayList<Raw>()
        fun put(rows: List<List<KeyCap?>>, x0: Double, cw: Double, cluster: Int?, tag: String) {
            for ((i, row) in rows.withIndex()) for ((j, cap) in row.withIndex()) {
                if (cap == null) continue
                val q = Placed("$tag$i$j", x0 + cw * (j + 0.5), base + rowH * (rows.size - i - 0.5), 0.0, cw, rowH,
                    cluster ?: if (2 * j < row.size) 0 else 1, i, 0.0)
                out.add(Raw(q.slot, cap, q, q, q.cluster, corners(q)))
            }
        }
        if (s.mode == Mode.SPLIT) {
            put(g.left, x00 + PAD_MARGIN_MM, PAD_KEY_MM, 0, "gl")
            put(g.right, x00 + w - PAD_MARGIN_MM - 3 * PAD_KEY_MM, PAD_KEY_MM, 1, "gr")
        } else {
            val cols = g.one[0].size
            val span = if (w < 100) w - if (s.mode == Mode.FULL) 2.4 else 9.0 else 66.0
            val x0 = x00 + when (s.mode) {
                Mode.ONE_LEFT -> 1.2
                Mode.ONE_RIGHT -> w - 1.2 - span
                else -> (w - span) / 2
            }
            put(g.one, x0, span / cols, when (s.mode) { Mode.ONE_LEFT -> 0; Mode.ONE_RIGHT -> 1; else -> null }, "g")
        }
        return out
    }

    /**
     * One pad of the split keyboard. Its inner edge keeps the character of the line drawn for it
     * by hand on Dec 9: widest a little past half way down, and back in under the
     * space bar to four fifths of that. Along the top it runs flat over the word line, and its
     * outer side always reaches the top, so an app that paints the space it leaves for the
     * keyboard can't show above it. It is made just wide enough to leave every key some room.
     */
    private fun pad(right: Boolean, keys: List<SceneKey>, line: LineSpan, width: Int, height: Int, dp: Float): FloatArray? {
        if (keys.isEmpty()) return null
        // u: distance in from the outer edge of the screen
        fun u(x: Float) = if (right) width - x else x
        var reach = max(u(if (right) line.left else line.right), keys.maxOf { k -> corners(k, 0f).maxOf { u(it.first) } })
        val room = 6 * dp
        for (attempt in 0 until 12) {
            val poly = padEdge(right, reach + 8 * dp, width, height, dp)
            if (keys.all { k -> corners(k, room).all { (x, y) -> u(x) < 0 || y > height || KeyScene.inside(poly, x.coerceIn(1f, width - 1f), y.coerceIn(1f, height - 1f)) } }) return poly
            reach += 5 * dp
        }
        return padEdge(right, reach + 8 * dp, width, height, dp)
    }

    private fun corners(k: SceneKey, grow: Float): List<Pair<Float, Float>> {
        val a = Math.toRadians(k.rot.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        val w = k.hw + grow
        val h = k.hh + grow
        return listOf(-w to -h, w to -h, w to h, -w to h).map { (x, y) -> Pair(k.cx + x * c - y * s, k.cy + x * s + y * c) }
    }

    private fun padEdge(right: Boolean, wide: Float, width: Int, height: Int, dp: Float): FloatArray {
        val h = height.toFloat()
        val out = ArrayList<Float>(2 * 56)
        fun put(u: Float, y: Float) {
            out.add(if (right) width - u else u)
            out.add(y)
        }
        fun curve(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
            for (i in 1..24) {
                val t = i / 24f
                val m = 1 - t
                put(m * m * m * x0 + 3 * m * m * t * x1 + 3 * m * t * t * x2 + t * t * t * x3, m * m * m * y0 + 3 * m * m * t * y1 + 3 * m * t * t * y2 + t * t * t * y3)
            }
        }
        val shoulder = wide - 52 * dp
        put(-2 * dp, 0f)
        put(shoulder, 0f)
        curve(shoulder, 0f, wide - 12 * dp, 0f, wide, h * 0.2f, wide, h * WIDEST)
        curve(wide, h * WIDEST, wide, h * 0.8f, wide * 0.93f, h * 0.93f, wide * RETURN, h)
        put(wide * RETURN - 10 * dp, h + 24 * dp)
        put(-2 * dp, h + 24 * dp)
        return out.toFloatArray()
    }

    private const val WIDEST = 0.56f
    private const val RETURN = 0.80f
}
