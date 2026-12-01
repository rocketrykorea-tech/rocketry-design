// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

/**
 * The outline of a freeform fin set, in mm: x runs back from the front of the fin's root, y away
 * from the body. The first point is always (0, 0) and the last one is on the body.
 * {@code flat}: the body under the fin is a tube, so its surface is y = 0.
 */
public record FinShape(String id, double[][] points, boolean flat) {
    /** Why an outline cannot be used ("cross", "order", "small"), or null. "cross" is OpenRocket's own rule. */
    public static String problem(double[][] p) {
        if (p.length < 3) return "small";
        double area = 0;
        for (int i = 0; i < p.length; i++) {
            double[] a = p[i], b = p[(i + 1) % p.length];
            if (!Double.isFinite(a[0]) || !Double.isFinite(a[1]) || Math.abs(a[0]) > 2000 || Math.abs(a[1]) > 2000) return "small";
            if (Math.hypot(a[0] - b[0], a[1] - b[1]) < 0.1) return "small";
            area += (a[0] * b[1] - b[0] * a[1]) / 2;
        }
        if (p[p.length - 1][0] - p[0][0] < 1) return "order";
        for (int i = 0; i < p.length - 1; i++) {
            for (int k = i + 2; k < p.length - 1; k++) if (meet(p[i], p[i + 1], p[k], p[k + 1])) return "cross";
        }
        return Math.abs(area) < 1 ? "small" : null;
    }

    private static double side(double[] a, double[] b, double[] c) {
        double s = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
        return Math.abs(s) < 1e-9 ? 0 : s;
    }

    private static boolean within(double[] a, double[] b, double[] c) {
        return c[0] >= Math.min(a[0], b[0]) && c[0] <= Math.max(a[0], b[0])
                && c[1] >= Math.min(a[1], b[1]) && c[1] <= Math.max(a[1], b[1]);
    }

    /** Whether two segments cross or touch. */
    private static boolean meet(double[] a, double[] b, double[] c, double[] d) {
        double s1 = side(a, b, c), s2 = side(a, b, d), s3 = side(c, d, a), s4 = side(c, d, b);
        if (s1 * s2 < 0 && s3 * s4 < 0) return true;
        return s1 == 0 && within(a, b, c) || s2 == 0 && within(a, b, d)
                || s3 == 0 && within(c, d, a) || s4 == 0 && within(c, d, b);
    }
}
