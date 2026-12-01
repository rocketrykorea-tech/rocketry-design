// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

/** Subset of {@code java.awt.geom.RoundRectangle2D}; arcWidth/arcHeight are full corner diameters. */
public abstract class RoundRectangle2D implements Shape {
    public static class Double extends RoundRectangle2D {
        public double x, y, width, height, arcwidth, archeight;

        public Double(double x, double y, double w, double h, double arcw, double arch) {
            this.x = x;
            this.y = y;
            this.width = w;
            this.height = h;
            this.arcwidth = arcw;
            this.archeight = arch;
        }

        @Override public void emit(PathSink sink) {
            if (width < 0 || height < 0) return;
            double rx = Math.min(width, Math.abs(arcwidth)) / 2, ry = Math.min(height, Math.abs(archeight)) / 2;
            double kx = rx * (1 - Ellipse2D.KAPPA), ky = ry * (1 - Ellipse2D.KAPPA);
            double x0 = x, y0 = y, x1 = x + width, y1 = y + height;
            sink.moveTo(x0, y0 + ry);
            sink.lineTo(x0, y1 - ry);
            sink.cubicTo(x0, y1 - ky, x0 + kx, y1, x0 + rx, y1);
            sink.lineTo(x1 - rx, y1);
            sink.cubicTo(x1 - kx, y1, x1, y1 - ky, x1, y1 - ry);
            sink.lineTo(x1, y0 + ry);
            sink.cubicTo(x1, y0 + ky, x1 - kx, y0, x1 - rx, y0);
            sink.lineTo(x0 + rx, y0);
            sink.cubicTo(x0 + kx, y0, x0, y0 + ky, x0, y0 + ry);
            sink.close();
        }

        @Override public Rectangle2D getBounds2D() { return new Rectangle2D.Double(x, y, width, height); }
    }
}
