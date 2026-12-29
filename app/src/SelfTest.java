// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import info.openrocket.core.startup.Application;
import rocketry.figure.RocketFigureData;

import java.io.IOException;
import java.util.Locale;

/**
 * Engine-level regression checks shared by the PC (Verify-Portable) and the mobile app's
 * self-test mode, so both run exactly the same expectations.
 */
public final class SelfTest {
    public static final String DEFAULT_MOTOR_DIGEST = "635c2a7fecb9f68483c0a091b3f799c9";
    public static final double DEFAULT_DELAY = 3;
    /** New-design defaults (WECO A8-3, seed 42), measured with the v11.1 engine on 2026-11-12. */
    public static final double STARTER_APOGEE = 92.434437, STARTER_LANDING = 4.734450,
            STARTER_LANDING_250 = 4.026137, TOLERANCE = 0.002;
    /** New-design view (desktop RocketPanel method: worst-direction CP at Mach 0.3), measured 2026-11-13. */
    public static final double STARTER_CG = 0.139652, STARTER_CP = 0.152996, STARTER_STABILITY = 0.533750,
            STARTER_MASS = 0.0419653, FIGURE_TOLERANCE = 0.000002;

    /**
     * The rocket built with four taps (body tube, trapezoidal fins, motor tube with an Estes
     * A3-4T, parachute; seed 42), measured with the v11.1 engine on 2026-12-01.
     */
    public static final double BUILT_APOGEE = 134.288379, BUILT_LANDING = 3.105908, BUILT_STABILITY = 2.09;

    private SelfTest() {}

