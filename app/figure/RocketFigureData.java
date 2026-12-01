// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.figure;

import info.openrocket.core.aerodynamics.BarrowmanCalculator;
import info.openrocket.core.aerodynamics.FlightConditions;
import info.openrocket.core.logging.WarningSet;
import info.openrocket.core.masscalc.MassCalculator;
import info.openrocket.core.motor.MotorConfiguration;
import info.openrocket.core.rocketcomponent.AxialStage;
import info.openrocket.core.rocketcomponent.BodyComponent;
import info.openrocket.core.rocketcomponent.FinSet;
import info.openrocket.core.rocketcomponent.FlightConfiguration;
import info.openrocket.core.rocketcomponent.InstanceContext;
import info.openrocket.core.rocketcomponent.InternalComponent;
import info.openrocket.core.rocketcomponent.LaunchLug;
import info.openrocket.core.rocketcomponent.MassObject;
import info.openrocket.core.rocketcomponent.ParallelStage;
import info.openrocket.core.rocketcomponent.PodSet;
import info.openrocket.core.rocketcomponent.RailButton;
import info.openrocket.core.rocketcomponent.RecoveryDevice;
import info.openrocket.core.rocketcomponent.Rocket;
import info.openrocket.core.rocketcomponent.RocketComponent;
import info.openrocket.core.rocketcomponent.SymmetricComponent;
import info.openrocket.core.rocketcomponent.TubeFinSet;
import info.openrocket.core.startup.Application;
import info.openrocket.core.unit.CaliberUnit;
import info.openrocket.core.unit.PercentageOfLengthUnit;
import info.openrocket.core.util.Coordinate;
import info.openrocket.core.util.LineStyle;
import info.openrocket.core.util.MathUtil;
import info.openrocket.core.util.ORColor;
import info.openrocket.core.util.Transformation;
import rocketry.figure.shapes.RocketComponentShapes;
import rocketry.geom.Ellipse2D;
import rocketry.geom.Rectangle2D;
import rocketry.geom.Shape;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Everything the design view draws and prints, computed off the UI thread from one flight
 * configuration. Shapes come from the desktop figure classes (ported by Port-Figure.ps1); the
 * numbers follow the desktop RocketPanel.updateExtras() so they match OpenRocket's design tab.
 */
public final class RocketFigureData {
    public enum View { SIDE, BACK }

    /** Component groups with their own default colour on the desktop (SwingPreferences.DEFAULT_COLORS). */
    public enum Ink {
        BODY, TUBE_FIN, FIN, LUG, INTERNAL, MASS, RECOVERY, POD, BOOSTER, OTHER;

        static Ink of(RocketComponent c) {
            if (c instanceof TubeFinSet) return TUBE_FIN;
            if (c instanceof FinSet) return FIN;
            if (c instanceof LaunchLug || c instanceof RailButton) return LUG;
            if (c instanceof RecoveryDevice) return RECOVERY;
            if (c instanceof MassObject) return MASS;
            if (c instanceof InternalComponent) return INTERNAL;
            if (c instanceof PodSet) return POD;
            if (c instanceof ParallelStage) return BOOSTER;
            return c instanceof BodyComponent ? BODY : OTHER;
        }
    }

    /**
     * One outline of component {@code componentId}. {@code defaultColor} means the colour of {@code ink};
     * {@code dashes} are in screen pixels at 1x. {@code hitOnly} outlines are the desktop's invisible
     * selection areas: not drawn, but used to pick the component under a tap.
     */
    public record Outline(Shape shape, int argb, boolean defaultColor, float[] dashes, String componentId,
                          String component, boolean hitOnly, Ink ink) {}

    /** Outlines in draw order, motor silhouettes, and model-space bounds (metres) for one view. */
    public record Picture(List<Outline> outlines, List<Shape> motors, Rectangle2D bounds) {}

    /**
     * Design summary. Positions are metres from the nose tip; NaN when not computable
     * (e.g. no mass for CG, zero-length rocket).
     */
    public record Summary(String name, double lengthMeters, double maxDiameterMeters,
                          double massWithMotorsKg, double massWithoutMotorsKg,
                          double cgX, double cgY, double cpX, double cpY,
                          double stabilityCalibers, double stabilityPercent, double mach,
                          List<String> warnings, String motors) {
        public boolean hasStability() { return Double.isFinite(stabilityCalibers); }
    }

