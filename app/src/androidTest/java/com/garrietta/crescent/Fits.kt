package com.garrietta.crescent

import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Screen
import org.json.JSONArray

/** Two real keyboards to look at and to type on: where the keys of one person had gone after several typing tests. */
object Fits {
    /** A key as it was drawn: its middle and size in px, y down, and how far it was turned, degrees clockwise. */
    class Key(val x: Float, val y: Float, val turn: Float, val w: Float, val h: Float)

    private fun read(s: String, down: Float = 0f) = s.trim().split(",").associate { l ->
        l.trim().split(" ").let { f -> f[0] to Key(f[1].toFloat(), f[2].toFloat() + down, f[3].toFloat(), f[4].toFloat(), f[5].toFloat()) }
    }

    /** The folded one, from a screenshot of Dec 25. */
    val FOLDED = read("""
        r0c0 109 1208 13 99 124, r0c1 221 1213 3 94 124, r0c2 331 1210 -3 94 124, r0c3 444 1218 0 97 128, r0c4 559 1224 2 96 124,
        r0c5 674 1234 4 94 122, r0c6 783 1243 1 88 126, r0c7 892 1240 -5 94 122, r0c8 1006 1222 -13 90 122, r0c9 1115 1216 -17 88 120,
        r1c0 155 1355 -2 100 118, r1c1 275 1369 -1 100 134, r1c2 390 1371 0 94 138, r1c3 506 1378 3 98 136, r1c4 620 1381 4 92 126,
        r1c5 733 1391 4 96 122, r1c6 846 1390 1 94 118, r1c7 957 1378 -6 92 122, r1c8 1069 1370 -12 90 114,
        r2c0 176 1508 7 144 128, r2c1 318 1514 5 90 104, r2c2 424 1521 5 90 110, r2c3 533 1532 4 92 118, r2c4 635 1530 3 78 122,
        r2c5 743 1544 2 110 126, r2c6 861 1537 -1 88 120, r2c7 970 1526 -7 94 112, r2c8 1115 1517 -13 146 118,
        r3c0 169 1661 13 116 114, r3c1 312 1658 8 116 124, r3c2 439 1666 3 96 122, r3c3 705 1689 -1 402 130, r3c4 985 1674 -4 96 122, r3c5 1128 1669 -9 142 120
    """)

    /** The unfolded one, read off a video of Dec 14. G and V are on both halves. */
    val UNFOLDED = read("""
        r0c0 251 190 4 148 156, r0c1 398 204 5 122 146, r0c2 548 214 6 148 133, r0c3 692 220 5 102 120, r0c4 845 227 4 175 120,
        r1c0 307 354 1 172 126, r1c1 461 357 1 108 120, r1c2 588 361 2 108 120, r1c3 715 361 3 115 126, r1c4 862 364 3 162 126,
        r2c0 304 508 1 188 143, r2c1 471 511 2 108 140, r2c2 588 514 3 102 146, r2c3 718 514 3 128 160, r2c4 869 521 3 142 166,
        r3c0 264 675 1 142 146, r3c1 411 678 2 115 140, r3c2 538 688 4 108 153, r3c3L 735 718 5 242 193,
        r0c5 1731 261 -8 122 120, r0c6 1864 234 -9 122 133, r0c7 2004 220 -6 128 140, r0c8 2138 207 -4 115 133, r0c9 2298 200 -2 155 133,
        r1c4d 1670 401 -9 142 126, r1c5 1817 388 -8 122 126, r1c6 1951 378 -7 122 126, r1c7 2088 364 -5 122 126, r1c8 2245 354 -3 162 126,
        r2c4d 1697 548 -7 128 126, r2c5 1837 535 -6 122 126, r2c6 1984 521 -6 135 126, r2c7 2121 508 -5 122 133, r2c8 2292 501 -2 162 126,
        r3c3R 1821 722 -5 242 206, r3c4 2001 695 -4 95 160, r3c5 2172 675 -2 229 160
    """, down = 812f)

    /** Stores [keys] as the layout of the screen that is on, as the build they were made with would have; [sized]: as large as they were, too, which nothing but taps can make them. */
    fun plant(d: Driver, mode: Mode, keys: Map<String, Key>, sized: Boolean = true) {
        val p = Prefs(d.ctx)
        val s = Screen.of(d.ctx)
        p.setModeFor(s.posture.id, mode.name)
        p.evenKeys = false
        p.bumpErgo()
        LayoutRepository.engine(d.ctx, p, s).save()
        val store = LayoutStore(d.ctx)
        val o = store.load(s.posture.id)
        val m = o.getJSONObject("modes").getJSONObject(mode.name)
        val cur = m.getJSONArray("cur")
        val dp = d.ctx.resources.displayMetrics.density
        for (i in 0 until cur.length()) {
            val q = cur.getJSONArray(i)
            val k = keys.getValue(q.getString(0))
            q.put(1, k.x / s.display.pxPerMmX.toDouble())
            q.put(2, (s.display.heightPx - k.y) / s.display.pxPerMmY.toDouble())
            q.put(3, -Math.toRadians(k.turn.toDouble()))
            if (!sized) continue
            // what was drawn, and the gap round it
            q.put(4, (k.w + 5 * dp) / s.display.pxPerMmX.toDouble())
            q.put(5, (k.h + 6 * dp) / s.display.pxPerMmY.toDouble())
        }
        m.put("cur", cur).put("base", JSONArray(cur.toString()))
        store.save(s.posture.id, o)
        p.bumpErgo()
    }
}