    /** The file as the desktop saves it: a zip that holds rocket.ork. */
    static byte[] zipped(byte[] ork) throws IOException {
        var bytes = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("rocket.ork"));
            zip.write(ork);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    /** Building from a nose cone, the default motor, examples, zipped files and names after a language change. */
    private static String checkBuilder() throws Exception {
        var session = DesignSession.blank(Builder.newName());
        var s = session.snapshot();
        require(s.rows().size() == 3 && s.built().keySet().equals(java.util.Set.of("nose")) && s.selectedRow() == 2, "blank " + s.rows());
        require(!session.build("Trapezoidal") && !session.build("Parachute") && session.snapshot().rows().size() == 3, "parts without a body");
        String reason = null;
        try {
            OfflineFlight.simulate(session.export(), 42, null);
        } catch (IOException e) {
            reason = e.getMessage();
        }
        require(reason != null, "a nose cone flew");
        require(session.build("Bodytube") && session.build("Trapezoidal"), "build");
        // An empty motor tube has no motor until one is chosen; a chosen motor brings a tube that fits it.
        require(session.build("Innertube") && session.snapshot().mounts().get(0).motor().digest() == null
                && session.undo() && session.snapshot().mounts().isEmpty(), "empty motor tube");
        require(MotorChooser.list(new MotorChooser.Filter(null, null, -1, null, null)).get(0).digest().equals(Builder.MOTOR), "default motor first");
        double room = session.snapshot().motorRoom();
        var wide = MotorChooser.list(new MotorChooser.Filter(null, "C", 2, null, null)).get(0);
        var tooWide = MotorChooser.list(new MotorChooser.Filter(null, "D", 3, null, null)).get(0);
        require(Math.abs(room - 0.022) < 1e-9 && !session.buildMotor(tooWide.digest(), 3) && session.snapshot().mounts().isEmpty()
                && session.buildMotor(wide.digest(), 3)
                && Math.abs(session.snapshot().mounts().get(0).motor().mountDiameter() - wide.diameter() - 0.0002) < 1e-9
                && session.undo(), "motor tube for 18 mm, room " + room);
        require(session.buildMotor(Builder.MOTOR, Builder.MOTOR_DELAY), "default motor");
        // With the motor tube selected, the parachute still goes into the body tube.
        require(session.build("Parachute") && session.selected().getParent() instanceof info.openrocket.core.rocketcomponent.BodyTube,
                "parachute in " + session.selected().getParent());
        s = session.snapshot();
        require(s.built().size() == 5 && s.mounts().size() == 1 && s.mounts().get(0).motor().designation().equals("A3-4T")
                && s.figure().summary.motors().equals("A3-4T"), "default motor " + s.mounts());
        require(Math.abs(s.figure().summary.stabilityCalibers() - BUILT_STABILITY) < 0.01, "built stability " + s.figure().summary);
        var flight = OfflineFlight.simulate(session.export(), 42, null);
        near("Built rocket apogee", flight.apogeeMeters(), BUILT_APOGEE);
        near("Built rocket landing", flight.landingSpeedMetersPerSecond(), BUILT_LANDING);
        require(flight.warnings().isEmpty(), "built rocket warnings " + flight.warnings());
        // Vertical speed and acceleration have a sign; the ejection is marked once, about 4 s after burnout.
        for (var type : java.util.List.of(info.openrocket.core.simulation.FlightDataType.TYPE_VELOCITY_Z,
                info.openrocket.core.simulation.FlightDataType.TYPE_ACCELERATION_Z)) {
            double[] values = flight.series(type.getName()).values();
            require(java.util.Arrays.stream(values).filter(Double::isFinite).min().orElse(0) < -1
                    && java.util.Arrays.stream(values).filter(Double::isFinite).max().orElse(0) > 1, "sign of " + type.getName());
        }
        var ejection = flight.events().stream().filter(OfflineFlight.Event::ejection).toList();
        require(ejection.size() == 1 && ejection.get(0).time() - flight.events().get(0).time() > 3.5
                && ejection.get(0).time() - flight.events().get(0).time() < 4.5, "ejection " + flight.events());
        checkMassAndFins(flight.ork());
        for (int i = 0; i < 4; i++) require(session.undo(), "undo step " + i); // one step per part
        require(session.snapshot().rows().size() == 3 && !session.undo(), "undo to the nose cone");

        // Every part of the palette has a place, can be built, saved and read again.
        for (var option : s.add()) {
            var each = DesignSession.blank("Test");
            each.build("Bodytube");
            each.build("Innertube");
            require(each.build(option.key()) && DesignSession.open(each.export()).snapshot().rows().size() == 6, "build " + option.key());
        }
        // Estes 13 mm motors are found by the name printed on them.
        require(MotorChooser.list(new MotorChooser.Filter(null, null, -1, null, "a3-4t")).stream()
                .anyMatch(r -> r.digest().equals(Builder.MOTOR) && r.designation().equals("A3T")), "search A3-4T");

        // The desktop saves ORK files zipped; a file without a simulation can be opened and flown too.
        byte[] ork = flight.ork();
        near("Zipped ORK", OfflineFlight.simulate(zipped(ork), 42, null).apogeeMeters(), BUILT_APOGEE);
        require(DesignSession.open(zipped(ork)).snapshot().built().size() == 5, "zipped ORK");
        String xml = new String(ork, java.nio.charset.StandardCharsets.UTF_8);
        byte[] bare = xml.replaceAll("(?s)<simulations>.*</simulations>", "").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var without = DesignSession.open(bare);
        require(bare.length < ork.length && !without.snapshot().conditions().isEmpty()
                && OfflineFlight.simulate(without.export(), 42, null).apogeeMeters() > 100, "ORK without a simulation");

        for (var example : Builder.EXAMPLES) {
            byte[] file = Builder.example(example);
            var shown = DesignSession.open(file).snapshot();
            var flown = OfflineFlight.simulate(file, 42, null);
            // OpenRocket's designs stay as they are: two are just under 1 cal and three have flight warnings.
            boolean own = example.file() == null;
            require(shown.rows().get(0).name().equals(example.name()), "example name " + shown.rows().get(0));
            var opened = DesignSession.open(file);
            require(opened.rocket().getStageCount() == 1, "stages of " + example.key());
            for (var row : shown.rows()) {
                opened.select(row.id());
                require(opened.snapshot().selectedRow() >= 0, "part of " + example.key() + ": " + row);
            }
            require(shown.built().size() == 5 && shown.figure().summary.stabilityCalibers() >= (own ? 1 : 0.8)
                    && (!own || flown.warnings().isEmpty()) && flown.apogeeMeters() > 50 && flown.landingSpeedMetersPerSecond() < 7, "example " + example.key() + " "
                    + shown.figure().summary.stabilityCalibers() + " cal, " + flown.apogeeMeters() + " m " + flown.warnings());
        }

        // Names the app gave follow a language change; a typed name stays.
        var other = Lang.byTag(Lang.current().tag().equals("ko") ? "en" : "ko");
        var texts = Lang.extra(other);
        var before = Lang.translator(other, texts);
        var named = DesignSession.blank(Lang.in(other, texts, "My rocket", "나의 로켓"));
        named.build("Bodytube");
        named.rocket().getChild(0).setName(before.get("BasicFrame.StageName.Sustainer"));
        for (var c : named.rocket()) {
            if (c instanceof info.openrocket.core.rocketcomponent.NoseCone) c.setName(before.get("NoseCone.NoseCone"));
            if (c instanceof info.openrocket.core.rocketcomponent.BodyTube) c.setName("Payload");
        }
        Builder.translateNames(named.rocket(), other);
        var rows = named.snapshot().rows();
        require(rows.get(0).name().equals(Builder.newName()) && rows.get(2).name().equals(rows.get(2).type())
                && rows.get(1).name().equals(DesignSession.text("BasicFrame.StageName.Sustainer"))
                && rows.get(3).name().equals("Payload"), "names after a language change " + rows);
        return String.format(Locale.ROOT, "builder ok: %.2f cal, %.2f m with A3-4T, %d examples, zipped ORK",
                s.figure().summary.stabilityCalibers(), flight.apogeeMeters(), Builder.EXAMPLES.size());
    }

