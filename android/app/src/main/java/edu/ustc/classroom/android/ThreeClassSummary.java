package edu.ustc.classroom.android;

/** A clip-level estimate counts temporary tracks, independently of student feedback. */
record ThreeClassSummary(int engaged, int confused, int bored, int unknown,
                         int total, int classified, Double coverage) {
    static ThreeClassSummary read(Object engaged, Object confused, Object bored, Object unknown,
                                  Object total, Object classified, Object coverage) {
        int e = count(engaged), c = count(confused), b = count(bored), u = count(unknown);
        int t = count(total), v = count(classified);
        if (e < 0 || c < 0 || b < 0 || u < 0 || t < 0 || v < 0
                || e + c + b != v || v + u != t) { return null; }
        if (t == 0) {
            if (coverage != null) { return null; }
            return new ThreeClassSummary(e, c, b, u, t, v, null);
        }
        if (!(coverage instanceof Number number)) { return null; }
        double rate = number.doubleValue();
        if (!Double.isFinite(rate) || Math.abs(rate - (double) v / t) > 1e-6) { return null; }
        return new ThreeClassSummary(e, c, b, u, t, v, rate);
    }

    private static int count(Object value) {
        if (!(value instanceof Number number)) { return -1; }
        double count = number.doubleValue();
        return Double.isFinite(count) && count >= 0 && count <= 360 && count == Math.rint(count)
                ? (int) count : -1;
    }
}
