// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

/** Subset of {@code java.awt.geom.Ellipse2D}; four cubic quarters like AWT's ellipse iterator. */
public abstract class Ellipse2D implements Shape {
    /** AWT's control-point factor for a quarter ellipse. */
    static final double KAPPA = 0.5522847498307933;

    public static class Double extends Ellipse2D {
        public double x, y, width, height;

        public Double(double x, double y, double w, double h) {
            this.x = x;
            this.y = y;
            this.width = w;
            this.height = h;
        }

        @Override public void emit(PathSink sink) {
            if (width < 0 || height < 0) return;
            double rx = width / 2, ry = height / 2, cx = x + rx, cy = y + ry;
            double kx = rx * KAPPA, ky = ry * KAPPA;
            sink.moveTo(cx + rx, cy);
            sink.cubicTo(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry);
            sink.cubicTo(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy);
            sink.cubicTo(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry);
            sink.cubicTo(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy);
            sink.close();
        }

        @Override public Rectangle2D getBounds2D() { return new Rectangle2D.Double(x, y, width, height); }

        @Override public boolean contains(double px, double py) {
            if (width <= 0 || height <= 0) return false;
            double nx = (px - x) / width - 0.5, ny = (py - y) / height - 0.5;
            return nx * nx + ny * ny < 0.25;
        }

        @Override public boolean contains(Point2D p) { return contains(p.getX(), p.getY()); }
    }
}