    /** Density, a typed mass (with undo, saving and flight) and the freeform fin outline. */
    private static void checkMassAndFins(byte[] ork) throws Exception {
        var session = DesignSession.open(ork);
        select(session, info.openrocket.core.rocketcomponent.BodyTube.class);
        var s = session.snapshot();
        double all = s.figure().summary.massWithoutMotorsKg(), own = session.selected().getComponentMass();
        require(field(s, "MaterialDensity").kind() == ComponentFields.Kind.NUMBER && field(s, "MaterialDensity").unit().equals("g/cm³")
                && Double.parseDouble(field(s, "MaterialDensity").value()) > 0.1, "density " + field(s, "MaterialDensity"));
        require(Math.abs(Double.parseDouble(field(s, "CalculatedMass").value()) - own * 1000) < 0.00501, "calculated mass");
        require(ComponentFields.basic(s.fields()).contains(field(s, "CalculatedMass")) && !session.set("CalculatedMass", "5"), "read-only mass");
        require(session.set("MassOverridden", "true")
                && Math.abs(session.snapshot().figure().summary.massWithoutMotorsKg() - all) < 1e-12, "typed mass starts as calculated");
        require(!session.set("OverrideMass", "-1") && session.set("OverrideMass", "20")
                && Math.abs(session.snapshot().figure().summary.massWithoutMotorsKg() - all + own - 0.020) < 1e-9, "typed mass");
        var heavy = OfflineFlight.simulate(session.export(), 42, null);
        require(heavy.apogeeMeters() < BUILT_APOGEE - 5, "heavier rocket flew " + heavy.apogeeMeters());
        var again = DesignSession.open(heavy.ork());
        select(again, info.openrocket.core.rocketcomponent.BodyTube.class);
        require(field(again.snapshot(), "OverrideMass").value().equals("20") && again.set("MassOverridden", "false")
                && Math.abs(again.snapshot().figure().summary.massWithoutMotorsKg() - all) < 1e-9, "saved mass");
        require(session.undo() && session.undo() && Math.abs(session.snapshot().figure().summary.massWithoutMotorsKg() - all) < 1e-12, "undo mass");

        // A typed density: twice as dense, twice the mass, also after saving; back to the listed material.
        double density = Double.parseDouble(field(session.snapshot(), "MaterialDensity").value());
        var listed = field(session.snapshot(), "Material");
        require(!session.set("MaterialDensity", "-1") && session.set("MaterialDensity", String.valueOf(2 * density))
                && Math.abs(session.snapshot().figure().summary.massWithoutMotorsKg() - all - own) < 1e-9, "typed density");
        var dense = field(session.snapshot(), "Material");
        require(dense.choices().size() == listed.choices().size() + 1 && dense.choice() == listed.choices().size()
                && dense.value().equals(listed.value()), "material with a typed density " + dense.value());
        var reread = DesignSession.open(session.export());
        select(reread, info.openrocket.core.rocketcomponent.BodyTube.class);
        require(Math.abs(Double.parseDouble(field(reread.snapshot(), "MaterialDensity").value()) - 2 * density) < 1e-9
                && field(reread.snapshot(), "Material").value().equals(listed.value())
                && Math.abs(reread.snapshot().figure().summary.massWithoutMotorsKg() - all - own) < 1e-9, "saved density");
        require(reread.set("Material", String.valueOf(listed.choice()))
                && Math.abs(reread.snapshot().figure().summary.massWithoutMotorsKg() - all) < 1e-9, "back to the listed material");
        require(session.set("MaterialDensity", String.valueOf(density))
                && field(session.snapshot(), "Material").choice() == listed.choice(), "the listed density is the listed material");
        session.undo();
        require(session.undo() && Math.abs(session.snapshot().figure().summary.massWithoutMotorsKg() - all) < 1e-12, "undo density");

        // Typed CG and CD: advanced settings; the CG starts at the calculated value.
        var summary = session.snapshot().figure().summary;
        require(ComponentFields.basic(session.snapshot().fields()).stream().noneMatch(f -> f.key().equals("CGOverridden") || f.key().equals("CDOverridden")),
                "CG and CD are advanced settings");
        require(session.set("CGOverridden", "true") && Math.abs(session.snapshot().figure().summary.cgX() - summary.cgX()) < 1e-9, "typed CG starts as calculated");
        require(session.set("OverrideCGX", "0") && session.snapshot().figure().summary.cgX() < summary.cgX() - 0.005, "typed CG");
        require(session.set("CDOverridden", "true") && session.set("OverrideCD", "3"), "typed CD");
        var slow = OfflineFlight.simulate(session.export(), 42, null);
        require(slow.apogeeMeters() < BUILT_APOGEE - 20, "a CD of 3 flew " + slow.apogeeMeters());
        var typed = DesignSession.open(slow.ork());
        select(typed, info.openrocket.core.rocketcomponent.BodyTube.class);
        require(field(typed.snapshot(), "OverrideCGX").value().equals("0") && field(typed.snapshot(), "OverrideCD").value().equals("3"), "saved CG and CD");
        for (int i = 0; i < 4; i++) session.undo();
        require(Math.abs(session.snapshot().figure().summary.cgX() - summary.cgX()) < 1e-12, "undo CG and CD");

        select(session, info.openrocket.core.rocketcomponent.Parachute.class);
        s = session.snapshot();
        require(field(s, "MaterialDensity").unit().equals("g/m²") && field(s, "LineMaterialDensity").unit().equals("g/m"), "other densities");

        select(session, info.openrocket.core.rocketcomponent.BodyTube.class);
        require(session.snapshot().fin() == null && session.build("Freeform"), "freeform fins");
        var fin = session.snapshot().fin();
        require(fin.flat() && fin.points().length == 4 && FinShape.problem(fin.points()) == null, "first outline");
        double[][] shape = {{0, 0}, {10, 20}, {30, 35}, {55, 30}, {40, 0}};
        require(session.setFin(shape) && !session.setFin(session.snapshot().fin().points()), "set outline");
        near("fin height", session.snapshot().fin().points()[2][1], 35);
        int revision = session.snapshot().revision();
        for (double[][] wrong : new double[][][]{{{0, 0}, {40, 30}, {0, 30}, {30, 0}}, {{0, 0}, {10, 20}, {-5, 0}},
                {{0, 0}, {20, 0}, {40, 0}}, {{0, 0}, {20, Double.NaN}, {40, 0}}}) {
            require(!session.setFin(wrong) && session.fieldError().startsWith("FinPoints: ") && session.snapshot().revision() == revision,
                    "wrong outline accepted " + java.util.Arrays.deepToString(wrong));
        }
        var reopened = DesignSession.open(session.export());
        select(reopened, info.openrocket.core.rocketcomponent.FreeformFinSet.class);
        double[][] read = reopened.snapshot().fin().points();
        require(read.length == shape.length, "saved outline");
        for (int i = 0; i < shape.length; i++) {
            near("saved fin x", read[i][0], shape[i][0]);
            near("saved fin y", read[i][1], shape[i][1]);
        }
        require(OfflineFlight.simulate(reopened.export(), 42, null).apogeeMeters() > 20, "flight with freeform fins");
        require(session.undo() && session.snapshot().fin().points().length == 4, "undo outline");
    }

