// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

/** Receiver of path commands; Android's {@code android.graphics.Path} is adapted to this. */
public interface PathSink {
    void moveTo(double x, double y);

    void lineTo(double x, double y);

    void cubicTo(double x1, double y1, double x2, double y2, double x3, double y3);

    void close();
}
