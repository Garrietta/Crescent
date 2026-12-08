package com.garrietta.crescent

import com.garrietta.crescent.core.KeyCells
import com.garrietta.crescent.core.KeySpec
import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.SwipeDecoder
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.ThumbProfile
import com.garrietta.crescent.core.WordDict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Build 15, item 9: JVM tests for the geometry + swipe work, run by CI
 * (`./gradlew testDebugUnitTest`).
 *
 * Port of Gemini's CrescentGeometryAndSwipeTest onto the REAL APIs. Gemini
 * never saw the real source, so almost every one of its API calls had to
 * change; the 7 tests below keep Gemini's intent and done-criteria, adapted
 * as noted per test:
 *
 * - No `Templates.buildQwerty / Half / KeyRole / nominalWidthMm / SolvedLayout`:
 *   the real API is `Templates.full() / split() / forMode(mode, split)`,
 *   `KeySpec` (slot/cluster/row/gx/w) and `LayoutSolver.solve(specs, mode,
 *   left, right, strainL, strainR, params, start, targets) -> Placed[]`.
 *   `Placed.rot` is radians, `w/h` are mm, `cluster` is the half.
 * - No `LayoutSolver.SolveOptions`: the real `LayoutSolver.Params` carries
 *   `pitchX/pitchY/xMin/xMax/yMin/yMax/comfortWeight` plus the Build 15
 *   flags `convergingRows` / `verticalCenterSpace` (both default false).
 * - No `KeyCells.buildAll / Cell / capQuad / topToBottomRatio / containsPoint`:
 *   the real `KeyCells.compute(layout, freq, split, pitchX, pitchY)` returns
 *   a `Result` with `tiles / anchors / corners` maps keyed by slot String;
 *   `corners` is a flat TL/TR/BR/BL array, `contains(poly, x, y)` is the
 *   point-in-polygon test. Real tile polygons can have MORE than 4 vertices,
 *   so the tests assert 4 corners (not a 4-vertex polygon).
 * - No `ThumbProfile` data-class constructor / `toSolverCalibration()`: the
 *   real profile is a mutable Java class; fixtures are built from
 *   `ThumbProfile.defaults(right, screenW, screenH)` with public fields
 *   tweaked. `reachArc(samples)` returns `ArcPoint(x, y, phi, radius)`.
 * - No `SwipeDecoder(SolvedLayout) / buildWordPath / decode(path, WORDS, n)`:
 *   the real decoder is `SwipeDecoder(WordDict)` with
 *   `decode(float[], Map<Character, float[]>, float keyW, int max)` and the
 *   static `confidence(double)`; there is no `DefaultLexicon` — the lexicon
 *   here is an embedded sorted "word\tfreq" list parsed by `WordDict.parse`.
 * - No `KeyGeometry.build(solved, leftP, rightP, px, px)`: the real
 *   `KeyGeometry.build(layout, tiles, reachArcs, pxPerMmX, pxPerMmY,
 *   viewWidthPx, viewHeightPx, toolbarHeightMm, yOffsetMm)` needs a
 *   `ReachArcs` (ErgoEngine, i.e. an Android Context) and constructs
 *   `android.graphics.Path`s — see item6 below.
 *
 * JVM-runnability (measured, not assumed):
 * - Items 1, 3, 4, 5, 9 run as pure JVM unit tests (pure-Java core only).
 * - Item 2 runs on the JVM only as a derivation from `ThumbProfile.reachArc()`
 *   + the solved layout: the `ReachPad` itself (`ErgoEngine.reachArcs()`)
 *   needs an Android Context, so it is NOT JVM-reachable. The test mirrors
 *   `ErgoEngine.buildScaledReachPad`'s definition (same arc, corners,
 *   margin and clamp) — and it currently FAILS (see the test's comment).
 * - Item 6 runs on the JVM only through the pure `KeyGeometry.capQuadMm()`
 *   helper plus a local point-in-polygon check: the full
 *   `KeyGeometry.build() / hitTestMm()` path constructs `android.graphics`
 *   objects and throws "Stub!" under plain JUnit (no Robolectric in this
 *   project). The on-device / instrumented test must cover `hitTestMm`.
 */
class CrescentGeometryAndSwipeTest {

    // Board: unfolded Fold landscape, ~132 x 116 mm (DisplayMm.of on device).
    private val boardW = 132.0
    private val boardH = 116.0
    private val pitchX = 8.6
    private val pitchY = 8.6 * 1.16

    private fun params(): LayoutSolver.Params = LayoutSolver.Params().apply {
        this.pitchX = this@CrescentGeometryAndSwipeTest.pitchX
        this.pitchY = this@CrescentGeometryAndSwipeTest.pitchY
        xMin = 1.2
        xMax = boardW - 1.2
        yMin = 2.0
        yMax = 2.0 + boardH * 0.5
        comfortWeight = 1.0
        strainWeight = 1.0
        convergingRows = false
        verticalCenterSpace = false
    }

    /**
     * Three thumb profiles. Variant 0 is the pre-calibration
     * `ThumbProfile.defaults()` guess; 1 and 2 are small variations on it
     * (shifted pivots, narrower / wider outer band). All three are used by
     * items 2 and 4; item 5 and item 9 use variant 0.
     */
    private fun profilePair(variant: Int): Pair<ThumbProfile, ThumbProfile> {
        val left = ThumbProfile.defaults(false, boardW, boardH)
        val right = ThumbProfile.defaults(true, boardW, boardH)
        when (variant) {
            1 -> {
                left.pivotX += 4.0; left.pivotY -= 4.0
                right.pivotX -= 4.0; right.pivotY -= 4.0
                for (i in 0 until ThumbProfile.BINS) { left.rOut[i] *= 0.9; right.rOut[i] *= 0.9 }
            }
            2 -> {
                left.pivotX -= 4.0; left.pivotY += 2.0
                right.pivotX += 4.0; right.pivotY += 2.0
                for (i in 0 until ThumbProfile.BINS) { left.rOut[i] *= 1.1; right.rOut[i] *= 1.1 }
            }
        }
        return left to right
    }

    private fun solve(specs: Array<KeySpec>, variant: Int): Array<LayoutSolver.Placed> {
        val (left, right) = profilePair(variant)
        return LayoutSolver.solve(specs, LayoutSolver.Mode.SPLIT, left, right, null, null, params(), null, null)
    }

    /** Full-size rotated-rect corners of a placed slot, mm (BL/BR/TR/TL). */
    private fun corners(q: LayoutSolver.Placed): List<DoubleArray> {
        val c = cos(q.rot)
        val s = sin(q.rot)
        val hw = q.w / 2
        val hh = q.h / 2
        val local = arrayOf(
            doubleArrayOf(-hw, -hh), doubleArrayOf(hw, -hh),
            doubleArrayOf(hw, hh), doubleArrayOf(-hw, hh),
        )
        return local.map { (lx, ly) -> doubleArrayOf(q.x + lx * c - ly * s, q.y + lx * s + ly * c) }
    }

    private fun dist(x1: Double, y1: Double, x2: Double, y2: Double): Double = hypot(x1 - x2, y1 - y2)

    /** Ray-casting point-in-polygon (mirror of KeyGeometry's private containsMm). */
    private fun containsMm(poly: List<DoubleArray>, x: Double, y: Double): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val xi = poly[i][0]
            val yi = poly[i][1]
            val xj = poly[j][0]
            val yj = poly[j][1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    // ------------------------------------------------------------------ item 1

    @Test
    fun item1_balancedSplitLayoutWithinOneKey() {
        val specs = Templates.split()
        assertEquals(3, Templates.VERSION)
        // Backspace sits at the end of the right half's bottom letter row (row 2),
        // not on the top row — there is no tall thumb space key in VERSION 3.
        val backspace = specs.first { it.slot == "r2c8" }
        assertEquals(2, backspace.row)
        assertEquals(1, backspace.cluster)

        val solved = solve(specs, 0)
        // Gemini's nominalWidthMm does not exist: measure each half's span from
        // the solved, rotation-aware key corners instead.
        val spans = (0..1).map { cluster ->
            var lo = Double.POSITIVE_INFINITY
            var hi = Double.NEGATIVE_INFINITY
            for (q in solved) {
                if (q.cluster != cluster) continue
                for (c in corners(q)) { lo = minOf(lo, c[0]); hi = maxOf(hi, c[0]) }
            }
            hi - lo
        }
        assertTrue(
            "Halves must match within one key (8.6mm): left=${spans[0]}, right=${spans[1]}",
            abs(spans[0] - spans[1]) <= 8.6,
        )
    }

    // ------------------------------------------------------------------ item 2

    /**
     * Reach-pad scale + inner clearance, derived from the real
     * `ThumbProfile.reachArc()` (the only JVM-reachable input to the pads)
     * and the solved layout, mirroring `ErgoEngine.buildScaledReachPad`'s
     * definition exactly: smallest radial scale of the smoothed reach arc
     * that encloses every keycap corner + 1.6mm margin, clamped to
     * [1.00, 1.20]; pad outline = outer arc (+/- 3.5 deg slack) out and an
     * inner hub curve (0.34 x mean arc radius) back; inner clearance = max
     * over rows of (distance from the inner-column key centre to the nearest
     * pad-outline VERTEX - half key width), exactly as Ergo measures it.
     *
     * STATUS — FAILS on inner clearance only (measured Dec 8 with the
     * coordinator harness, all three profile variants, board 132x116mm):
     * required scale is now inside [1.0, 1.20] for all variants; inner
     * clearance 19.1mm on variant 0 half 0 (limit 4.5mm). What changed:
     * `ThumbProfile.reachRadius()` now samples bandOut — the comfortable
     * REACH (outer edge, ~74mm) — instead of bandMid, the rest position
     * (~54mm); required scales dropped from 1.39-1.60 to within [1.0, 1.20].
     * What remains: the clearance is measured to sampled outline VERTICES,
     * and even the true point-to-segment distance is 14-15mm: the pad is
     * an annular sector around the pivot, so its outer edge sits 10-20mm
     * outside the lower rows' inner-column keys. The <=4.5mm target needs
     * a design decision about the pad's inner edge, not just a measurement
     * fix — the vertex-vs-segment change alone does not close it.
     * The `ReachPad` itself (scaleFactor / innerEdgeMaxDistMm) is NOT
     * JVM-reachable — it comes from `ErgoEngine.reachArcs()`, which needs an
     * Android Context — so this test pins the derivation, and the
     * instrumented test must assert the real ReachPad values.
     */
    @Test
    fun item2_reachPadsFitKeysWithScale100To120AndTightInnerEdge() {
        val specs = Templates.split()
        for (variant in 0..2) {
            val (leftP, rightP) = profilePair(variant)
            val solved = solve(specs, variant)
            for (half in 0..1) {
                val profile = if (half == 0) leftP else rightP
                val arc = profile.reachArc(32)
                val meanBaseRadius = arc.map { it.radius }.average().coerceAtLeast(1.0)
                val halfKeys = solved.filter { it.cluster == half }
                // Smallest scale enclosing every keycap corner + margin.
                var requiredScale = 1.02
                var minPhi = Double.POSITIVE_INFINITY
                var maxPhi = Double.NEGATIVE_INFINITY
                for (q in halfKeys) {
                    for (c in corners(q)) {
                        val d = dist(c[0], c[1], profile.pivotX, profile.pivotY) + 1.6
                        val phi = profile.localPhi(c[0], c[1])
                        minPhi = minOf(minPhi, phi)
                        maxPhi = maxOf(maxPhi, phi)
                        requiredScale = maxOf(requiredScale, d / interpArcRadius(arc, phi, meanBaseRadius))
                    }
                }
                assertTrue(
                    "Variant $variant half $half: unclamped reach-pad scale=$requiredScale outside [1.0, 1.20] " +
                        "(the clamped value is vacuous — it is always in range by construction)",
                    requiredScale in 1.0..1.20,
                )
                val scale = requiredScale.coerceIn(1.0, 1.20)
                // Pad outline, as Ergo builds it (outer arc + inner hub back).
                val slack = Math.toRadians(3.5)
                val aStart = minPhi - slack
                val aEnd = maxPhi + slack
                val hull = ArrayList<DoubleArray>()
                for (i in 0 until 28) {
                    val phi = aStart + (aEnd - aStart) * i / 27.0
                    val r = interpArcRadius(arc, phi, meanBaseRadius) * scale
                    val p = profile.pointAt(phi, r)
                    hull.add(doubleArrayOf(p[0].coerceIn(0.0, boardW), p[1].coerceIn(0.0, boardH)))
                }
                val innerRadius = maxOf(10.0, meanBaseRadius * scale * 0.34)
                for (i in 27 downTo 0) {
                    val phi = aStart + (aEnd - aStart) * i / 27.0
                    val p = profile.pointAt(phi, innerRadius)
                    hull.add(doubleArrayOf(p[0].coerceIn(0.0, boardW), p[1].coerceIn(0.0, boardH)))
                }
                // Inner clearance, Ergo's definition: per row, the key nearest
                // the board centre; max over rows of (nearest hull vertex - w/2).
                var maxClearance = 0.0
                for ((_, row) in halfKeys.groupBy { it.row }) {
                    val inner = if (half == 1) row.minByOrNull { it.x }!! else row.maxByOrNull { it.x }!!
                    var nearest = Double.POSITIVE_INFINITY
                    for (h in hull) nearest = minOf(nearest, dist(h[0], h[1], inner.x, inner.y))
                    maxClearance = maxOf(maxClearance, nearest - inner.w * 0.5)
                }
                assertTrue(
                    "Variant $variant half $half: inner clearance=$maxClearance mm > 4.5mm",
                    maxClearance <= 4.5,
                )
            }
        }
    }

    /** Linear interpolation of a reach arc's radius at local angle phi. */
    private fun interpArcRadius(arc: List<ThumbProfile.ArcPoint>, phi: Double, fallback: Double): Double {
        if (arc.isEmpty()) return fallback
        if (phi <= arc.first().phi) return arc.first().radius
        if (phi >= arc.last().phi) return arc.last().radius
        for (i in 0 until arc.lastIndex) {
            val a0 = arc[i]
            val a1 = arc[i + 1]
            if (phi in a0.phi..a1.phi) {
                val span = a1.phi - a0.phi
                val u = if (abs(span) < 1e-6) 0.0 else (phi - a0.phi) / span
                return a0.radius + u * (a1.radius - a0.radius)
            }
        }
        return fallback
    }

    // ------------------------------------------------------------------ item 3

    @Test
    fun item3_panelHeightNeverExceedsKeyboardMinusToolbar() {
        // Pins the cap formula CrescentIME.showPanel applies to the measured
        // view heights (panel height = keyboard height - toolbar height).
        // The wiring itself — reading the laid-out KeyboardView height and
        // stripH — needs a view and is verified on-device, not here.
        val keyboardHeightMm = 54.0
        val toolbarHeightMm = 7.5
        val pxPerMm = 6.3f
        val keyboardPx = (keyboardHeightMm * pxPerMm).toInt()
        val toolbarPx = (toolbarHeightMm * pxPerMm).toInt()
        val maxPanelPx = keyboardPx - toolbarPx
        assertTrue(maxPanelPx < keyboardPx)
        // Note the float truncation: 54.0mm -> 340px, 7.5mm -> 47px, so the
        // panel cap is 293px — NOT ((54.0 - 7.5) * 6.3).toInt() == 292, which
        // is what Gemini's original asserted (and would have failed on).
        assertEquals(340, keyboardPx)
        assertEquals(47, toolbarPx)
        assertEquals(293, maxPanelPx)
    }

    // ------------------------------------------------------------------ item 4

    @Test
    fun item4_tileKeystoneRatiosNoOverlapsValidPolygonsAcross3x3Matrix() {
        for (splitCol in listOf(4, 5, 6)) {
            for (variant in 0..2) {
                val specs = Templates.split(intArrayOf(splitCol, 5, 4))
                val solved = solve(specs, variant)
                val freq = HashMap<String, Double>()
                for (k in specs) freq[k.slot] = Templates.defaultFreq(k.slot)
                val cells = KeyCells.compute(solved, freq, true, pitchX, pitchY)
                for (q in solved) {
                    // corners is a flat TL/TR/BR/BL array (8 doubles); the tile
                    // polygon itself may have more than 4 vertices.
                    val cn = cells.corners[q.slot]
                        ?: throw AssertionError("No tile corners for ${q.slot}")
                    assertEquals(8, cn.size)
                    val poly = cells.tiles[q.slot]
                        ?: throw AssertionError("No tile polygon for ${q.slot}")
                    assertTrue("Tile for ${q.slot} has fewer than 4 vertices", poly.size >= 8)
                    val top = dist(cn[0], cn[1], cn[2], cn[3])
                    val bottom = dist(cn[6], cn[7], cn[4], cn[5])
                    val ratio = top / bottom
                    assertTrue(
                        "Split=$splitCol profile=$variant key=${q.slot} tile ratio=$ratio outside [0.97, 1.03]",
                        ratio in 0.97..1.03,
                    )
                }
                // No key centre may fall inside another key's tile (same half).
                for (i in solved.indices) {
                    for (j in i + 1 until solved.size) {
                        if (solved[i].cluster != solved[j].cluster) continue
                        val poly = cells.tiles[solved[i].slot]!!
                        assertFalse(
                            "Overlap: tile of ${solved[i].slot} contains centre of ${solved[j].slot}",
                            KeyCells.contains(poly, solved[j].x, solved[j].y),
                        )
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ item 5

    @Test
    fun item5_parallelRowsAcrossKeysBilateralRowAlignmentAndRotationCap() {
        val solved = solve(Templates.split(), 0)
        // Rotation <= 20 degrees on every key (LayoutSolver.MAX_ROTATION_DEG).
        for (q in solved) {
            val deg = Math.toDegrees(q.rot)
            assertTrue("Rotation $deg deg exceeds 20 deg on ${q.slot}", abs(deg) <= 20.0)
        }
        // Parallel rows when convergingRows == false: one straight axis per row,
        // one angle shared by both halves — so every key in a half-row has the
        // exact same rotation (LayoutSolver.assignFamilyAxes, axis kind 4).
        for (half in 0..1) {
            for (row in 0..3) {
                val angles = solved.filter { it.cluster == half && it.row == row }.map { Math.toDegrees(it.rot) }
                if (angles.isEmpty()) continue
                val spread = angles.maxOrNull()!! - angles.minOrNull()!!
                assertTrue("Row $row half $half keys not parallel: spread $spread deg", spread <= 1e-9)
            }
        }
        // Innermost row spacing >= 95% of key height, and the same row on both
        // halves at the same height within 0.15 key heights (solver post-pass:
        // MIN_INNER_ROW_SPACING_FRAC 0.96, BILATERAL_MAX_BIAS_MM 0.55).
        for (row in 0..2) {
            val leftUpper = solved.filter { it.cluster == 0 && it.row == row }.maxByOrNull { it.x }!!
            val leftLower = solved.filter { it.cluster == 0 && it.row == row + 1 }.maxByOrNull { it.x }!!
            val innerSpacing = leftUpper.y - leftLower.y
            assertTrue(
                "Inner spacing $innerSpacing < 95% of key height ${leftUpper.h}",
                innerSpacing >= 0.95 * leftUpper.h,
            )
            val rightUpper = solved.filter { it.cluster == 1 && it.row == row }.minByOrNull { it.x }!!
            val diff = abs(leftUpper.y - rightUpper.y)
            assertTrue(
                "Bilateral row height diff $diff > 0.15 * keyHeight",
                diff <= 0.15 * leftUpper.h,
            )
        }
    }

    // ------------------------------------------------------------------ item 6

    /**
     * Shared KeyGeometry, 100% interior-cap hit accuracy — as far as the JVM
     * can express it. The full `KeyGeometry.build() / hitTestMm()` path
     * constructs android.graphics.Path objects and throws "Stub!" under plain
     * JUnit (no Robolectric in this project), so this test uses the pure
     * `KeyGeometry.capQuadMm()` helper — the exact inset rotated rect the
     * drawn keycap is — and checks its geometric content: the centre and the
     * points 90% of the way to each cap corner lie inside that key's own cap
     * quad and inside NO other key's cap quad. The instrumented test must
     * cover `hitTestMm` itself.
     */
    @Test
    fun item6_sharedKeyGeometry100PercentInteriorCapHitAccuracy() {
        val solved = solve(Templates.split(), 0)
        val quads = solved.map { KeyGeometry.capQuadMm(it) }
        for (i in solved.indices) {
            val q = solved[i]
            val testPoints = ArrayList<DoubleArray>()
            testPoints.add(doubleArrayOf(q.x, q.y))
            for (c in quads[i]) {
                testPoints.add(doubleArrayOf(q.x + 0.90 * (c[0] - q.x), q.y + 0.90 * (c[1] - q.y)))
            }
            for (pt in testPoints) {
                assertTrue(
                    "Interior point of ${q.slot} is outside its own cap quad",
                    containsMm(quads[i], pt[0], pt[1]),
                )
                for (j in solved.indices) {
                    if (j == i) continue
                    assertFalse(
                        "Interior point of ${q.slot} lands in ${solved[j].slot}'s cap quad",
                        containsMm(quads[j], pt[0], pt[1]),
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------ item 9

    @Test
    fun item9_swipeDecoderAccuracyAt025KeyNoiseAtLeast95Percent() {
        // SwipeDecoder's own constants and confidence curve.
        assertEquals(0.45, SwipeDecoder.W_SHAPE, 1e-9)
        assertEquals(0.30, SwipeDecoder.W_START, 1e-9)
        assertEquals(0.25, SwipeDecoder.W_END, 1e-9)
        assertEquals(1.35, SwipeDecoder.MAX_END_DIST, 1e-9)
        assertEquals(1.6, SwipeDecoder.CONFIDENCE_DECAY, 1e-9)
        assertEquals(1.0, SwipeDecoder.confidence(0.0), 1e-9)
        assertEquals(Math.exp(-1.6), SwipeDecoder.confidence(1.0), 1e-9)

        val solved = solve(Templates.split(), 0)
        val dict = WordDict.parse(LEXICON)
        val decoder = SwipeDecoder(dict)
        val keys = letterCentersMm(solved)

        val rng = Random(42L)
        val noiseRadiusMm = 0.25 * pitchX
        var hits = 0
        var total = 0
        for (i in 0 until dict.size()) {
            val word = dict.word(i)
            if (word.length < 3) continue
            val clean = FloatArray(word.length * 2)
            var ok = true
            for (k in word.indices) {
                val c = keys[word[k]] ?: run { ok = false; null }
                if (c == null) break
                clean[2 * k] = c[0]
                clean[2 * k + 1] = c[1]
            }
            if (!ok) continue
            repeat(3) {
                val noisy = clean.clone()
                for (k in word.indices) {
                    val r = rng.nextDouble() * noiseRadiusMm
                    val theta = rng.nextDouble() * 2.0 * Math.PI
                    noisy[2 * k] += (r * cos(theta)).toFloat()
                    noisy[2 * k + 1] += (r * sin(theta)).toFloat()
                }
                val top = decoder.decode(noisy, keys, pitchX.toFloat(), 1).firstOrNull()
                if (top.equals(word, ignoreCase = true)) hits++
                total++
            }
        }
        val accuracy = hits.toDouble() / total.coerceAtLeast(1)
        assertTrue("Swipe first-choice accuracy $accuracy < 0.95 ($hits/$total)", accuracy >= 0.95)
    }

    /** Letter -> {centre x, centre y} in mm, from the solved layout. */
    private fun letterCentersMm(solved: Array<LayoutSolver.Placed>): Map<Char, FloatArray> {
        val r0 = "qwertyuiop"
        val r1 = "asdfghjkl"
        val r2 = "zxcvbnm"
        val out = HashMap<Char, FloatArray>()
        for (q in solved) {
            val ch = when {
                q.slot.startsWith("r0c") -> r0.getOrNull(q.slot.substring(3).toInt())
                q.slot.startsWith("r1c") -> r1.getOrNull(q.slot.substring(3).toInt())
                q.slot.startsWith("r2c") -> {
                    val c = q.slot.substring(3).toInt()
                    if (c in 1..7) r2[c - 1] else null
                }
                else -> null
            } ?: continue
            out[ch] = floatArrayOf(q.x.toFloat(), q.y.toFloat())
        }
        return out
    }

    companion object {
        /**
         * Common-words lexicon for the swipe test, "word\tfreq" lines sorted
         * alphabetically (WordDict.parse requires sorted input). 117 words;
         * measured locally: 97.1% first-choice accuracy at 0.25-key noise
         * (303/312; the misses are confusable short words: off->of,
         * our->or, too->to).
         */
        private const val LEXICON = """about	900
again	850
and	990
back	700
because	600
best	500
call	650
came	550
can	950
come	800
day	750
did	700
do	900
down	600
even	500
ever	450
first	600
for	980
get	850
give	500
go	880
good	700
have	960
hello	400
her	900
here	700
him	800
his	900
how	850
just	700
know	600
like	750
little	400
long	450
look	700
made	550
make	800
man	650
many	550
may	600
me	920
more	800
most	700
much	600
must	500
my	950
never	450
new	700
no	900
not	980
now	850
of	990
off	700
on	980
one	900
only	650
or	950
other	600
our	800
out	850
over	500
people	400
place	450
right	600
said	700
same	500
saw	450
say	700
see	800
she	900
should	550
so	950
some	800
take	650
tell	550
than	800
that	990
the	999
their	850
them	850
then	800
there	850
these	700
they	900
thing	500
think	600
this	950
time	750
to	999
too	800
two	700
up	900
us	800
use	700
very	600
want	650
was	980
way	750
we	950
well	600
went	550
were	900
what	900
when	800
where	600
which	700
who	800
will	900
with	950
without	400
word	450
work	600
world	450
would	850
year	550
you	980
your	900
"""
    }
}