    public static StarterDesign.MotorChoice defaultMotor(java.util.List<StarterDesign.MotorChoice> motors) {
        for (var choice : motors) {
            if (choice.delay() == DEFAULT_DELAY && DEFAULT_MOTOR_DIGEST.equals(choice.motor().getDigest())) {
                return choice;
            }
        }
        return null;
    }

    static void near(String what, double actual, double expected) {
        if (!(Math.abs(actual - expected) <= TOLERANCE)) {
            throw new IllegalStateException(String.format(Locale.ROOT,
                    "%s: expected %.6f ± %.3f, got %.6f", what, expected, TOLERANCE, actual));
        }
    }

    /** Runs the engine checks; throws with a specific message on the first failure. */
    public static String run() throws Exception {
        var motors = StarterDesign.motors();
        if (motors.isEmpty()) throw new IllegalStateException("No 18 mm motors in the bundled database");
        var motor = defaultMotor(motors);
        if (motor == null) throw new IllegalStateException("Default WECO A8-3 motor missing from the list");
        if (Application.getThrustCurveMotorSetDatabase() == null) throw new IllegalStateException("Motor DB not initialized");

        var starter = OfflineFlight.simulate(StarterDesign.create(), 42, null);
        near("New design apogee", starter.apogeeMeters(), STARTER_APOGEE);
        near("New design landing speed", starter.landingSpeedMetersPerSecond(), STARTER_LANDING);
        if (starter.samples().size() < 50) throw new IllegalStateException("Too few flight samples: " + starter.samples().size());
        String figure = checkFigure(starter.figure());
        String tree = checkTree(starter.apogeeMeters());
        String settings = checkFields();
        String motorCheck = checkMotors(starter.apogeeMeters());
        String conditions = checkConditions(starter);

        var edited = OfflineFlight.simulate(starter.ork(), 42, 0.25);
        near("Landing speed with 250 mm parachute", edited.landingSpeedMetersPerSecond(), STARTER_LANDING_250);
        var reopened = OfflineFlight.simulate(edited.ork(), 42, null);
        near("Reopened ORK landing speed", reopened.landingSpeedMetersPerSecond(), edited.landingSpeedMetersPerSecond());

        // A design the UI accepts but which is aerodynamically unstable must fail with a readable reason.
        String reason = null;
        try {
            OfflineFlight.simulate(StarterDesign.create("unstable", new StarterDesign.Dimensions(
                    0.010, 0.090, 0.024, 0.005, 0.020, 0.005, 0.040), motor), 42, null);
        } catch (IOException e) {
            reason = e.getMessage();
        }
        if (reason == null || !reason.contains(":")) {
            throw new IllegalStateException("Unstable design did not report a reason: " + reason);
        }

        return String.format(Locale.ROOT,
                "engine ok: %d motors, apogee %.6f m, landing %.6f -> %.6f -> %.6f m/s, unstable -> \"%s\", %s, %s",
                motors.size(), starter.apogeeMeters(), starter.landingSpeedMetersPerSecond(),
                edited.landingSpeedMetersPerSecond(), reopened.landingSpeedMetersPerSecond(), reason, figure, tree)
                + ", " + settings + ", " + motorCheck + ", " + conditions + ", " + checkBuilder() + ", " + checkLanguages();
    }

