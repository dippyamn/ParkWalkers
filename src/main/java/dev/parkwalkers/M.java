package dev.parkwalkers;

/** Tiny math helpers (the Fabric version leaned on Minecraft's Mth). */
final class M {
    private M() {}

    static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : Math.min(v, hi);
    }

    /** Wrap an angle in degrees into [-180, 180). */
    static float wrapDegrees(float v) {
        float f = v % 360f;
        if (f >= 180f) f -= 360f;
        if (f < -180f) f += 360f;
        return f;
    }
}
