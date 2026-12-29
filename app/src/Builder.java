// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import info.openrocket.core.database.Databases;
import info.openrocket.core.document.OpenRocketDocumentFactory;
import info.openrocket.core.document.Simulation;
import info.openrocket.core.material.Material;
import info.openrocket.core.motor.MotorConfiguration;
import info.openrocket.core.rocketcomponent.*;
import info.openrocket.core.rocketcomponent.DeploymentConfiguration.DeployEvent;
import info.openrocket.core.rocketcomponent.position.AxialMethod;
import info.openrocket.core.startup.Application;
import info.openrocket.core.util.Coordinate;

import java.util.List;

/**
 * Building a rocket step by step, in the order people use in OpenRocket: nose cone, body tube,
 * fins, motor, recovery. Unlike the desktop (which adds to the selection with fixed sizes), each
 * part goes where it normally belongs and starts in proportion to the rocket; every value can be
 * changed afterwards.
 */
public final class Builder {
    /** Estes A3-4T: 13 mm, 4 s delay. The bundled data calls it "A3"; see RocketFigureData.motorName. */
    public static final String MOTOR = "4dc031a0d591966f87e840f87da6f42c";
    public static final double MOTOR_DELAY = 4;
    private static final double DIAMETER = 0.024;

    private Builder() {}

    /** A new rocket: one stage with only a nose cone, ready to fly in calm air from a 1 m rod. */
    static byte[] blank(String name) throws Exception {
        var document = OpenRocketDocumentFactory.createNewRocket();
        var rocket = document.getRocket();
        rocket.setName(name);
        rocket.getStage(0).setName(DesignSession.text("BasicFrame.StageName.Sustainer"));
        var nose = new NoseCone(Transition.Shape.OGIVE, 3 * DIAMETER, DIAMETER / 2);
        nose.setAftRadiusAutomatic(false);
        nose.setThickness(0.001);
        nose.setMaterial(material("Polystyrene"));
        rocket.getStage(0).addChild(nose);
        var id = new FlightConfigurationId();
        rocket.createFlightConfiguration(id).setAllStages();
        rocket.setSelectedConfiguration(id);
        document.addSimulation(simulation(document, id));
        return OfflineFlight.export(document);
    }

    static Simulation simulation(info.openrocket.core.document.OpenRocketDocument document, FlightConfigurationId id) {
        var simulation = new Simulation(document, document.getRocket());
        simulation.setFlightConfigurationId(id);
        var options = simulation.getOptions();
        options.setWindSpeedAverage(0);
        options.setWindSpeedDeviation(0);
        options.setLaunchAltitude(0);
        options.setLaunchRodLength(1);
        return simulation;
    }

    private static Material material(String name) {
        var found = Databases.findMaterial(Material.Type.BULK, name);
        if (found == null) throw new IllegalStateException("No material " + name);
        return found;
    }

    private static RocketComponent last(Rocket rocket, Class<?> type) {
        RocketComponent found = null;
        for (var c : rocket) if (type.isInstance(c)) found = c;
        return found;
    }

    static MotorMount mount(Rocket rocket) {
        for (var c : rocket) if (c instanceof MotorMount m && m.isMotorMount()) return m;
        return null;
    }

    /** Where a part goes: its parent and position there (-1 = at the end); null when it has no place yet. */
    record Place(RocketComponent parent, int index) {}

    static Place place(Rocket rocket, RocketComponent selected, RocketComponent part) {
        if (part instanceof BodyComponent) {
            // After the body part that is selected (or that holds the selection), else at the end.
            for (var c = selected; c != null; c = c.getParent()) {
                if (c instanceof BodyComponent && c.getParent() != null && c.getParent().isCompatible(part.getClass())) {
                    return new Place(c.getParent(), c.getParent().getChildPosition(c) + 1);
                }
                if (c.isCompatible(part.getClass())) return new Place(c, -1);
            }
            var stage = rocket.getStageCount() == 0 ? null : last(rocket, AxialStage.class);
            return stage == null ? null : new Place(stage, -1);
        }
        // Nose weight goes into the selected nose cone or transition; a block goes into the motor tube.
        if (part instanceof MassComponent && selected instanceof SymmetricComponent && selected.isCompatible(part.getClass())) {
            return new Place(selected, -1);
        }
        if (part instanceof EngineBlock && mount(rocket) instanceof InnerTube tube) return new Place(tube, -1);
        // Everything else belongs to a body tube: the one being worked on, else the last one.
        for (var c = selected; c != null; c = c.getParent()) {
            if (c instanceof BodyTube && c.isCompatible(part.getClass())) return new Place(c, -1);
        }
        var body = last(rocket, BodyTube.class);
        return body != null && body.isCompatible(part.getClass()) ? new Place(body, -1) : null;
    }