    /**
     * All translations load here, without broken letters (the German file is not UTF-8), and
     * translated material names still map to the English names that ORK files use.
     */
    private static String checkLanguages() throws IOException {
        var english = Lang.translator(Lang.of(Locale.ENGLISH), java.util.Map.of());
        var bodyTubes = new java.util.LinkedHashSet<String>();
        for (var language : Lang.ALL) {
            var extra = Lang.extra(language);
            var translator = Lang.translator(language, extra);
            for (String key : new String[]{"BodyTube.BodyTube", "Parachute.Parachute", "FlightDataType.TYPE_ALTITUDE",
                    "simpanel.col.Groundhitvelocity", "material.cardboard", "Warning.NO_RECOVERY_DEVICE"}) {
                String text = translator.get(key);
                if (text.isBlank() || text.indexOf('�') >= 0) throw new IllegalStateException(language.tag() + " " + key + ": " + text);
            }
            for (String key : new String[]{"material.cardboard", "material.basswood", "material.nylon"}) {
                String back = translator.getBaseText("material", translator.get(key));
                if (!back.equals(english.get(key))) throw new IllegalStateException(language.tag() + " " + key + " saved as " + back);
            }
            bodyTubes.add(translator.get("BodyTube.BodyTube"));
            if (!language.tag().matches("ko|en") && extra.size() < 80) {
                throw new IllegalStateException(language.tag() + ": only " + extra.size() + " app texts");
            }
        }
        for (var type : java.util.List.of(info.openrocket.core.material.Material.Type.BULK,
                info.openrocket.core.material.Material.Type.SURFACE, info.openrocket.core.material.Material.Type.LINE)) {
            for (var material : info.openrocket.core.database.Databases.getDatabase(type)) {
                String shown = ComponentFields.korean(material.getName());
                if (shown.isBlank() || shown.matches(".*(infill|Elastic braided|rubber|Kevlar|webbing| mm, .* in\\)).*")
                        && !shown.startsWith("Elastic cord") && !shown.matches("(Braided|Tubular) nylon.*")) {
                    throw new IllegalStateException("Korean material name: " + shown);
                }
            }
        }
        if (bodyTubes.size() != Lang.ALL.size() || !bodyTubes.contains("Körperrohr")) {
            throw new IllegalStateException("Languages: " + bodyTubes);
        }
        return "languages ok: " + Lang.ALL.size();
    }

    private static ComponentFields.Field field(DesignSession.Snapshot s, String key) {
        for (var f : s.fields()) if (f.key().equals(key)) return f;
        throw new IllegalStateException("Settings: no field " + key + " in " + s.fields().stream().map(ComponentFields.Field::key).toList());
    }

    private static void select(DesignSession session, Class<?> type) {
        for (var c : session.rocket()) {
            if (type.isInstance(c)) {
                session.select(c.getID().toString());
                return;
            }
        }
        throw new IllegalStateException("Settings: no " + type.getSimpleName());
    }

    private static int choiceOf(ComponentFields.Field f, String text) {
        int i = f.choices().indexOf(text);
        if (i < 0) throw new IllegalStateException("Settings: no choice " + text + " in " + f.choices());
        return i;
    }

