package com.garrietta.crescent

import com.garrietta.crescent.core.KeyCells
import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.ThumbProfile
import com.garrietta.crescent.keyboard.Board
import com.garrietta.crescent.keyboard.KeyScene
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.keyboard.SceneBuilder
import com.garrietta.crescent.keyboard.SceneSpec
import com.garrietta.crescent.layout.DisplayMm
import com.garrietta.crescent.layout.Mode

/** Real layouts on the Fold's two screens, as the app makes them. */
object Scenes {
    /** 1 px = 1 dp, so distances in tests read in dp. */
    fun cover(mode: Mode = Mode.FULL, board: Board = Board.LETTERS, numberRow: Boolean = false, density: Float = 1f) = make(475.4, 751.2, mode, board, numberRow, density)
    fun main(mode: Mode = Mode.SPLIT, board: Board = Board.LETTERS, numberRow: Boolean = false, density: Float = 1f) = make(911.2, 687.2, mode, board, numberRow, density)

    private fun make(wDp: Double, hDp: Double, mode: Mode, board: Board, numberRow: Boolean, density: Float): KeyScene {
        val perMm = (160 / 25.4 * density).toFloat()
        val d = DisplayMm((wDp * density).toInt(), (hDp * density).toInt(), perMm, perMm)
        val w = d.widthMm
        val h = d.heightMm
        val narrow = w < 100
        val p = LayoutSolver.Params().apply {
            pitchX = when (mode) { Mode.FULL -> minOf(7.4, (w - 2.4) / 10.15); Mode.SPLIT -> minOf(8.6, (w - 14.4) / 13); else -> if (narrow) 6.8 else 7.6 }
            pitchY = minOf(pitchX * (if (narrow) 1.34 else 1.16), h * (if (h > w) 0.40 else 0.50) / 4.35)
            xMin = 1.2
            xMax = w - 1.2
            yMin = 5.3
            yMax = 5.3 + h * (if (h > w) 0.40 else 0.50)
        }
        val l = ThumbProfile.defaults(false, w, h)
        val r = ThumbProfile.defaults(true, w, h)
        val q = LayoutSolver.solve(Templates.forMode(mode, intArrayOf(5, 5, 4), booleanArrayOf(false, true, true)), mode, l, r, null, null, p)
        val cells = KeyCells.compute(q, emptyMap(), mode == Mode.SPLIT, p.pitchX, p.pitchY)
        val caps = when (board) { Board.LETTERS -> Pages.letters; Board.SYMBOLS -> Pages.symbols; Board.SYMBOLS_MORE -> Pages.symbolsMore; else -> emptyMap() }
            .let { if (numberRow) Pages.underDigits(it) else it }
        return SceneBuilder.build(SceneSpec(board, mode, q, q, cells, emptyMap(), caps, d, p.pitchX, p.pitchY,
            l.pivotX, l.pivotY, r.pivotX, r.pivotY, d.widthPx, 0, (24 * density).toInt(), density, numberRow, false, true, if (narrow) Mode.FULL else Mode.SPLIT))
    }
}