    /** Starting size and position for a part that was just placed. */
    static void size(Rocket rocket, RocketComponent part) {
        var host = part.getParent();
        double d = host instanceof SymmetricComponent s ? 2 * Math.max(s.getForeRadius(), s.getAftRadius()) : 0;
        if (!(d > 0.005)) {
            for (var c : rocket) {
                if (c != part && c instanceof SymmetricComponent s) d = Math.max(d, 2 * Math.max(s.getForeRadius(), s.getAftRadius()));
            }
        }
        if (!(d > 0.005)) d = DIAMETER;
        double length = host.getLength();
        if (part instanceof NoseCone nose) {
            nose.setLength(3 * d);
            nose.setThickness(0.001);
            nose.setMaterial(material("Polystyrene"));
        } else if (part instanceof Transition transition) {
            transition.setLength(1.5 * d);
            transition.setThickness(0.001);
        } else if (part instanceof BodyTube body) {
            body.setLength(10 * d);
            body.setThickness(0.0005);
        } else if (part instanceof TrapezoidFinSet fins) {
            fins.setFinCount(3);
            fins.setFinShape(Math.min(2 * d, length), d, d, 1.2 * d, 0.0016);
            fins.setMaterial(material("Balsa"));
            fins.setAxialMethod(AxialMethod.BOTTOM);
            fins.setAxialOffset(0);
        } else if (part instanceof EllipticalFinSet fins) {
            fins.setFinCount(3);
            fins.setLength(Math.min(2 * d, length));
            fins.setHeight(1.2 * d);
            fins.setThickness(0.0016);
            fins.setMaterial(material("Balsa"));
            fins.setAxialMethod(AxialMethod.BOTTOM);
            fins.setAxialOffset(0);
        } else if (part instanceof FinSet fins) {
            if (fins instanceof FreeformFinSet free) {
                double root = Math.min(2 * d, length);
                free.setPoints(new Coordinate[]{Coordinate.ZERO, new Coordinate(0.6 * root, 1.2 * d),
                        new Coordinate(1.1 * root, 1.2 * d), new Coordinate(root, 0)});
            }
            fins.setThickness(0.0016);
            fins.setMaterial(material("Balsa"));
            fins.setAxialMethod(AxialMethod.BOTTOM);
            fins.setAxialOffset(0);
        } else if (part instanceof TubeFinSet fins) {
            fins.setLength(2 * d);
            fins.setAxialMethod(AxialMethod.BOTTOM);
            fins.setAxialOffset(0);
        } else if (part instanceof LaunchLug lug) {
            lug.setOuterRadius(0.0022);
            lug.setThickness(0.0003);
            lug.setLength(1.5 * d);
            lug.setAxialMethod(AxialMethod.MIDDLE);
            lug.setAxialOffset(0);
        } else if (part instanceof InnerTube tube && mount(rocket) == null && d > 0.0145) {
            // The first inner tube is the motor mount, sized for the 13 mm default motor but still empty.
            motorTube(tube, 0.013, 0.045);
        } else if (part instanceof EngineBlock block) {
            block.setLength(0.003);
            block.setAxialMethod(AxialMethod.TOP);
            block.setAxialOffset(0);
        } else if (part instanceof CenteringRing ring && mount(rocket) instanceof InnerTube tube && tube.getParent() == host) {
            // First ring near the front of the motor tube, the next one near its end.
            boolean second = host.getChildren().stream().anyMatch(c -> c != ring && c instanceof CenteringRing);
            ring.setLength(0.003);
            ring.setAxialMethod(AxialMethod.BOTTOM);
            ring.setAxialOffset(second ? -0.003 : -(tube.getLength() - 0.005));
        } else if (part instanceof Parachute chute) {
            chute.setDiameter(Math.max(0.2, 10 * d));
            chute.setLineLength(chute.getDiameter());
            recovery(chute, d);
        } else if (part instanceof Streamer streamer) {
            streamer.setStripWidth(0.04);
            streamer.setStripLength(0.6);
            recovery(streamer, d);
        } else if (part instanceof ShockCord cord) {
            cord.setCordLength(0.4);
            cord.setLength(0.6 * d); // packed in front of the parachute
            cord.setAxialMethod(AxialMethod.TOP);
            cord.setAxialOffset(0.002);
        } else if (part instanceof MassComponent mass) {
            mass.setComponentMass(0.002); // the desktop starts at 0 g, which has no effect
        }
    }