    /** Component settings: translated labels everywhere, units, validation, undo, and the effect on design and flight. */
    static String checkFields() throws Exception {
        // Every component type that can be added, not only those in the starter design: all its
        // settings are readable and translated, and it can be drawn and saved.
        var problems = new java.util.ArrayList<String>();
        int types = 0;
        for (var option : DesignSession.open(StarterDesign.create()).snapshot().add()) {
            var each = DesignSession.open(StarterDesign.create());
            select(each, info.openrocket.core.rocketcomponent.BodyTube.class);
            if (!each.add(option.key())) {
                select(each, info.openrocket.core.rocketcomponent.InnerTube.class);
                require(each.add(option.key()), "cannot add " + option.key());
            }
            problems.addAll(ComponentFields.problems(each.selected()));
            require(!each.snapshot().fields().isEmpty() && each.export().length > 0, "use " + option.key());
            types++;
        }
        for (var c : DesignSession.open(StarterDesign.create()).rocket()) problems.addAll(ComponentFields.problems(c));
        problems.addAll(ComponentFields.problems(new info.openrocket.core.simulation.SimulationOptions()));
        require(types == 18 && problems.isEmpty(), types + " types, settings problems " + problems);

        var session = DesignSession.open(StarterDesign.create());
        int fieldCount = 0;
        for (var row : session.snapshot().rows()) {
            session.select(row.id());
            for (var f : session.snapshot().fields()) {
                fieldCount++;
                require(!f.label().contains("Cfg.") && !f.label().contains(".lbl.") && !f.label().isEmpty(),
                        "untranslated label " + f.label() + " (" + row.type() + "." + f.key() + ")");
            }
        }
        // Body tube length (mm) changes the rocket; a bad value is refused without an undo step.
        select(session, info.openrocket.core.rocketcomponent.BodyTube.class);
        var s = session.snapshot();
        require(field(s, "Length").value().equals("155") && field(s, "Length").unit().equals("mm"), "length field " + field(s, "Length"));
        require(field(s, "OuterRadius").value().equals("25"), "diameter shown as 2 x radius: " + field(s, "OuterRadius"));
        require(session.set("Length", "200") && Math.abs(session.snapshot().figure().summary.lengthMeters() - 0.245) < 1e-9, "set length");
        int revision = session.snapshot().revision();
        require(!session.set("Length", "-5") && session.fieldError() != null, "negative length refused");
        var refused = session.snapshot();
        require(refused.revision() == revision && refused.fieldError() != null && session.snapshot().fieldError() == null,
                "error reported once");
        require(!session.set("Length", "200") && session.fieldError() == null, "unchanged value is not an edit");
        require(session.undo() && Math.abs(session.snapshot().figure().summary.lengthMeters() - 0.2) < 1e-9, "undo length");
        // A held-down plus button: several changes, one undo step.
        require(session.set("Length", "160") && session.set("Length", "165", true) && session.set("Length", "170", true)
                && session.undo() && field(session.snapshot(), "Length").value().equals("155"), "merged changes");
        require(session.set("OuterRadius", "30") && Math.abs(session.snapshot().figure().summary.maxDiameterMeters() - 0.030) < 1e-9, "diameter");
        session.undo();
        double before = session.snapshot().figure().summary.massWithoutMotorsKg();
        s = session.snapshot();
        var material = field(s, "Material");
        int other = material.choice() == 0 ? 1 : 0;
        require(session.set("Material", String.valueOf(other))
                && session.snapshot().figure().summary.massWithoutMotorsKg() != before, "material changes mass");
        session.undo();

        // Fins: count, cant limit (desktop ±15°), cross-section choice.
        select(session, info.openrocket.core.rocketcomponent.FinSet.class);
        int backOutlines = session.snapshot().figure().back.outlines().size();
        require(session.set("FinCount", "4") && session.snapshot().figure().back.outlines().size() > backOutlines, "fin count");
        require(!session.set("FinCount", "2.5") && !session.set("CantAngle", "20") && session.set("CantAngle", "2"), "fin limits");
        session.undo();
        session.undo();

        // Nose shape: conical has no shape parameter (hidden), ogive has one.
        select(session, info.openrocket.core.rocketcomponent.NoseCone.class);
        s = session.snapshot();
        var shape = field(s, "ShapeType");
        int conical = choiceOf(shape, info.openrocket.core.rocketcomponent.Transition.Shape.CONICAL.toString());
        require(s.fields().stream().anyMatch(f -> f.key().equals("ShapeParameter")), "ogive shape parameter");
        require(session.set("ShapeType", String.valueOf(conical))
                && session.snapshot().fields().stream().noneMatch(f -> f.key().equals("ShapeParameter")), "conical nose");
        session.undo();

        // Mass component: mass in g and placement, then the name.
        select(session, info.openrocket.core.rocketcomponent.BodyTube.class);
        session.add("MassComponent");
        double heavy = session.snapshot().figure().summary.massWithMotorsKg();
        require(session.set("ComponentMass", "10")
                && Math.abs(session.snapshot().figure().summary.massWithMotorsKg() - heavy - 0.010) < 1e-9, "mass in g");
        s = session.snapshot();
        int top = choiceOf(field(s, "AxialMethod"), info.openrocket.core.rocketcomponent.position.AxialMethod.TOP.toString());
        session.set("AxialMethod", String.valueOf(top)); // new mass components already start at "top"
        require(field(session.snapshot(), "AxialMethod").choice() == top && session.set("AxialOffset", "20")
                && Math.abs(session.selected().getAxialOffset() - 0.020) < 1e-12, "placement");
        require(session.set("Name", "Payload") && session.snapshot().rows().stream().anyMatch(r -> r.name().equals("Payload")), "name");
        while (session.undo()) { /* back to the starter design */ }
        require(session.snapshot().rows().size() == 8, "undo all");

        // Parachute diameter through its setting reproduces the engine baseline for 250 mm.
        select(session, info.openrocket.core.rocketcomponent.Parachute.class);
        require(field(session.snapshot(), "Diameter").value().equals("210"), "parachute diameter field");
        require(session.set("Diameter", "250"), "set parachute");
        var flight = OfflineFlight.simulate(session.export(), 42, null);
        near("Landing with 250 mm parachute set in its settings", flight.landingSpeedMetersPerSecond(), STARTER_LANDING_250);
        return String.format(Locale.ROOT, "settings ok: %d component types, %d starter fields, 250 mm chute -> %.6f m/s",
                types, fieldCount, flight.landingSpeedMetersPerSecond());
    }