    /**
     * Motor name with its delay as printed on the motor. The bundled data leaves out the "T" of
     * Estes' 13 mm motors (A3-4T).
     */
    public static String motorName(info.openrocket.core.motor.Motor motor, double delay) {
        return motor.getDesignation(delay) + (mini(motor) ? "T" : "");
    }

    public static boolean mini(info.openrocket.core.motor.Motor motor) {
        return motor instanceof info.openrocket.core.motor.ThrustCurveMotor t && Math.abs(motor.getDiameter() - 0.013) < 0.0005
                && t.getManufacturer().getSimpleName().equals("Estes") && !motor.getDesignation().endsWith("T");
    }

    public final Picture side, back;
    public final Summary summary;

    private RocketFigureData(Picture side, Picture back, Summary summary) {
        this.side = side;
        this.back = back;
        this.summary = summary;
    }

    public Picture picture(View view) { return view == View.SIDE ? side : back; }

    /** Side view at axial rotation 0 (desktop default) plus back view and summary. */
    public static RocketFigureData of(Rocket rocket) {
        return of(rocket.getSelectedConfiguration(), 0.0);
    }

    public static RocketFigureData of(FlightConfiguration config, double rotation) {
        Transformation axialRotation = Transformation.rotate_x(rotation);
        return new RocketFigureData(picture(config, View.SIDE, axialRotation),
                picture(config, View.BACK, axialRotation), summary(config, rotation));
    }

    // ---- RocketFigure.updateShapes / addShapesFromInstanceEntries / addThisShape

    private static Picture picture(FlightConfiguration config, View view, Transformation figureRotation) {
        var shapes = new ArrayList<RocketComponentShapes>();
        add(shapes, config.getActiveInstances().entrySet(), view, figureRotation);
        add(shapes, config.getExtraRenderInstances().entrySet(), view, figureRotation);
        // Desktop draws from a PriorityQueue: highest displayOrder first.
        Comparator<RocketComponentShapes> order = view == View.SIDE
                ? Comparator.comparingInt(s -> -s.component.getDisplayOrder_side())
                : Comparator.comparingInt(s -> -s.component.getDisplayOrder_back());
        shapes.sort(order);

        var outlines = new ArrayList<Outline>(shapes.size());
        for (var rcs : shapes) {
            RocketComponent c = rcs.getComponent();
            if (!c.isVisible() || rcs.shape == null) continue;
            ORColor color = rcs.color;
            boolean hitOnly = color == ORColor.INVISIBLE; // desktop selection-only helper shapes
            LineStyle style = rcs.lineStyle;
            if (style == null) style = Application.getPreferences().getDefaultLineStyle(c.getClass());
            int argb = color == null || hitOnly ? 0
                    : (color.getAlpha() << 24) | (color.getRed() << 16) | (color.getGreen() << 8) | color.getBlue();
            outlines.add(new Outline(rcs.shape, argb, color == null, style.getDashes(), c.getID().toString(), c.getName(), hitOnly,
                    Ink.of(c)));
        }
        return new Picture(List.copyOf(outlines), motors(config, view, figureRotation), bounds(config, view));
    }

    /**
     * Component under a point in model coordinates (metres), like the desktop
     * RocketFigure.getComponentsByPoint: every outline containing the point is a candidate; the
     * smallest one wins so inner parts can be picked through the body tube. Null if none.
     */
    public String componentAt(View view, double x, double y) {
        String best = null;
        double bestArea = Double.POSITIVE_INFINITY;
        for (var outline : picture(view).outlines()) {
            if (!outline.shape().contains(x, y)) continue;
            var b = outline.shape().getBounds2D();
            double area = b.getWidth() * b.getHeight();
            if (area < bestArea) {
                bestArea = area;
                best = outline.componentId();
            }
        }
        return best;
    }

    private static void add(List<RocketComponentShapes> out,
                            java.util.Set<Map.Entry<RocketComponent, ArrayList<InstanceContext>>> entries,
                            View view, Transformation figureRotation) {
        boolean showMarkers = Application.getPreferences().isShowMarkers();
        for (var entry : entries) {
            RocketComponent comp = entry.getKey();
            // Desktop shows pod-set/booster markers only for the selection when markers are on;
            // this view has no selection yet, so they are hidden in that case.
            if (showMarkers && (comp instanceof PodSet || comp instanceof ParallelStage)) continue;
            if (comp instanceof Rocket || (comp instanceof AxialStage && !(comp instanceof ParallelStage))) continue;
            for (InstanceContext context : entry.getValue()) {
                Transformation transform = figureRotation.applyTransformation(context.transform);
                RocketComponentShapes[] shapes = view == View.SIDE
                        ? ShapeRegistry.side(comp, transform) : ShapeRegistry.back(comp, transform);
                if (shapes != null) out.addAll(List.of(shapes));
            }
        }
    }