    private static void recovery(RecoveryDevice device, double d) {
        device.setLength(1.2 * d);
        device.setAxialMethod(AxialMethod.TOP);
        device.setAxialOffset(0.8 * d);
        device.getDeploymentConfigurations().getDefault().setDeployEvent(DeployEvent.EJECTION);
    }

    private static final double WALL = 0.0004, CLEARANCE = 0.0001;

    /** Makes a tube the motor mount for a motor of this size. */
    static void motorTube(InnerTube tube, double diameter, double length) {
        tube.setOuterRadius(diameter / 2 + CLEARANCE + WALL);
        tube.setThickness(WALL);
        tube.setLength(Math.min(length, tube.getParent().getLength()));
        tube.setAxialMethod(AxialMethod.BOTTOM);
        tube.setAxialOffset(0);
        tube.setMotorMount(true);
        tube.setMotorOverhang(0.003);
    }

    /** The largest motor diameter whose tube fits into the body tube that a new one would go into, or 0. */
    static double motorRoom(Rocket rocket, RocketComponent selected) {
        var place = place(rocket, selected, new InnerTube());
        return place != null && place.parent() instanceof BodyTube body
                ? Math.max(0, 2 * (body.getInnerRadius() - WALL - CLEARANCE)) : 0;
    }

    static void install(MotorMount mount, FlightConfigurationId configuration, info.openrocket.core.motor.ThrustCurveMotor motor,
                        double delay) {
        var config = new MotorConfiguration(mount, configuration);
        config.setMotor(motor);
        config.setEjectionDelay(delay);
        mount.setMotorConfig(config, configuration);
        ((RocketComponent) mount).fireComponentChangeEvent(ComponentChangeEvent.MOTOR_CHANGE);
    }

    // ---- Examples

    /**
     * An example rocket. {@code file} is one of OpenRocket's own examples (bundled in the app);
     * without it the rocket is built here, around the Estes A3-4T.
     */
    public record Example(String key, String english, String korean, String file) {
        public String name() { return Lang.tr(english, korean); }
    }

    /**
     * All of OpenRocket's single-stage examples, then the app's own. OpenRocket's other eight need
     * stages that separate or desktop simulation extensions, which the app does not support.
     */
    public static final List<Example> EXAMPLES = List.of(
            new Example("simple", "Simple model rocket", "기본 모형로켓", "A simple model rocket"),
            new Example("tubefin", "Tube fin rocket", "튜브 날개 로켓", "Tube fin rocket"),
            new Example("printed", "3D-printed nose and fins", "3D 프린팅 노즈콘·날개", "3D printable nose cone and fins"),
            new Example("cluster", "Clustered motors", "다중 엔진 로켓", "Clustered motors"),
            new Example("winglets", "Pods and winglets", "포드·보조 날개 로켓", "Pods--airframes and winglets"),
            new Example("wide", "Short, wide rocket", "짧고 굵은 로켓", "Base drag hack (short-wide)"),
            new Example("release", "Chute release", "낙하산을 늦게 펴는 로켓", "Chute release"),
            new Example("dual", "Dual parachute deployment", "낙하산 2단계 전개", "Dual parachute deployment"),
            new Example("airstart", "Airstart motors", "공중 점화 로켓", "Airstart timing"),
            new Example("classic", "Classic three-fin rocket", "기본 3날개 로켓", null),
            new Example("elliptical", "Four elliptical fins", "타원 날개 4장 로켓", null),
            new Example("payload", "Payload rocket", "탑재부 로켓", null));

