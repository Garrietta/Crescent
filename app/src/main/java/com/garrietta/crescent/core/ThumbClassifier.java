package com.garrietta.crescent.core;

/**
 * Guesses which thumb made a tap. Evidence, combined as log-odds:
 * <ol>
 *   <li>where the tap landed (and which half owns the key in split mode);</li>
 *   <li>the angle of the finger's contact ellipse, compared with what each
 *       thumb produced during setup (thumbs come in from opposite sides);</li>
 *   <li>timing: a tap far from the previous one, very soon after it, was almost
 *       certainly made by the other thumb.</li>
 * </ol>
 */
public final class ThumbClassifier {
    public double orientLeft = Double.NaN, orientRight = Double.NaN;

    private double lastT = Double.NaN, lastX, lastY;
    private boolean lastRight;

    public void setOrientations(double left, double right) {
        orientLeft = left;
        orientRight = right;
    }

    /**
     * @param x,y         tap position (mm)
     * @param tMs         event time (ms)
     * @param orientation MotionEvent orientation (radians) or NaN
     * @param midX        x of the boundary between the thumbs' territories (mm)
     * @param width       keyboard width (mm)
     * @param ownerPrior  -1 = unknown, 0 = key belongs to left half, 1 = right half
     * @return probability that the right thumb made the tap
     */
    public double classify(double x, double y, double tMs, double orientation,
                           double midX, double width, int ownerPrior) {
        double lo = Geo.clamp((x - midX) / Math.max(5, 0.12 * width), -4, 4);
        if (ownerPrior == 0) lo -= 3;
        else if (ownerPrior == 1) lo += 3;

        if (!Double.isNaN(orientation) && orientation != 0
                && !Double.isNaN(orientLeft) && !Double.isNaN(orientRight)) {
            double spread = orientRight - orientLeft;
            if (Math.abs(spread) > 0.15) {
                double z = (orientation - 0.5 * (orientLeft + orientRight)) / (0.5 * spread);
                lo += Geo.clamp(2.0 * z, -3, 3);
            }
        }

        if (!Double.isNaN(lastT)) {
            double dt = tMs - lastT;
            double d = Geo.hypot(x - lastX, y - lastY);
            if (dt >= 0 && dt < 140 && d > 22) lo += lastRight ? -2.5 : 2.5;      // too fast for one thumb
            else if (dt >= 0 && dt < 400 && d < 10) lo += lastRight ? 1.0 : -1.0; // same thumb repeating
        }
        double pr = Geo.sigmoid(lo);
        lastT = tMs;
        lastX = x;
        lastY = y;
        lastRight = pr >= 0.5;
        return pr;
    }

    public void reset() {
        lastT = Double.NaN;
    }
}