    /** Motor chooser filters, motor and delay in the mount, removal, undo, and the flight with the new motor. */
    static String checkMotors(double starterApogee) throws Exception {
        var all = MotorChooser.list(new MotorChooser.Filter(null, null, -1, null, null));
        require(all.size() > 100 && !MotorChooser.manufacturers().isEmpty(), "motor database " + all.size());
        // Class C, 18 mm: every row matches the desktop rules.
        var c18 = MotorChooser.list(new MotorChooser.Filter(null, "C", 2, null, null));
        require(!c18.isEmpty() && c18.stream().allMatch(r -> r.impulseClass().equals("C")
                && r.totalImpulse() > 5 && r.totalImpulse() <= 10 && Math.abs(r.diameter() - 0.018) < 0.0016), "C 18 mm filter");
        // Search finds the reference motor.
        require(MotorChooser.list(new MotorChooser.Filter(null, null, -1, null, "weco a8")).stream()
                .anyMatch(r -> r.digest().equals(DEFAULT_MOTOR_DIGEST)), "search weco a8");

        var session = DesignSession.open(StarterDesign.create());
        for (var c : session.rocket()) if (c instanceof info.openrocket.core.rocketcomponent.InnerTube) session.select(c.getID().toString());
        var state = session.snapshot().motor();
        require(state != null && state.mount() && DEFAULT_MOTOR_DIGEST.equals(state.digest()) && state.delay() == 3, "starter motor " + state);
        // Desktop "limit diameter to mount": the 18.4 mm tube takes 18 mm motors, nothing larger.
        var fit = MotorChooser.list(new MotorChooser.Filter(null, null, -1, state.mountDiameter(), null));
        require(!fit.isEmpty() && fit.stream().allMatch(r -> r.diameter() < 0.0184 + 0.0004), "fit mount");

        var choice = c18.get(c18.size() - 1);
        var detail = MotorChooser.detail(choice.digest());
        require(detail != null && detail.time().length == detail.thrust().length && detail.time().length > 3
                && !detail.delays().isEmpty() && detail.averageThrust() > 0, "detail " + choice);
        double delay = detail.delays().stream().filter(Double::isFinite).findFirst().orElse(3.0);
        double before = session.snapshot().figure().summary.massWithMotorsKg();
        require(session.setMotor(choice.digest(), delay), "set motor");
        var after = session.snapshot();
        require(choice.digest().equals(after.motor().digest()) && after.motor().delay() == delay
                && after.figure().summary.massWithMotorsKg() != before, "motor in mount");
        var flight = OfflineFlight.simulate(session.export(), 42, null);
        require(flight.apogeeMeters() > starterApogee * 1.3, "C motor apogee " + flight.apogeeMeters());
        require(session.removeMotor() && session.snapshot().motor().digest() == null
                && session.snapshot().figure().side.motors().isEmpty(), "remove motor");
        require(session.undo() && session.undo() && DEFAULT_MOTOR_DIGEST.equals(session.snapshot().motor().digest()), "undo motor");
        return String.format(Locale.ROOT, "motors ok: %d sets, %s -> %.2f m", all.size(),
                choice.manufacturer() + " " + choice.designation(), flight.apogeeMeters());
    }

    private static ComponentFields.Field condition(DesignSession.Snapshot s, String key) {
        for (var f : s.conditions()) if (f.key().equals(key)) return f;
        throw new IllegalStateException("Conditions: no " + key + " in " + s.conditions().stream().map(ComponentFields.Field::key).toList());
    }

    /** Launch conditions (wind, site, rod), the result summary and the flight data variables. */
    static String checkConditions(OfflineFlight.Result starter) throws Exception {
        // Summary rows and variables of the reference flight.
        require(starter.stats().size() == 10 && starter.stats().get(0).value() == starter.apogeeMeters(), "summary " + starter.stats());
        require(starter.stats().stream().noneMatch(st -> st.label().contains("simpanel.") || st.label().contains("FlightDataType.")),
                "summary labels " + starter.stats());
        var altitude = starter.series(info.openrocket.core.simulation.FlightDataType.TYPE_ALTITUDE.getName());
        require(altitude != null && altitude.values().length == starter.time().length && starter.series().size() > 20,
                "flight variables " + starter.series().size());
        double maxAltitude = 0;
        for (double v : altitude.values()) maxAltitude = Math.max(maxAltitude, v);
        require(Math.abs(maxAltitude - starter.apogeeMeters()) < 0.5, "altitude series max " + maxAltitude);

        var session = DesignSession.open(starter.ork());
        var s = session.snapshot();
        require(s.conditions().stream().filter(f -> f.kind() == ComponentFields.Kind.HEADER).count() == 4, "condition sections");
        require(s.conditions().stream().noneMatch(f -> f.label().contains("simedtdlg.")), "condition labels");
        require(s.conditions().stream().flatMap(f -> f.choices().stream()).noneMatch(c -> c.matches("[A-Z_]{4,}")), "condition choices are names, not code");
        require(condition(s, "LaunchRodLength").value().equals("1") && condition(s, "LaunchRodLength").unit().equals("m")
                && condition(s, "Average").value().equals("0") && condition(s, "Average").unit().equals("m/s"), "starter conditions");
        require(!session.setCondition("LaunchRodLength", "-1") && session.fieldError() != null, "negative rod refused");
        require(session.setCondition("Average", "3") && session.setCondition("LaunchRodLength", "1.5")
                && condition(session.snapshot(), "Average").value().equals("3"), "set wind and rod");
        var windy = OfflineFlight.simulate(session.export(), 42, null);
        var drift = windy.series(info.openrocket.core.simulation.FlightDataType.TYPE_POSITION_XY.getName());
        double maxDrift = 0;
        if (drift != null) for (double v : drift.values()) if (Double.isFinite(v)) maxDrift = Math.max(maxDrift, v);
        require(windy.apogeeMeters() != starter.apogeeMeters() && maxDrift > 5, "wind effect: apogee " + windy.apogeeMeters() + ", drift " + maxDrift);
        // The conditions are saved with the design and read back.
        require(condition(DesignSession.open(windy.ork()).snapshot(), "Average").value().equals("3"), "conditions saved in ORK");
        return String.format(Locale.ROOT, "conditions ok: 3 m/s wind -> %.2f m apogee, %.1f m drift, %d variables",
                windy.apogeeMeters(), maxDrift, windy.series().size());
    }

    private static void require(boolean condition, String what) {
        if (!condition) throw new IllegalStateException("Component tree: " + what);
    }

