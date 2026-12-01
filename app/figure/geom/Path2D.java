// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

import java.util.Arrays;

/** Subset of {@code java.awt.geom.Path2D}: move/line/cubic/close, append. */
public class Path2D implements Shape {
    static final byte MOVE = 0, LINE = 1, CUBIC = 2, CLOSE = 3;
    private byte[] types = new byte[16];
    private double[] coords = new double[48];
    private int typeCount, coordCount;

    Path2D() {}

    private void add(byte type, double... values) {
        if (typeCount == types.length) types = Arrays.copyOf(types, typeCount * 2);
        if (coordCount + values.length > coords.length) {
            coords = Arrays.copyOf(coords, Math.max(coords.length * 2, coordCount + values.length));
        }
        types[typeCount++] = type;
        System.arraycopy(values, 0, coords, coordCount, values.length);
        coordCount += values.length;
    }

    public final void moveTo(double x, double y) {
        // Like AWT: consecutive moveTo replaces the previous one.
        if (typeCount > 0 && types[typeCount - 1] == MOVE) {
            coords[coordCount - 2] = x;
            coords[coordCount - 1] = y;
        } else {
            add(MOVE, x, y);
        }
    }

    public final void lineTo(double x, double y) {
        if (typeCount == 0) throw new IllegalStateException("missing initial moveto in path definition");
        add(LINE, x, y);
    }

    public final void curveTo(double x1, double y1, double x2, double y2, double x3, double y3) {
        if (typeCount == 0) throw new IllegalStateException("missing initial moveto in path definition");
        add(CUBIC, x1, y1, x2, y2, x3, y3);
    }

    public final void closePath() {
        if (typeCount == 0 || types[typeCount - 1] != CLOSE) add(CLOSE);
    }

    /** Appends another shape's outline; with {@code connect} its first moveTo becomes a lineTo. */
    public final void append(Shape shape, boolean connect) {
        shape.emit(new PathSink() {
            boolean first = true;

            @Override public void moveTo(double x, double y) {
                if (first && connect && typeCount > 0 && types[typeCount - 1] != CLOSE) lineTo(x, y);
                else Path2D.this.moveTo(x, y);
                first = false;
            }

            @Override public void lineTo(double x, double y) { first = false; Path2D.this.lineTo(x, y); }

            @Override public void cubicTo(double x1, double y1, double x2, double y2, double x3, double y3) {
                first = false;
                curveTo(x1, y1, x2, y2, x3, y3);
            }

            @Override public void close() { closePath(); }
        });
    }

    @Override public void emit(PathSink sink) {
        int c = 0;
        for (int i = 0; i < typeCount; i++) {
            switch (types[i]) {
                case MOVE -> { sink.moveTo(coords[c], coords[c + 1]); c += 2; }
                case LINE -> { sink.lineTo(coords[c], coords[c + 1]); c += 2; }
                case CUBIC -> {
                    sink.cubicTo(coords[c], coords[c + 1], coords[c + 2], coords[c + 3], coords[c + 4], coords[c + 5]);
                    c += 6;
                }
                default -> sink.close();
            }
        }
    }

    /** Bounds of all points including control points (Java 17 AWT behaviour). */
    @Override public Rectangle2D getBounds2D() {
        if (coordCount == 0) return new Rectangle2D.Double();
        double x0 = coords[0], y0 = coords[1], x1 = x0, y1 = y0;
        for (int i = 2; i < coordCount; i += 2) {
            x0 = Math.min(x0, coords[i]);
            x1 = Math.max(x1, coords[i]);
            y0 = Math.min(y0, coords[i + 1]);
            y1 = Math.max(y1, coords[i + 1]);
        }
        return new Rectangle2D.Double(x0, y0, x1 - x0, y1 - y0);
    }

    public static class Double extends Path2D {
        public Double() {}

        public Double(Shape shape) { append(shape, false); }
    }

    public static class Float extends Path2D {
        public Float() {}

        public Float(Shape shape) { append(shape, false); }
    }
}
