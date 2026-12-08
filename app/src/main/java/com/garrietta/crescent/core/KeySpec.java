package com.garrietta.crescent.core;

/**
 * One key position ("slot") in a layout template, before ergonomic placement.
 * The label that appears on a slot depends on the page (letters, symbols...),
 * the geometry only depends on the slot.
 */
public final class KeySpec {
    /** Stable slot id such as "r0c3" (row 0, 4th key) - shared by every page. */
    public final String slot;
    /** 0 = left-thumb half, 1 = right-thumb half. In SPLIT mode each half is its own grid. */
    public final int cluster;
    /** 0 = top row. */
    public final int row;
    /** Centre x of the key inside its grid, in key units. */
    public final double gx;
    /** Width in key units. */
    public final double w;
    /** How often this key is pressed relative to the average key (mean about 1). */
    public double freq;
    /** Probability the right thumb presses this key (0..1). Learned over time. */
    public double pRight;

    public KeySpec(String slot, int cluster, int row, double gx, double w, double freq, double pRight) {
        this.slot = slot;
        this.cluster = cluster;
        this.row = row;
        this.gx = gx;
        this.w = w;
        this.freq = freq;
        this.pRight = pRight;
    }

    public KeySpec copy() {
        return new KeySpec(slot, cluster, row, gx, w, freq, pRight);
    }
}
