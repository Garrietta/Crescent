package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/** A letter on both halves of the split keyboard: the template, and the typing test's labels. */
public final class SharedLetterTest {

    private static Map<String, KeySpec> bySlot(KeySpec[] ks) {
        Map<String, KeySpec> m = new HashMap<>();
        for (KeySpec k : ks) m.put(k.slot, k);
        return m;
    }

    @Test
    public void theSharedLetterGetsASecondKeyOnTheRight() {
        KeySpec[] plain = Templates.split(new int[]{6, 5, 3});
        KeySpec[] shared = Templates.split(new int[]{6, 5, 3}, new boolean[]{true, false, false});
        assertEquals(plain.length + 1, shared.length);
        Map<String, KeySpec> m = bySlot(shared);
        assertEquals(0, m.get("r0c5").cluster);
        KeySpec twin = m.get("r0c5" + Templates.TWIN);
        assertNotNull(twin);
        assertEquals(1, twin.cluster);
        // it is the first key of the right half's top row, just before u
        assertTrue(twin.gx < m.get("r0c6").gx);
        for (KeySpec k : shared) {
            if (k.cluster == 1 && k.row == 0 && k != twin) assertTrue(k.gx > twin.gx);
        }
        Set<String> slots = new HashSet<>();
        for (KeySpec k : shared) assertTrue("duplicate slot " + k.slot, slots.add(k.slot));
        assertEquals(Templates.defaultFreq("r0c5"), twin.freq, 0);
        assertEquals("r0c5", Templates.original("r0c5d"));
    }

    @Test
    public void nothingSharedIsTheOldTemplate() {
        KeySpec[] a = Templates.split(new int[]{5, 5, 4});
        KeySpec[] b = Templates.split(new int[]{5, 5, 4}, new boolean[3]);
        assertEquals(a.length, b.length);
        for (int i = 0; i < a.length; i++) {
            assertEquals(a[i].slot, b[i].slot);
            assertEquals(a[i].gx, b[i].gx, 0);
        }
    }

    @Test
    public void aTapOnEitherYIsAHitNotAReach() {
        double p = 8.6;
        Map<String, LayoutSolver.Placed> keys = new HashMap<>();
        keys.put("r0c4", new LayoutSolver.Placed("r0c4", 40, 50, 0, p, p, 0, 0, 4.5));
        keys.put("r0c5", new LayoutSolver.Placed("r0c5", 40 + p, 50, 0, p, p, 0, 0, 5.5));
        keys.put("r0c5d", new LayoutSolver.Placed("r0c5d", 120, 50, 0, p, p, 1, 0, 0.5));
        keys.put("r0c6", new LayoutSolver.Placed("r0c6", 120 + p, 50, 0, p, p, 1, 0, 1.5));
        Map<Character, String> chars = new HashMap<>();
        chars.put('t', "r0c4");
        chars.put('y', "r0c5");
        chars.put('u', "r0c6");
        TapLabeler l = new TapLabeler(keys, chars, new String[0], p, true);
        assertEquals("r0c5d", l.slotFor('y', "r0c6"));
        assertEquals("r0c5", l.slotFor('y', "r0c4"));
        List<TapLabeler.Event> ev = new ArrayList<>();
        ev.add(new TapLabeler.Event(TapLabeler.CHAR, "r0c5d", 'y', 120, 50, 1000, 1, 0.9));
        ev.add(new TapLabeler.Event(TapLabeler.CHAR, "r0c5", 'y', 40 + p, 50, 1300, 1, 0.1));
        TapLabeler.Result r = l.label("yy", ev);
        assertEquals(2, r.hits);
        assertEquals(0, r.reaches);
    }
}