    /** The example's ORK; OpenRocket's examples have Korean versions in the desktop fork. */
    public static byte[] example(Example example) throws Exception {
        if (example.file() != null) {
            String folder = Lang.current().tag().equals("ko") ? "/datafiles/examples-ko/" : "/datafiles/examples/";
            try (var stream = Builder.class.getResourceAsStream(folder + example.file() + ".ork")) {
                if (stream == null) throw new java.io.IOException("No example " + example.file());
                var session = DesignSession.open(stream.readAllBytes());
                session.rocket().setName(example.name()); // the name that was tapped
                if (!Lang.current().tag().equals("ko")) return session.export();
                // The Korean files use other words for a few parts than the app does.
                var parts = new java.util.ArrayList<RocketComponent>();
                for (var c : session.rocket()) parts.add(c);
                for (var c : parts) {
                    if (c instanceof ShockCord || c instanceof EngineBlock || c instanceof LaunchLug || c instanceof FinSet
                            || c instanceof TubeFinSet || c instanceof AxialStage) {
                        c.setName(c instanceof AxialStage ? DesignSession.text("BasicFrame.StageName.Sustainer") : c.getComponentName());
                    } else if (!(c instanceof Rocket)) {
                        c.setName(c.getName().replace("안정날개", "날개").replace("동체 튜브", "동체").replace("센터링 링", "Centering Ring")
                                .replace("튜브 연결관", "Coupler").replace("격벽", "Bulkhead").replace("직경", "지름"));
                    }
                }
                return session.export();
            }
        }
        var session = DesignSession.blank(example.name());
        session.build("Bodytube");
        if (example.key().equals("payload")) {
            // A wider, clear-section style payload bay: nose, payload tube, transition, body.
            for (var c : session.rocket()) if (c instanceof NoseCone nose) nose.setAftRadius(0.015);
            var bay = (BodyTube) session.selected();
            bay.setOuterRadiusAutomatic(false);
            bay.setOuterRadius(0.015);
            bay.setLength(0.06);
            session.build("Transition");
            var transition = (Transition) session.selected();
            transition.setForeRadiusAutomatic(false);
            transition.setForeRadius(0.015);
            transition.setAftRadiusAutomatic(false);
            transition.setAftRadius(DIAMETER / 2);
            transition.setLength(0.02);
            session.build("Bodytube");
            var body = (BodyTube) session.selected();
            body.setOuterRadiusAutomatic(false);
            body.setOuterRadius(DIAMETER / 2);
            body.setLength(0.22);
        }
        session.build(example.key().equals("elliptical") ? "Elliptical" : "Trapezoidal");
        if (session.selected() instanceof EllipticalFinSet fins) {
            fins.setFinCount(4);
            fins.setHeight(0.026);
        }
        if (!session.buildMotor(MOTOR, MOTOR_DELAY)) throw new IllegalStateException("No room for the motor");
        for (String key : new String[]{"Centeringring", "Centeringring", "Launchlug", "Shockcord", "Parachute"}) {
            session.build(key);
        }
        return session.export();
    }

    // ---- Names

    private static final List<String> NAME_KEYS = List.of("NoseCone.NoseCone", "BodyTube.BodyTube", "Transition.Transition",
            "TrapezoidFinSet.TrapezoidFinSet", "EllipticalFinSet.Ellipticalfinset", "FreeformFinSet.FreeformFinSet",
            "TubeFinSet.TubeFinSet", "RailButton.RailButton", "LaunchLug.Launchlug", "InnerTube.InnerTube",
            "TubeCoupler.TubeCoupler", "CenteringRing.CenteringRing", "Bulkhead.Bulkhead", "EngineBlock.EngineBlock",
            "Parachute.Parachute", "Streamer.Streamer", "ShockCord.ShockCord", "MassComponent.MassComponent",
            "Stage.Stage", "BasicFrame.StageName.Sustainer");

    /** The name of a new rocket. */
    public static String newName() { return Lang.tr("My rocket", "나의 로켓"); }

    /**
     * After a language change, names the app had given in {@code from} are given in the current
     * language; names people typed stay.
     */
    static void translateNames(Rocket rocket, Lang.Language from) throws java.io.IOException {
        if (from == null || from == Lang.current()) return;
        var extra = Lang.extra(from);
        var old = Lang.translator(from, extra);
        var now = Application.getTranslator();
        var names = new java.util.HashMap<String, String>();
        for (String key : NAME_KEYS) names.putIfAbsent(old.get(key), now.get(key));
        var parts = new java.util.ArrayList<RocketComponent>();
        for (var c : rocket) parts.add(c); // renaming a stage ends a running iteration
        for (var c : parts) {
            if (!(c instanceof Rocket) && names.containsKey(c.getName())) c.setName(names.get(c.getName()));
        }
        if (rocket.getName().equals(Lang.in(from, extra, "My rocket", "나의 로켓"))) rocket.setName(newName());
        for (var example : EXAMPLES) {
            if (rocket.getName().equals(Lang.in(from, extra, example.english(), example.korean()))) rocket.setName(example.name());
        }
    }
}
