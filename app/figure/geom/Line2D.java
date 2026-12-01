// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

/** Subset of {@code java.awt.geom.Line2D}. Lines enclose no area, so contains() is always false. */
public abstract class Line2D implements Shape {
    public static class Double extends Line2D {
        public double x1, y1, x2, y2;

        public Double(double x1, double y1, double x2, double y2) {
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
        }

        @Override public void emit(PathSink sink) {
            sink.moveTo(x1, y1);
            sink.lineTo(x2, y2);
        }

        @Override public Rectangle2D getBounds2D() {
            return new Rectangle2D.Double(Math.min(x1, x2), Math.min(y1, y2), Math.abs(x2 - x1), Math.abs(y2 - y1));
        }
    }

    @Override public boolean contains(Point2D p) { return false; }

    @Override public boolean contains(double x, double y) { return false; }
}