    // ---- RocketFigure.drawMotors

    private static List<Shape> motors(FlightConfiguration config, View view, Transformation figureRotation) {
        var result = new ArrayList<Shape>();
        for (MotorConfiguration instance : config.getActiveMotors()) {
            var mount = instance.getMount();
            if (!((RocketComponent) mount).isVisible()) continue;
            var motor = instance.getMotor();
            double length = motor.getLength(), radius = motor.getDiameter() / 2;
            Coordinate position = mount.getMotorPosition(config.getId());
            for (Coordinate mountLocation : mount.getComponentLocations()) {
                Coordinate at = figureRotation.transform(mountLocation.add(position));
                result.add(view == View.SIDE
                        ? new Rectangle2D.Double(at.x, at.y - radius, length, 2 * radius)
                        : new Ellipse2D.Double(at.z - radius, at.y - radius, 2 * radius, 2 * radius));
            }
        }
        return List.copyOf(result);
    }

    // ---- RocketFigure.updateSubjectDimensions

    private static Rectangle2D bounds(FlightConfiguration config, View view) {
        var box = config.getBoundingBox();
        double maxR = Math.max(Math.hypot(box.min.y, box.min.z), Math.hypot(box.max.y, box.max.z));
        return view == View.SIDE
                ? new Rectangle2D.Double(box.min.x, -maxR, box.span().x, 2 * maxR)
                : new Rectangle2D.Double(-maxR, -maxR, 2 * maxR, 2 * maxR);
    }

    // ---- RocketPanel.updateExtras (no CP overrides: worst direction, default Mach, AOA 0, roll 0)

    private static Summary summary(FlightConfiguration config, double rotation) {
        var conditions = new FlightConditions(config);
        double mach = Application.getPreferences().getDefaultMach();
        conditions.setMach(mach);
        conditions.setAOA(0);
        conditions.setRollRate(0);
        var warnings = new WarningSet();
        Coordinate cp = new BarrowmanCalculator().getWorstCP(config, conditions, warnings);
        double cpx = Double.NaN, cpy = Double.NaN, cgx = Double.NaN, cgy = Double.NaN;
        if (cp.weight > MathUtil.EPSILON) {
            cpx = cp.x;
            cpy = cp.y * Math.cos(rotation) + cp.z * Math.sin(rotation);
        }
        Coordinate cg = MassCalculator.calculateLaunch(config).getCM();
        if (cg.weight > MassCalculator.MIN_MASS) {
            cgx = cg.x;
            cgy = cg.y * Math.cos(rotation) + cg.z * Math.sin(rotation);
        }
        double length = config.getLength();
        double diameter = Double.NaN;
        for (RocketComponent c : config.getCoreComponents()) {
            if (c instanceof SymmetricComponent s) {
                diameter = MathUtil.max(diameter, s.getForeRadius() * 2, s.getAftRadius() * 2);
            }
        }
        double massWithout = MassCalculator.calculateStructure(config).getMass();
        // RocketInfo: stability = cp - cg, shown in calibers and % of aerodynamic length.
        double margin = cpx - cgx;
        double calibers = Double.NaN, percent = Double.NaN;
        if (length > 0 && Double.isFinite(margin)) {
            calibers = new CaliberUnit(config).toUnit(margin);
            percent = new PercentageOfLengthUnit(config).toUnit(margin);
        }
        var warningText = new ArrayList<String>();
        for (var warning : warnings) warningText.add(warning.toString());
        var motorNames = new StringBuilder();
        for (MotorConfiguration m : config.getActiveMotors()) {
            if (motorNames.length() > 0) motorNames.append(", ");
            motorNames.append(motorName(m.getMotor(), m.getEjectionDelay()));
        }
        if (length <= 0) {
            cgx = cgy = cpx = cpy = Double.NaN;
        }
        return new Summary(config.getRocket().getName(), length, diameter, cg.weight, massWithout,
                cgx, cgy, cpx, cpy, calibers, percent, mach, List.copyOf(warningText), motorNames.toString());
    }
}
