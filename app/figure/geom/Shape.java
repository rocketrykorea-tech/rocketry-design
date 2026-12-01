// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.geom;

/**
 * Minimal stand-in for {@code java.awt.Shape} so the desktop OpenRocket figure code
 * (swing/gui/rocketfigure) compiles unchanged for Android, where java.awt is absent.
 * Coordinates are model metres; the view decides the projection.
 */
public interface Shape {
    /** Replays the outline as path commands (curves as cubic Béziers, like AWT's path iterator). */
    void emit(PathSink sink);

    Rectangle2D getBounds2D();

    /** Non-zero winding test on the flattened outline (AWT's default rule). */
    default boolean contains(Point2D p) {
        return Flatten.contains(this, p.getX(), p.getY());
    }

    default boolean contains(double x, double y) {
        return Flatten.contains(this, x, y);
    }
}
