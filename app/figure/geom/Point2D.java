// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

/** Subset of {@code java.awt.geom.Point2D}. */
public abstract class Point2D {
    public abstract double getX();

    public abstract double getY();

    public static class Double extends Point2D {
        public double x, y;

        public Double() {}

        public Double(double x, double y) {
            this.x = x;
            this.y = y;
        }

        @Override public double getX() { return x; }

        @Override public double getY() { return y; }

        @Override public String toString() { return "Point2D[" + x + ", " + y + "]"; }
    }
}
