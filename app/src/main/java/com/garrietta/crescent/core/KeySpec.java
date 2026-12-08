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
    /**
     * Height in rows. A key taller than one row (the split keyboard's thumb space key)
     * belongs to {@link #row} and reaches up into the row above it, so its centre sits
     * (h - 1) / 2 rows higher than the rest of its row.
     */
    public final double h;

    public KeySpec(String slot, int cluster, int row, double gx, double w, double freq, double pRight) {
        this(slot, cluster, row, gx, w, freq, pRight, 1.0);
    }

    public KeySpec(String slot, int cluster, int row, double gx, double w, double freq, double pRight, double h) {
        this.slot = slot;
        this.cluster = cluster;
        this.row = row;
        this.gx = gx;
        this.w = w;
        this.freq = freq;
        this.pRight = pRight;
        this.h = h;
    }

    /** Vertical grid position of the key's centre, in rows (0 = top row). */
    public double gy() {
        return row - (h - 1) / 2;
    }

    public KeySpec copy() {
        return new KeySpec(slot, cluster, row, gx, w, freq, pRight, h);
    }
}
