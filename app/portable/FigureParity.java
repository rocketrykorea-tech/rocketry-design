// SPDX-License-Identifier: GPL-3.0-or-later
import info.openrocket.core.file.GeneralRocketLoader;
import info.openrocket.core.rocketcomponent.*;
import info.openrocket.core.rocketcomponent.position.AxialMethod;
import info.openrocket.core.util.Coordinate;
import info.openrocket.core.util.Transformation;
import info.openrocket.swing.gui.rocketfigure.RocketComponentShapeProvider;
import rocketry.figure.RocketFigureData;
import rocketry.figure.ShapeRegistry;
import rocketry.geom.PathSink;

import java.awt.geom.PathIterator;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PC-only check: the ported figure shapes (rocketry.figure.shapes on rocketry.geom) must trace the
 * same outlines as the desktop classes inside the verified v11.1 JAR (java.awt.geom), for every
 * component of the reference ORK and of a rocket containing every drawable component type.
 */
public final class FigureParity {
    private static final double EPS = 1e-9;
    private static int compared, exact;

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        System.setProperty("java.util.prefs.PreferencesFactory", MemoryFactory.class.getName());
        info.openrocket.core.startup.Application.initialize(
                FigureParity.class.getResourceAsStream("/datafiles/thrustcurves/thrustcurves.ser"));
        System.out.println(run(Files.readAllBytes(Path.of(args[0]))));
    }

    static String run(byte[] referenceOrk) throws Exception {
        var loader = new GeneralRocketLoader((java.net.URL) null);
        Rocket reference = loader.load(new ByteArrayInputStream(referenceOrk), "reference.ork").getRocket();
        compare("reference ORK", reference);
        compare("all component types", everyComponent());
        var data = RocketFigureData.of(reference);
        var s = data.summary;
        // Desktop values recorded by the v11.1 app for this ORK (실행03 저장후_독립검증.json, 2026-10-27).
        check("launch CG", s.cgX(), 0.11881942492296234);
        check("launch mass", s.massWithMotorsKg(), 0.041272131454231926);
        check("structure mass", s.massWithoutMotorsKg(), 0.025972131454231925);
        check("length", s.lengthMeters(), 0.2);
        if (!(s.cpX() > s.cgX()) || !s.hasStability()) throw new IllegalStateException("Reference ORK not stable: " + s);
        return String.format(Locale.ROOT,
                "PASS figure parity: %d outlines (%d identical paths, rest same bounds and area); reference CG %.6f m, CP %.6f m, "
                        + "stability %.3f cal / %.2f %%, mass %.2f g (%.2f g without motor), Mach %.2f",
                compared, exact, s.cgX(), s.cpX(), s.stabilityCalibers(), s.stabilityPercent(),
                s.massWithMotorsKg() * 1000, s.massWithoutMotorsKg() * 1000, s.mach());
    }

    private static void check(String what, double actual, double expected) {
        if (Math.abs(actual - expected) > 1e-9) {
            throw new IllegalStateException(String.format(Locale.ROOT, "%s: desktop %.12f, mobile %.12f", what, expected, actual));
        }
    }

    /** Compares desktop and ported outlines component by component, instance by instance, in both views. */
    private static void compare(String label, Rocket rocket) {
        var config = rocket.getSelectedConfiguration();
        for (double rotation : new double[]{0, 0.7}) {
            var figureRotation = Transformation.rotate_x(rotation);
            var instances = new ArrayList<>(config.getActiveInstances().entrySet());
            instances.addAll(config.getExtraRenderInstances().entrySet());
            for (var entry : instances) {
                RocketComponent c = entry.getKey();
                if (c instanceof Rocket || (c instanceof AxialStage && !(c instanceof ParallelStage))) continue;
                for (InstanceContext context : entry.getValue()) {
                    var t = figureRotation.applyTransformation(context.transform);
                    for (boolean side : new boolean[]{true, false}) {
                        var desktop = side ? RocketComponentShapeProvider.getShapesSide(c, t)
                                : RocketComponentShapeProvider.getShapesBack(c, t);
                        var mobile = side ? ShapeRegistry.side(c, t) : ShapeRegistry.back(c, t);
                        String where = label + " / " + c.getComponentName() + " '" + c.getName() + "' "
                                + (side ? "side" : "back") + " rot " + rotation;
                        if (desktop.length != mobile.length) {
                            throw new IllegalStateException(where + ": desktop " + desktop.length + " shapes, mobile " + mobile.length);
                        }
                        for (int i = 0; i < desktop.length; i++) {
                            if (c instanceof MassComponent m && m.getMassComponentType()
                                    == MassComponent.MassComponentType.DEPLOYMENTCHARGE && i == 2) {
                                continue; // the desktop draws random explosion rays
                            }
                            if ((desktop[i].color == info.openrocket.core.util.ORColor.INVISIBLE)
                                    != (mobile[i].color == info.openrocket.core.util.ORColor.INVISIBLE)) {
                                throw new IllegalStateException(where + " #" + i + ": visibility differs");
                            }
                            same(where + " #" + i, desktop[i].shape, mobile[i].shape);
                        }
                    }
                }
            }
        }
    }

    private static void same(String where, java.awt.Shape awt, rocketry.geom.Shape port) {
        compared++;
        List<double[]> a = new ArrayList<>(), b = new ArrayList<>();
        for (PathIterator it = awt.getPathIterator(null); !it.isDone(); it.next()) {
            double[] c = new double[6];
            int type = it.currentSegment(c);
            int n = switch (type) {
                case PathIterator.SEG_MOVETO, PathIterator.SEG_LINETO -> 2;
                case PathIterator.SEG_QUADTO -> 4;
                case PathIterator.SEG_CUBICTO -> 6;
                default -> 0;
            };
            double[] seg = new double[n + 1];
            seg[0] = type;
            System.arraycopy(c, 0, seg, 1, n);
            a.add(seg);
        }
        port.emit(new PathSink() {
            public void moveTo(double x, double y) { b.add(new double[]{PathIterator.SEG_MOVETO, x, y}); }
            public void lineTo(double x, double y) { b.add(new double[]{PathIterator.SEG_LINETO, x, y}); }
            public void cubicTo(double x1, double y1, double x2, double y2, double x3, double y3) {
                b.add(new double[]{PathIterator.SEG_CUBICTO, x1, y1, x2, y2, x3, y3});
            }
            public void close() { b.add(new double[]{PathIterator.SEG_CLOSE}); }
        });
        if (identical(a, b)) {
            exact++;
            return;
        }
        // Curved outlines may start at another point or split arcs differently: require the same
        // bounds (control points included) and the same inside/outside answer on a sample grid.
        var ab = awt.getBounds2D();
        var pb = port.getBounds2D();
        double tol = Math.max(1e-6, 1e-3 * Math.max(ab.getWidth(), ab.getHeight()));
        boolean arc = awt instanceof java.awt.geom.Arc2D;
        if (!arc && (Math.abs(ab.getMinX() - pb.getMinX()) > tol || Math.abs(ab.getMinY() - pb.getMinY()) > tol
                || Math.abs(ab.getMaxX() - pb.getMaxX()) > tol || Math.abs(ab.getMaxY() - pb.getMaxY()) > tol)) {
            throw new IllegalStateException(where + ": bounds differ " + ab + " vs " + pb);
        }
        int mismatches = 0, inside = 0, samples = 0;
        double w = Math.max(ab.getWidth(), 1e-6), h = Math.max(ab.getHeight(), 1e-6);
        for (int i = 1; i < 40; i++) {
            for (int j = 1; j < 40; j++) {
                double x = ab.getX() + w * i / 40, y = ab.getY() + h * j / 40;
                boolean inAwt = awt.contains(x, y);
                if (inAwt) inside++;
                samples++;
                if (inAwt != port.contains(x, y) && !nearEdge(awt, x, y, tol)) mismatches++;
            }
        }
        if (mismatches > 0) {
            throw new IllegalStateException(where + ": " + mismatches + "/" + samples + " sample points differ ("
                    + inside + " inside)\n desktop " + dump(a) + "\n mobile  " + dump(b));
        }
    }

    private static boolean nearEdge(java.awt.Shape s, double x, double y, double tol) {
        return s.intersects(x - tol, y - tol, 2 * tol, 2 * tol) && !s.contains(x - tol, y - tol, 2 * tol, 2 * tol);
    }

    private static boolean identical(List<double[]> a, List<double[]> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            double[] x = a.get(i), y = b.get(i);
            if (x.length != y.length) return false;
            for (int k = 0; k < x.length; k++) {
                // Path2D.Float stores floats on the desktop side.
                if (Math.abs(x[k] - y[k]) > Math.max(EPS, Math.abs(x[k]) * 1e-6)) return false;
            }
        }
        return true;
    }

    private static String dump(List<double[]> segments) {
        var text = new StringBuilder();
        for (double[] s : segments) {
            text.append(switch ((int) s[0]) { case 0 -> "M"; case 1 -> "L"; case 2 -> "Q"; case 3 -> "C"; default -> "Z"; });
            for (int k = 1; k < s.length; k++) text.append(String.format(Locale.ROOT, " %.5f", s[k]));
            text.append(' ');
        }
        return text.toString();
    }

    /** A rocket with every component type the figure code draws. */
    private static Rocket everyComponent() {
        var rocket = new Rocket();
        var stage = new AxialStage();
        rocket.addChild(stage);
        var nose = new NoseCone(Transition.Shape.OGIVE, 0.12, 0.03);
        nose.setAftShoulderLength(0.03);
        nose.setAftShoulderRadius(0.028);
        stage.addChild(nose);
        var upper = new BodyTube(0.25, 0.03, 0.001);
        stage.addChild(upper);
        var transition = new Transition();
        transition.setShapeType(Transition.Shape.CONICAL);
        transition.setLength(0.05);
        transition.setForeRadius(0.03);
        transition.setAftRadius(0.04);
        transition.setForeShoulderLength(0.02);
        transition.setForeShoulderRadius(0.028);
        stage.addChild(transition);
        var curved = new Transition();
        curved.setShapeType(Transition.Shape.ELLIPSOID);
        curved.setLength(0.04);
        curved.setForeRadius(0.04);
        curved.setAftRadius(0.04);
        stage.addChild(curved);
        var lower = new BodyTube(0.4, 0.04, 0.001);
        stage.addChild(lower);

        double x = 0.01;
        for (var type : MassComponent.MassComponentType.values()) {
            var mass = new MassComponent(0.03, 0.012, 0.02);
            mass.setMassComponentType(type);
            mass.setAxialMethod(AxialMethod.TOP);
            mass.setAxialOffset(x);
            upper.addChild(mass);
            x += 0.032;
        }
        var chute = new Parachute();
        chute.setAxialMethod(AxialMethod.TOP);
        lower.addChild(chute);
        var streamer = new Streamer();
        streamer.setAxialMethod(AxialMethod.TOP);
        streamer.setAxialOffset(0.06);
        lower.addChild(streamer);
        var cord = new ShockCord();
        cord.setAxialMethod(AxialMethod.TOP);
        cord.setAxialOffset(0.12);
        lower.addChild(cord);
        var bulkhead = new Bulkhead();
        bulkhead.setAxialMethod(AxialMethod.TOP);
        bulkhead.setAxialOffset(0.18);
        lower.addChild(bulkhead);
        var ring = new CenteringRing();
        ring.setAxialMethod(AxialMethod.BOTTOM);
        ring.setAxialOffset(-0.1);
        lower.addChild(ring);
        var mount = new InnerTube();
        mount.setLength(0.1);
        mount.setOuterRadius(0.0125);
        mount.setAxialMethod(AxialMethod.BOTTOM);
        lower.addChild(mount);
        var block = new EngineBlock();
        mount.addChild(block);
        var coupler = new TubeCoupler();
        coupler.setAxialMethod(AxialMethod.TOP);
        lower.addChild(coupler);

        var fins = new TrapezoidFinSet();
        fins.setFinCount(4);
        fins.setRootChord(0.1);
        fins.setTipChord(0.05);
        fins.setHeight(0.07);
        fins.setSweep(0.03);
        fins.setTabHeight(0.01);
        fins.setTabLength(0.06);
        fins.setCantAngle(Math.toRadians(3));
        lower.addChild(fins);
        var elliptical = new EllipticalFinSet();
        elliptical.setFinCount(3);
        elliptical.setLength(0.06);
        elliptical.setHeight(0.04);
        elliptical.setAxialMethod(AxialMethod.TOP);
        elliptical.setAxialOffset(0.1);
        lower.addChild(elliptical);
        var freeform = new FreeformFinSet();
        freeform.setFinCount(2);
        freeform.setAxialMethod(AxialMethod.TOP);
        freeform.setAxialOffset(0.2);
        upper.addChild(freeform);
        var tubeFins = new TubeFinSet();
        tubeFins.setFinCount(6);
        tubeFins.setLength(0.06);
        lower.addChild(tubeFins);
        var lug = new LaunchLug();
        lug.setLength(0.04);
        lug.setOuterRadius(0.004);
        upper.addChild(lug);
        var button = new RailButton();
        button.setInstanceCount(2);
        button.setScrewHeight(0.002);
        button.setAngleOffset(Math.toRadians(30));
        lower.addChild(button);

        var pods = new PodSet();
        pods.setInstanceCount(2);
        lower.addChild(pods);
        var podNose = new NoseCone(Transition.Shape.CONICAL, 0.04, 0.01);
        pods.addChild(podNose);
        var podBody = new BodyTube(0.1, 0.01, 0.0005);
        pods.addChild(podBody);

        var id = new FlightConfigurationId();
        rocket.createFlightConfiguration(id).setAllStages();
        rocket.setSelectedConfiguration(id);
        rocket.enableEvents();
        return rocket;
    }
}
