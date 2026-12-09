package com.garrietta.crescent.core;

/**
 * The shift key: off, on for one letter, or locked (caps lock).
 *
 * - A tap toggles it; two taps in quick succession lock it, whatever state the first tap
 *   started from — including shift already on from auto-capitalisation at the start of a
 *   sentence, where the first tap turns it off and the second must lock it, not turn it back on.
 * - Auto-capitalisation only moves it while the user hasn't touched it: after a tap, the user's
 *   choice stands until something is typed. (Selection updates from the app can arrive between
 *   two taps; they must not undo the first one.)
 * - A one-letter "on" is used up by the next letter; a lock stays until shift is tapped again.
 *
 * Plain Java so it can be tested without Android.
 */
public final class ShiftKey {
    public enum State { OFF, ON, LOCK }

    /** Two taps whose finger-down times are at most this far apart lock caps. */
    public static final long DOUBLE_TAP_MS = 450;
    private static final long NEVER = Long.MIN_VALUE / 4;

    private State state = State.OFF;
    /** The user set the current state with a tap; auto-capitalisation leaves it alone. */
    private boolean manual;
    /** Finger-down time of a tap that a second tap may turn into a lock. */
    private long lastTap = NEVER;

    public State state() {
        return state;
    }

    /** New field: off, nothing remembered. */
    public void reset() {
        state = State.OFF;
        manual = false;
        lastTap = NEVER;
    }

    /** A tap on shift; time is when the finger went down (ms, any monotonic clock). */
    public State tap(long time) {
        if (state == State.LOCK) {
            state = State.OFF;
            lastTap = NEVER; // unlocking doesn't start a double tap
        } else if (time >= lastTap && time - lastTap <= DOUBLE_TAP_MS) {
            state = State.LOCK;
            lastTap = NEVER; // a third quick tap unlocks rather than locking again
        } else {
            state = state == State.OFF ? State.ON : State.OFF;
            lastTap = time;
        }
        manual = true;
        return state;
    }

    /** Auto-capitalisation's wish (on at the start of a sentence). Ignored while locked or after a tap. */
    public State auto(boolean want) {
        if (state != State.LOCK && !manual) state = want ? State.ON : State.OFF;
        return state;
    }

    /** A letter (or other character) was typed: a one-letter shift is used up. */
    public void typed() {
        if (state == State.ON) state = State.OFF;
        manual = false;
        lastTap = NEVER;
    }

    /** Some other edit happened (space, enter, delete, a suggestion): auto-capitalisation decides again. */
    public void edited() {
        manual = false;
        lastTap = NEVER;
    }
}
