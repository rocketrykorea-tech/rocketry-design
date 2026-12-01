// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Flattens outlines to polylines (hit tests and PC parity tests); curves are split into fixed steps. */
public final class Flatten {
    private static final int CURVE_STEPS = 16;

    private Flatten() {}

    /** Every sub-path as {x0,y0,x1,y1,...}; a closed sub-path ends with its start point repeated. */
    public static List<double[]> collect(Shape shape) {
        var result = new ArrayList<double[]>();
        var collector = new PathSink() {
            double[] buffer = new double[32];
            int size;
            double startX, startY, lastX, lastY;

            void point(double x, double y) {
                if (size + 2 > buffer.length) buffer = Arrays.copyOf(buffer, buffer.length * 2);
                buffer[size++] = x;
                buffer[size++] = y;
                lastX = x;
                lastY = y;
            }

            void flush() {
                if (size >= 4) result.add(Arrays.copyOf(buffer, size));
                size = 0;
            }

            @Override public void moveTo(double x, double y) {
                flush();
                startX = x;
                startY = y;
                point(x, y);
            }

            @Override public void lineTo(double x, double y) { point(x, y); }

            @Override public void cubicTo(double x1, double y1, double x2, double y2, double x3, double y3) {
                double x0 = lastX, y0 = lastY;
                for (int i = 1; i <= CURVE_STEPS; i++) {
                    double t = (double) i / CURVE_STEPS, u = 1 - t;
                    point(u * u * u * x0 + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x3,
                            u * u * u * y0 + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y3);
                }
            }

            @Override public void close() {
                if (size > 0 && (lastX != startX || lastY != startY)) point(startX, startY);
                flush();
                // A later lineTo without moveTo continues from the start point, like AWT.
                point(startX, startY);
            }
        };
        shape.emit(collector);
        collector.flush();
        return result;
    }

    /** Non-zero winding; every sub-path is treated as closed, as AWT does for contains(). */
    static boolean contains(Shape shape, double px, double py) {
        int winding = 0;
        for (double[] line : collect(shape)) {
            int n = line.length / 2;
            for (int i = 0; i < n; i++) {
                double x0 = line[2 * i], y0 = line[2 * i + 1];
                int j = (i + 1) % n;
                double x1 = line[2 * j], y1 = line[2 * j + 1];
                double cross = (x1 - x0) * (py - y0) - (px - x0) * (y1 - y0);
                if (y0 <= py) {
                    if (y1 > py && cross > 0) winding++;
                } else if (y1 <= py && cross < 0) {
                    winding--;
                }
            }
        }
        return winding != 0;
    }
}
