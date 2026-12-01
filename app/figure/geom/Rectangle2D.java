// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

/** Subset of {@code java.awt.geom.Rectangle2D}; outline order matches AWT's rectangle iterator. */
public abstract class Rectangle2D implements Shape {
    public abstract double getX();

    public abstract double getY();

    public abstract double getWidth();

    public abstract double getHeight();

    public double getMinX() { return getX(); }

    public double getMinY() { return getY(); }

    public double getMaxX() { return getX() + getWidth(); }

    public double getMaxY() { return getY() + getHeight(); }

    public double getCenterX() { return getX() + getWidth() / 2; }

    public double getCenterY() { return getY() + getHeight() / 2; }

    public boolean isEmpty() { return getWidth() <= 0 || getHeight() <= 0; }

    @Override public Rectangle2D getBounds2D() { return new Double(getX(), getY(), getWidth(), getHeight()); }

    @Override public boolean contains(double px, double py) {
        double x = getX(), y = getY();
        return px >= x && py >= y && px < x + getWidth() && py < y + getHeight();
    }

    @Override public boolean contains(Point2D p) { return contains(p.getX(), p.getY()); }

    @Override public void emit(PathSink sink) {
        double x = getX(), y = getY(), w = getWidth(), h = getHeight();
        if (w < 0 || h < 0) return;
        sink.moveTo(x, y);
        sink.lineTo(x + w, y);
        sink.lineTo(x + w, y + h);
        sink.lineTo(x, y + h);
        sink.lineTo(x, y);
        sink.close();
    }

    /** Smallest rectangle containing both; NaN-free inputs expected. */
    public static Rectangle2D union(Rectangle2D a, Rectangle2D b) {
        if (a == null) return b;
        if (b == null) return a;
        double x0 = Math.min(a.getMinX(), b.getMinX()), y0 = Math.min(a.getMinY(), b.getMinY());
        double x1 = Math.max(a.getMaxX(), b.getMaxX()), y1 = Math.max(a.getMaxY(), b.getMaxY());
        return new Double(x0, y0, x1 - x0, y1 - y0);
    }

    public static class Double extends Rectangle2D {
        public double x, y, width, height;

        public Double() {}

        public Double(double x, double y, double w, double h) {
            this.x = x;
            this.y = y;
            this.width = w;
            this.height = h;
        }

        @Override public double getX() { return x; }

        @Override public double getY() { return y; }

        @Override public double getWidth() { return width; }

        @Override public double getHeight() { return height; }

        @Override public String toString() {
            return "Rectangle2D[x=" + x + ",y=" + y + ",w=" + width + ",h=" + height + "]";
        }
    }
}
