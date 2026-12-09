package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Build 16: double-tapping shift locks caps (core.ShiftKey, used by CrescentIME). */
public class ShiftKeyTest {

    private static final ShiftKey.State OFF = ShiftKey.State.OFF, ON = ShiftKey.State.ON, LOCK = ShiftKey.State.LOCK;

    @Test
    public void doubleTapFromOffLocks() {
        ShiftKey s = new ShiftKey();
        assertEquals(ON, s.tap(1000));
        assertEquals(LOCK, s.tap(1250));
    }

    /** The old code's first failure: at the start of a sentence auto-cap has shift on already. */
    @Test
    public void doubleTapFromAutoCapLocks() {
        ShiftKey s = new ShiftKey();
        assertEquals(ON, s.auto(true));
        assertEquals(OFF, s.tap(1000)); // a single tap still means "lowercase this one"
        assertEquals(LOCK, s.tap(1200));
    }

    /** The old code's second failure: a selection update between the taps reset shift to off. */
    @Test
    public void selectionUpdateBetweenTapsDoesNotUndoTheFirstTap() {
        ShiftKey s = new ShiftKey();
        s.auto(false);
        assertEquals(ON, s.tap(1000));
        assertEquals(ON, s.auto(false)); // onUpdateSelection -> updateShiftAuto
        assertEquals(LOCK, s.tap(1300));
    }

    /** Measured finger-down to finger-down: a normal double tap with each press held ~120ms. */
    @Test
    public void ordinaryDoubleTapTimingLocks() {
        ShiftKey s = new ShiftKey();
        s.tap(10_000);
        assertEquals(LOCK, s.tap(10_000 + 120 + 280)); // hold 120ms, 280ms to the next press
    }

    @Test
    public void slowTapsToggle() {
        ShiftKey s = new ShiftKey();
        assertEquals(ON, s.tap(1000));
        assertEquals(OFF, s.tap(1000 + ShiftKey.DOUBLE_TAP_MS + 1));
        assertEquals(ON, s.tap(3000));
    }

    @Test
    public void tapUnlocksAndTheNextQuickTapDoesNotRelock() {
        ShiftKey s = new ShiftKey();
        s.tap(0);
        assertEquals(LOCK, s.tap(200));
        assertEquals(OFF, s.tap(5000));
        assertEquals(ON, s.tap(5200));
    }

    @Test
    public void thirdQuickTapUnlocks() {
        ShiftKey s = new ShiftKey();
        s.tap(0);
        s.tap(200);
        assertEquals(OFF, s.tap(400));
    }

    @Test
    public void aLetterUsesUpShiftButNotCapsLock() {
        ShiftKey s = new ShiftKey();
        s.tap(0);
        s.typed();
        assertEquals(OFF, s.state());
        s.tap(10_000);
        s.tap(10_200);
        s.typed();
        s.edited();
        assertEquals(LOCK, s.auto(false));
    }

    @Test
    public void tapsSeparatedByTypingDoNotLock() {
        ShiftKey s = new ShiftKey();
        s.tap(0);
        s.typed();
        assertEquals(ON, s.tap(150));
    }

    @Test
    public void autoCapDecidesAgainAfterAnEdit() {
        ShiftKey s = new ShiftKey();
        s.auto(true);
        s.tap(0); // user turned it off for this sentence start
        assertEquals(OFF, s.auto(true));
        s.typed();
        s.edited();
        assertEquals(OFF, s.auto(false)); // mid-word
        s.edited();
        assertEquals(ON, s.auto(true)); // after ". "
    }

    @Test
    public void resetForANewField() {
        ShiftKey s = new ShiftKey();
        s.tap(0);
        s.tap(100);
        s.reset();
        assertEquals(OFF, s.state());
        assertEquals(ON, s.auto(true));
    }
}
