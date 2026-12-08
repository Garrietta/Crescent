package com.garrietta.crescent

import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import com.garrietta.crescent.core.KeyCells
import com.garrietta.crescent.core.LayoutSolver
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Single authoritative geometry snapshot, built once per layout (Build 15, item 6).
 * One source for draw / hit / labels / swipe / toolbar line / pads — so the key a
 * touch hits is the key that was drawn, not a neighbouring tile.
 *
 * Port of Gemini's KeyGeometry idea onto REAL types only:
 *  - layout is `Array<LayoutSolver.Placed>` (Gemini's SolvedLayout does not exist);
 *  - tiles are the real `KeyCells.Result` (tiles / anchors / corners maps keyed
 *    by slot String — Gemini's `List<Cell>` with capQuad/tilePolygon does not exist);
 *  - reach arcs are the real `ReachArcs` defined in Ergo.kt (Gemini's
 *    `Ergo.ReachArcsResult` / `ThumbProfile` data class / `Ergo` object do not exist).
 * No new dependencies, no Gemini competing types.
 *
 * Coordinates: millimetres are display-frame mm (origin bottom-left, y up — the
 * same frame as LayoutSolver, KeyCells and Geo). Pixels are Android view px
 * (origin top-left, y down). [yOffsetMm] is the mm subtracted from layout Y
 * before the px conversion — KeyboardView's assumedGapMm (reserved bottom area);
 * pass 0.0 when the view has no bottom reserve.
 *
 * Cap vs tile, and why hitTestMm's done-criterion holds: the drawn keycap is the
 * inset rounded rect KeyboardView.buildCap draws (gap = min(3dp, 6% of key
 * height) all round, radius = min(8dp, 36% of the smaller inset half-size)), so
 * capQuadMm below is that exact inset rect. Its four corners are the outermost
 * points of the drawn cap, so every point inside the DRAWN cap is inside the
 * cap quad and pass 1 returns that key before any tile is consulted. In tile
 * (trapezoid) mode the drawn shape is the KeyShape-inset tile; hit-testing uses
 * the raw tile polygon, exactly as KeyboardView does today (hitTile = raw tile),
 * so the hit area is the drawn tile plus the half-gap — never a neighbour.
 */
class KeyGeometry private constructor(
    val layout: Array<LayoutSolver.Placed>,
    val tiles: KeyCells.Result?,
    val reachArcs: ReachArcs,
    val pxPerMmX: Float,
    val pxPerMmY: Float,
    val viewWidthPx: Float,
    val viewHeightPx: Float,
    /** Mm subtracted from layout Y before converting to px (KeyboardView gap). */
    val yOffsetMm: Double,
    val keyEntries: List<KeyEntry>,
    val leftPadPathPx: Path,
    val rightPadPathPx: Path,
    val baseplatePathPx: Path,
    val toolbarBottomPathPx: Path,
    /** Wave canopy (C1): upper edge is the wave, lower edge is the toolbar
     *  curve extended below it so it overlaps the pads. */
    val canopyPathPx: Path,
    val toolbarHeightPx: Float,
) {
    data class KeyEntry(
        val slot: String,
        val placed: LayoutSolver.Placed,
        /** Key centre, mm (display frame). */
        val centerMm: DoubleArray,
        /** Label anchor, mm — KeyCells anchor, falling back to the centre. */
        val labelMm: DoubleArray,
        val centerPx: PointF,
        val labelPx: PointF,
        /** Drawn keycap corners, mm: inset rotated rect, BL / BR / TR / TL. */
        val capCornersMm: List<DoubleArray>,
        val capCornersPx: List<PointF>,
        /** Full tile polygon, mm (KeyCells.Result.tiles, y-up order as stored). */
        val tilePolygonMm: List<DoubleArray>,
        /** Tile corners TL / TR / BR / BL, mm (KeyCells.Result.corners). */
        val tileCornersMm: List<DoubleArray>,
        val tileCornersPx: List<PointF>,
        val capPathPx: Path,
        val tilePathPx: Path,
        /** Union of the cap-path and tile-path bounds, px. */
        val boundsPx: RectF,
    )

    fun mmToPxX(xMm: Double): Float = (xMm * pxPerMmX).toFloat()

    /** Mm Y (origin bottom-left, y up) to Android Canvas Y (origin top-left, y down). */
    fun mmToPxY(yMm: Double): Float = (viewHeightPx - (yMm - yOffsetMm) * pxPerMmY).toFloat()

    fun pxToMmX(xPx: Float): Double = xPx.toDouble() / pxPerMmX

    fun pxToMmY(yPx: Float): Double = yOffsetMm + (viewHeightPx - yPx).toDouble() / pxPerMmY

    fun entryForSlot(slot: String): KeyEntry? = keyEntries.firstOrNull { it.slot == slot }

    /** Toolbar curve in view px, for drawing the toolbar bottom line. */
    fun toolbarCurvePx(): List<PointF> =
        reachArcs.toolbarCurveMm.map { PointF(mmToPxX(it[0]), mmToPxY(it[1])) }

    /**
     * Authoritative hit test, in display-frame mm.
     *  1. Exact drawn footprint first: the inset cap quad — or the tile polygon
     *     in trapezoid mode — so keycap corners never bleed to a neighbour.
     *  2. Tile fallback (cap mode only): the surrounding tile, for comfortable
     *     touch slop in the gaps between keycaps.
     *  3. Nearest key within [NEAREST_SLOP_MM] slop, measured centre-distance
     *     minus half the key width.
     * Done-criterion: 100% of points inside a drawn keycap hit that key (pass 1).
     */
    fun hitTestMm(xMm: Double, yMm: Double, trapezoidMode: Boolean): KeyEntry? {
        // 1. Primary pass: exact drawn footprint first.
        for (entry in keyEntries) {
            val polyMm = if (trapezoidMode) entry.tilePolygonMm else entry.capCornersMm
            if (containsMm(polyMm, xMm, yMm)) return entry
        }
        // 2. Secondary pass: surrounding tile cell (cap mode only).
        if (!trapezoidMode) {
            for (entry in keyEntries) {
                if (containsMm(entry.tilePolygonMm, xMm, yMm)) return entry
            }
        }
        // 3. Nearest-key fallback within slop.
        var best: KeyEntry? = null
        var bestDist = NEAREST_SLOP_MM
        for (entry in keyEntries) {
            val d = hypot(xMm - entry.placed.x, yMm - entry.placed.y) - entry.placed.w * 0.5
            if (d < bestDist) {
                bestDist = d
                best = entry
            }
        }
        return best
    }

    fun hitTestPx(xPx: Float, yPx: Float, trapezoidMode: Boolean): KeyEntry? =
        hitTestMm(pxToMmX(xPx), pxToMmY(yPx), trapezoidMode)

    companion object {
        /** Nearest-key fallback slop, mm (Gemini's value, kept). */
        const val NEAREST_SLOP_MM = 2.2
        /** Keycap gap: 3dp in mm (1dp = 25.4/160 mm), matching KeyboardView.buildCap. */
        const val CAP_GAP_MM = 3.0 * 25.4 / 160.0
        /** Keycap corner radius cap: 8dp in mm, matching KeyboardView.buildCap. */
        const val CAP_RADIUS_MAX_MM = 8.0 * 25.4 / 160.0

        /**
         * Builds the snapshot for a layout.
         *
         * @param layout placed keys (ErgoEngine.layout).
         * @param tiles KeyCells result for [layout] (ErgoEngine.tiles); may be null,
         *   in which case tile polygons fall back to the cap quads.
         * @param reachArcs reach pads + toolbar curve (ErgoEngine.reachArcs()).
         * @param pxPerMmX pxPerMmY display scale (DisplayMm).
         * @param viewWidthPx viewHeightPx view size in px.
         * @param toolbarHeightMm toolbar (strip) height in mm, supplied by the
         *   caller — the real code has no fixed toolbar height; KeyboardView's
         *   strip height is measured at layout time.
         * @param yOffsetMm mm subtracted from layout Y before px conversion
         *   (KeyboardView's assumedGapMm); 0.0 when there is no bottom reserve.
         */
        fun build(
            layout: Array<LayoutSolver.Placed>,
            tiles: KeyCells.Result?,
            reachArcs: ReachArcs,
            pxPerMmX: Float,
            pxPerMmY: Float,
            viewWidthPx: Float,
            viewHeightPx: Float,
            toolbarHeightMm: Double,
            yOffsetMm: Double = 0.0,
        ): KeyGeometry {
            fun toPxX(xMm: Double): Float = (xMm * pxPerMmX).toFloat()
            fun toPxY(yMm: Double): Float =
                (viewHeightPx - (yMm - yOffsetMm) * pxPerMmY).toFloat()

            val entries = layout.map { q ->
                val capMm = capQuadMm(q)
                val capPx = capMm.map { PointF(toPxX(it[0]), toPxY(it[1])) }
                val tileFlat = tiles?.tiles?.get(q.slot)
                val tileMm: List<DoubleArray> = if (tileFlat != null && tileFlat.size >= 6) {
                    (0 until tileFlat.size / 2).map { i -> doubleArrayOf(tileFlat[2 * i], tileFlat[2 * i + 1]) }
                } else {
                    capMm
                }
                val tilePx = tileMm.map { PointF(toPxX(it[0]), toPxY(it[1])) }
                val cornersFlat = tiles?.corners?.get(q.slot)
                val tileCornersMm: List<DoubleArray> = if (cornersFlat != null && cornersFlat.size >= 8) {
                    (0 until 4).map { i -> doubleArrayOf(cornersFlat[2 * i], cornersFlat[2 * i + 1]) }
                } else {
                    // No stored corners: first four tile vertices (TL/TR/BR/BL order
                    // is not guaranteed here, but this is only a fallback).
                    tileMm.take(4)
                }
                val tileCornersPx = tileCornersMm.map { PointF(toPxX(it[0]), toPxY(it[1])) }
                val anchorFlat = tiles?.anchors?.get(q.slot)
                val labelMm = if (anchorFlat != null && anchorFlat.size >= 2) {
                    doubleArrayOf(anchorFlat[0], anchorFlat[1])
                } else {
                    doubleArrayOf(q.x, q.y)
                }
                // Cap corner radius matches buildCap: min(8dp, 36% of smaller inset half-size).
                val gapMm = min(CAP_GAP_MM, 0.06 * q.h)
                val hw = max(0.5, q.w / 2 - gapMm)
                val hh = max(0.5, q.h / 2 - gapMm)
                val radiusPx = (min(CAP_RADIUS_MAX_MM, 0.36 * min(hw, hh)) * pxPerMmX).toFloat()
                val capPath = buildRoundedPolyPath(capPx, radiusPx)
                val tilePath = buildClosedPolyPath(tilePx)
                val bounds = RectF()
                capPath.computeBounds(bounds, true)
                val tileBounds = RectF()
                tilePath.computeBounds(tileBounds, true)
                bounds.union(tileBounds)
                KeyEntry(
                    slot = q.slot,
                    placed = q,
                    centerMm = doubleArrayOf(q.x, q.y),
                    labelMm = labelMm,
                    centerPx = PointF(toPxX(q.x), toPxY(q.y)),
                    labelPx = PointF(toPxX(labelMm[0]), toPxY(labelMm[1])),
                    capCornersMm = capMm,
                    capCornersPx = capPx,
                    tilePolygonMm = tileMm,
                    tileCornersMm = tileCornersMm,
                    tileCornersPx = tileCornersPx,
                    capPathPx = capPath,
                    tilePathPx = tilePath,
                    boundsPx = bounds,
                )
            }

            val leftPadPath = buildSmoothClosedPath(
                reachArcs.leftPad.outlineMm.map { PointF(toPxX(it[0]), toPxY(it[1])) },
            )
            val rightPadPath = buildSmoothClosedPath(
                reachArcs.rightPad.outlineMm.map { PointF(toPxX(it[0]), toPxY(it[1])) },
            )

            // Baseplate spans the whole view (used only when the Baseplate toggle is on).
            val baseplatePath = Path().apply {
                addRect(0f, 0f, viewWidthPx, viewHeightPx, Path.Direction.CW)
            }

            val toolbarCurvePx = reachArcs.toolbarCurveMm.map { PointF(toPxX(it[0]), toPxY(it[1])) }
            val toolbarLinePath = Path().apply {
                if (toolbarCurvePx.isNotEmpty()) {
                    moveTo(0f, toolbarCurvePx.first().y)
                    for (pt in toolbarCurvePx) lineTo(pt.x, pt.y)
                    lineTo(viewWidthPx, toolbarCurvePx.last().y)
                }
            }

            // Canopy (C1 wave): upper edge is the wave, lower edge is the
            // toolbar curve extended CANOPY_OVERLAP_MM below it so the canopy
            // overlaps the pads and no slit of app shows at the junction.
            // Above the wave stays transparent — the app shows through where
            // the wave dips. Falls back to the old toolbar area (flush to the
            // view top) only when the wave samples are missing.
            val canopyWavePx = reachArcs.canopyWaveMm.map { PointF(toPxX(it[0]), toPxY(it[1])) }
            val canopyPath = Path().apply {
                if (canopyWavePx.isNotEmpty() && toolbarCurvePx.isNotEmpty()) {
                    moveTo(canopyWavePx.first().x, canopyWavePx.first().y)
                    for (pt in canopyWavePx) lineTo(pt.x, pt.y)
                    lineTo(viewWidthPx, toolbarCurvePx.last().y + (CANOPY_OVERLAP_MM * pxPerMmY).toFloat())
                    for (i in toolbarCurvePx.indices.reversed()) {
                        lineTo(toolbarCurvePx[i].x, toolbarCurvePx[i].y + (CANOPY_OVERLAP_MM * pxPerMmY).toFloat())
                    }
                    lineTo(0f, toolbarCurvePx.first().y + (CANOPY_OVERLAP_MM * pxPerMmY).toFloat())
                    close()
                } else {
                    moveTo(0f, 0f)
                    lineTo(viewWidthPx, 0f)
                    if (toolbarCurvePx.isNotEmpty()) {
                        lineTo(viewWidthPx, toolbarCurvePx.last().y)
                        for (i in toolbarCurvePx.indices.reversed()) {
                            lineTo(toolbarCurvePx[i].x, toolbarCurvePx[i].y)
                        }
                        lineTo(0f, toolbarCurvePx.first().y)
                    } else {
                        val hPx = (toolbarHeightMm * pxPerMmY).toFloat()
                        lineTo(viewWidthPx, hPx)
                        lineTo(0f, hPx)
                    }
                    close()
                }
            }

            return KeyGeometry(
                layout = layout,
                tiles = tiles,
                reachArcs = reachArcs,
                pxPerMmX = pxPerMmX,
                pxPerMmY = pxPerMmY,
                viewWidthPx = viewWidthPx,
                viewHeightPx = viewHeightPx,
                yOffsetMm = yOffsetMm,
                keyEntries = entries,
                leftPadPathPx = leftPadPath,
                rightPadPathPx = rightPadPath,
                baseplatePathPx = baseplatePath,
                toolbarBottomPathPx = toolbarLinePath,
                canopyPathPx = canopyPath,
                toolbarHeightPx = (toolbarHeightMm * pxPerMmY).toFloat(),
            )
        }

        /**
         * Drawn keycap corners in mm: the Placed slot inset by the buildCap gap
         * (min(3dp, 6% of key height)), rotated by the key's rotation.
         * Order BL / BR / TR / TL in y-up mm.
         */
        fun capQuadMm(q: LayoutSolver.Placed): List<DoubleArray> {
            val gapMm = min(CAP_GAP_MM, 0.06 * q.h)
            val hw = max(0.5, q.w / 2 - gapMm)
            val hh = max(0.5, q.h / 2 - gapMm)
            val c = cos(q.rot)
            val s = sin(q.rot)
            val local = arrayOf(
                doubleArrayOf(-hw, -hh),
                doubleArrayOf(hw, -hh),
                doubleArrayOf(hw, hh),
                doubleArrayOf(-hw, hh),
            )
            return local.map { (lx, ly) ->
                doubleArrayOf(q.x + lx * c - ly * s, q.y + lx * s + ly * c)
            }
        }

        private fun buildClosedPolyPath(pts: List<PointF>): Path = Path().apply {
            if (pts.isEmpty()) return@apply
            moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
            close()
        }

        /**
         * Clean, uniform rounded polygon path with clamped corner radius, so no
         * key ever exhibits square-corner glitches or self-intersecting arcs
         * (Gemini's builder, kept: the real KeyShape rounding lives in the view
         * and needs a tile + corners; this path is the shared-geometry equivalent).
         */
        private fun buildRoundedPolyPath(pts: List<PointF>, radiusPx: Float): Path = Path().apply {
            val n = pts.size
            if (n < 3) return@apply
            for (i in 0 until n) {
                val prev = pts[(i - 1 + n) % n]
                val curr = pts[i]
                val next = pts[(i + 1) % n]
                val v1x = prev.x - curr.x
                val v1y = prev.y - curr.y
                val v2x = next.x - curr.x
                val v2y = next.y - curr.y
                val len1 = hypot(v1x, v1y).coerceAtLeast(1e-3f)
                val len2 = hypot(v2x, v2y).coerceAtLeast(1e-3f)
                val r = radiusPx.coerceAtMost(minOf(len1, len2) * 0.32f)
                val p1x = curr.x + (v1x / len1) * r
                val p1y = curr.y + (v1y / len1) * r
                val p2x = curr.x + (v2x / len2) * r
                val p2y = curr.y + (v2y / len2) * r
                if (i == 0) moveTo(p1x, p1y) else lineTo(p1x, p1y)
                quadTo(curr.x, curr.y, p2x, p2y)
            }
            close()
        }

        private fun buildSmoothClosedPath(pts: List<PointF>): Path = Path().apply {
            val n = pts.size
            if (n < 3) return@apply
            val startMidX = (pts[n - 1].x + pts[0].x) * 0.5f
            val startMidY = (pts[n - 1].y + pts[0].y) * 0.5f
            moveTo(startMidX, startMidY)
            for (i in 0 until n) {
                val curr = pts[i]
                val next = pts[(i + 1) % n]
                val midX = (curr.x + next.x) * 0.5f
                val midY = (curr.y + next.y) * 0.5f
                quadTo(curr.x, curr.y, midX, midY)
            }
            close()
        }
    }
}

/** Ray-casting point-in-polygon over a list of [x, y] mm points. */
private fun containsMm(polyMm: List<DoubleArray>, x: Double, y: Double): Boolean {
    val n = polyMm.size
    if (n < 3) return false
    var inside = false
    var j = n - 1
    for (i in 0 until n) {
        val xi = polyMm[i][0]
        val yi = polyMm[i][1]
        val xj = polyMm[j][0]
        val yj = polyMm[j][1]
        if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}