    /** Desktop tree actions on the new design: selection rules, add position, move, delete, undo/redo, tap. */
    static String checkTree(double starterApogee) throws Exception {
        var session = DesignSession.open(StarterDesign.create());
        var s = session.snapshot();
        require(s.rows().size() == 8, "starter rows " + s.rows());
        require(s.rows().get(0).depth() == 0 && s.rows().get(2).depth() == 2, "depths");
        require(s.add().stream().noneMatch(DesignSession.AddOption::enabled) && !s.canDelete(), "nothing selected");
        var nose = s.rows().get(2);
        var body = s.rows().get(3);
        require(!s.add().get(0).label().equals("compaddbuttons.Nosecone") && !s.add().get(0).label().isEmpty(),
                "translated labels: " + s.add().get(0).label());

        session.select(s.rows().get(0).id());
        require(!session.snapshot().canDelete(), "rocket deletable");
        session.select(s.rows().get(1).id());
        require(!session.snapshot().canDelete(), "only stage deletable");

        // Mass component inside the body tube.
        session.select(body.id());
        require(session.add("MassComponent"), "add mass");
        // A new mass component weighs 0 g, as on the desktop; give it 10 g (part editing is stage 3).
        ((info.openrocket.core.rocketcomponent.MassComponent) session.selected()).setComponentMass(0.010);
        s = session.snapshot();
        require(s.rows().size() == 9 && session.selected() instanceof info.openrocket.core.rocketcomponent.MassComponent
                && session.selected().getParent().getID().toString().equals(body.id()), "mass placement");
        double heavier = s.figure().summary.massWithMotorsKg();
        require(heavier > STARTER_MASS + 0.001, "mass did not increase: " + heavier);
        int position = session.selected().getParent().getChildPosition(session.selected());
        require(session.moveUp() && session.selected().getParent().getChildPosition(session.selected()) == position - 1, "move up");
        require(session.moveDown() && !session.snapshot().canMoveDown(), "move down");

        // Undo removes the mass (restored copies, reselected by id); redo brings it back.
        require(session.undo() && session.undo() && session.undo(), "undo x3");
        s = session.snapshot();
        require(s.rows().size() == 8 && Math.abs(s.figure().summary.massWithMotorsKg() - STARTER_MASS) < FIGURE_TOLERANCE, "undo");
        require(session.redo() && session.snapshot().rows().size() == 9, "redo");

        // A body tube with the nose selected goes right after the nose (desktop BodyComponentButton).
        session.select(nose.id());
        require(session.add("Bodytube"), "add body tube");
        var stage = session.rocket().getChild(0);
        require(stage.getChildPosition(session.selected()) == 1 && stage.getChildCount() == 3, "body tube position");
        require(session.delete() && session.selected().getID().toString().equals(body.id()), "delete selects next sibling");

        // Tap selection: smallest outline containing the point (motor tube inside the body).
        s = session.snapshot();
        var side = RocketFigureData.View.SIDE;
        require(nose.id().equals(s.figure().componentAt(side, 0.03, 0.0)), "tap nose");
        String motorTube = null;
        for (var c : session.rocket()) if (c instanceof info.openrocket.core.rocketcomponent.InnerTube) motorTube = c.getID().toString();
        require(motorTube != null && motorTube.equals(s.figure().componentAt(side, 0.17, 0.005)), "tap motor tube");
        require(s.figure().componentAt(side, 0.1, 0.05) == null, "tap outside");

        // The edited design flies (heavier, so lower).
        var flight = OfflineFlight.simulate(session.export(), 42, null);
        require(flight.apogeeMeters() < starterApogee - 1, "edited flight apogee " + flight.apogeeMeters());
        return String.format(Locale.ROOT, "tree ok: %d rows, +mass %.1f g, edited apogee %.2f m",
                s.rows().size(), (heavier - STARTER_MASS) * 1000, flight.apogeeMeters());
    }

    static void nearFigure(String what, double actual, double expected) {
        if (!(Math.abs(actual - expected) <= FIGURE_TOLERANCE)) {
            throw new IllegalStateException(String.format(Locale.ROOT,
                    "%s: expected %.6f ± %.6f, got %.6f", what, expected, FIGURE_TOLERANCE, actual));
        }
    }

    /** New-design view: CG/CP/stability values and that both views have outlines and the motor. */
    static String checkFigure(rocketry.figure.RocketFigureData figure) {
        if (figure == null) throw new IllegalStateException("No design view data");
        var s = figure.summary;
        nearFigure("New design CG", s.cgX(), STARTER_CG);
        nearFigure("New design CP", s.cpX(), STARTER_CP);
        nearFigure("New design stability (cal)", s.stabilityCalibers(), STARTER_STABILITY);
        nearFigure("New design launch mass", s.massWithMotorsKg(), STARTER_MASS);
        nearFigure("New design length", s.lengthMeters(), 0.2);
        // Nose, body, 3 fins x (fin, tab, root), motor tube, lug, parachute.
        if (figure.side.outlines().size() < 8 || figure.back.outlines().size() < 6) {
            throw new IllegalStateException("Too few outlines: side " + figure.side.outlines().size()
                    + ", back " + figure.back.outlines().size());
        }
        if (figure.side.motors().size() != 1 || figure.back.motors().size() != 1) {
            throw new IllegalStateException("Expected one motor in each view");
        }
        return String.format(Locale.ROOT, "view CG %.6f m, CP %.6f m, %.3f cal, %d+%d outlines",
                s.cgX(), s.cpX(), s.stabilityCalibers(), figure.side.outlines().size(), figure.back.outlines().size());
    }
}
