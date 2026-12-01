// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

/** Subset of {@code java.awt.geom.AffineTransform}: [m00 m01 m02; m10 m11 m12]. */
public final class AffineTransform {
    private final double m00, m10, m01, m11, m02, m12;

    public AffineTransform(double m00, double m10, double m01, double m11, double m02, double m12) {
        this.m00 = m00;
        this.m10 = m10;
        this.m01 = m01;
        this.m11 = m11;
        this.m02 = m02;
        this.m12 = m12;
    }

    /** Rotation by {@code theta} radians about (x, y), as in AWT. */
    public static AffineTransform getRotateInstance(double theta, double x, double y) {
        double c = Math.cos(theta), s = Math.sin(theta);
        return new AffineTransform(c, s, -s, c, x - c * x + s * y, y - s * x - c * y);
    }

    public Shape createTransformedShape(Shape shape) {
        var path = new Path2D.Double();
        shape.emit(new PathSink() {
            @Override public void moveTo(double x, double y) { path.moveTo(tx(x, y), ty(x, y)); }

            @Override public void lineTo(double x, double y) { path.lineTo(tx(x, y), ty(x, y)); }

            @Override public void cubicTo(double x1, double y1, double x2, double y2, double x3, double y3) {
                path.curveTo(tx(x1, y1), ty(x1, y1), tx(x2, y2), ty(x2, y2), tx(x3, y3), ty(x3, y3));
            }

            @Override public void close() { path.closePath(); }
        });
        return path;
    }

    private double tx(double x, double y) { return m00 * x + m01 * y + m02; }

    private double ty(double x, double y) { return m10 * x + m11 * y + m12; }
}
