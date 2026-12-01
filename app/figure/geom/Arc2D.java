// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

/**
 * Subset of {@code java.awt.geom.Arc2D}. Angles in degrees, 0° at 3 o'clock, positive extent
 * runs toward −y like AWT (point = centre + (rx·cosθ, −ry·sinθ)). AWT's angle normalisation for
 * non-square frames is not reproduced; the figure code only uses its 0°/±180° end points there.
 */
public abstract class Arc2D implements Shape {
    public static final int OPEN = 0, CHORD = 1, PIE = 2;

    public static class Double extends Arc2D {
        public double x, y, width, height, start, extent;
        private final int type;

        public Double(double x, double y, double w, double h, double start, double extent, int type) {
            if (type < OPEN || type > PIE) throw new IllegalArgumentException("invalid type for Arc: " + type);
            this.x = x;
            this.y = y;
            this.width = w;
            this.height = h;
            this.start = start;
            this.extent = extent;
            this.type = type;
        }

        public int getArcType() { return type; }

        @Override public void emit(PathSink sink) {
            if (width < 0 || height < 0) return;
            double rx = width / 2, ry = height / 2, cx = x + rx, cy = y + ry;
            double sweep = Math.max(-360, Math.min(360, extent));
            double a = Math.toRadians(start);
            int segments = Math.max(1, (int) Math.ceil(Math.abs(sweep) / 90 - 1e-9));
            double step = Math.toRadians(sweep) / segments;
            double k = 4.0 / 3.0 * Math.tan(step / 4);
            if (type == PIE) {
                sink.moveTo(cx, cy);
                sink.lineTo(cx + rx * Math.cos(a), cy - ry * Math.sin(a));
            } else {
                sink.moveTo(cx + rx * Math.cos(a), cy - ry * Math.sin(a));
            }
            for (int i = 0; i < segments; i++) {
                double b = a + step;
                double ca = Math.cos(a), sa = Math.sin(a), cb = Math.cos(b), sb = Math.sin(b);
                sink.cubicTo(cx + rx * (ca - k * sa), cy - ry * (sa + k * ca),
                        cx + rx * (cb + k * sb), cy - ry * (sb - k * cb),
                        cx + rx * cb, cy - ry * sb);
                a = b;
            }
            if (type != OPEN) sink.close();
        }

        /** Frame bounds (AWT returns the tight arc bounds; the figure code never asks for them). */
        @Override public Rectangle2D getBounds2D() { return new Rectangle2D.Double(x, y, width, height); }
    }
}
