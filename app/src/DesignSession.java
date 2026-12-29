// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import info.openrocket.core.document.OpenRocketDocument;
import info.openrocket.core.file.GeneralRocketLoader;
import info.openrocket.core.rocketcomponent.*;
import info.openrocket.core.startup.Application;
import rocketry.figure.RocketFigureData;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * The design being edited: one OpenRocket document plus the selected component. Mirrors the
 * desktop component tree actions (gui/main/ComponentButton, ComponentAddButtons, RocketActions:
 * add, delete, move up/down, undo/redo). Not thread-safe: use from the single engine thread and
 * hand the immutable {@link Snapshot} to the UI.
 */
public final class DesignSession {
    /** One tree row. {@code depth} 0 is the rocket; {@code icon} is the desktop icon name (UITheme); {@code mass} is empty for the rocket and its stages. */
    public record Row(String id, String name, String type, int depth, String icon, String size, String mass) {}

    /** A motor mount and its motor. */
    public record Mount(String id, String name, MotorState motor) {}

    /**
     * Motor of the selected motor mount in the flown configuration (desktop MotorConfig tab and
     * motor configuration panel). {@code digest} is null when the mount has no motor.
     */
    public record MotorState(boolean mount, double mountDiameter, double mountLength, String digest,
                             String designation, String manufacturer, double delay, String mass) {}

    /**
     * An add-component choice; {@code group} is its heading, {@code place}
     * the name of the part that {@link #build} adds it to (null when it has no place yet).
     */
    public record AddOption(String key, String group, String label, boolean enabled, String icon, String place) {}

    public record Snapshot(List<Row> rows, String selectedId, RocketFigureData figure, List<AddOption> add,
                           boolean canDelete, boolean canMoveUp, boolean canMoveDown,
                           boolean canUndo, boolean canRedo, int revision, List<ComponentFields.Field> fields,
                           String fieldError, MotorState motor, List<ComponentFields.Field> conditions,
                           List<Mount> mounts, java.util.Map<String, String> built, FinShape fin, double motorRoom) {
        // Snapshots are never compared. Without these, R8 generates a method that is too large for
        // its own limit with this many fields.
        @Override public boolean equals(Object other) { return this == other; }

        @Override public int hashCode() { return System.identityHashCode(this); }

        @Override public String toString() { return "Snapshot " + revision; }

        public int selectedRow() {
            for (int i = 0; i < rows.size(); i++) if (rows.get(i).id().equals(selectedId)) return i;
            return -1;
        }
    }

    private record Kind(String key, String group, Supplier<RocketComponent> create, boolean body) {}

    /** Desktop ComponentAddButtons, without stages/boosters/pods (multi-stage is out of scope), in the app's own groups. */
    private static final List<Kind> KINDS = List.of(
            new Kind("Nosecone", "Bodycompandfinsets", NoseCone::new, true),
            new Kind("Bodytube", "Bodycompandfinsets", BodyTube::new, true),
            new Kind("Transition", "Bodycompandfinsets", Transition::new, true),
            new Kind("Launchlug", "Bodycompandfinsets", LaunchLug::new, false),
            new Kind("RailButton", "Bodycompandfinsets", RailButton::new, false),
            new Kind("Trapezoidal", "Fins", TrapezoidFinSet::new, false),
            new Kind("Elliptical", "Fins", EllipticalFinSet::new, false),
            new Kind("Freeform", "Fins", FreeformFinSet::new, false),
            new Kind("Tubefin", "Fins", TubeFinSet::new, false),
            new Kind("Innertube", "InnerComponent", InnerTube::new, false),
            new Kind("Coupler", "InnerComponent", TubeCoupler::new, false),
            new Kind("Centeringring", "InnerComponent", CenteringRing::new, false),
            new Kind("Bulkhead", "InnerComponent", Bulkhead::new, false),
            new Kind("Engineblock", "InnerComponent", EngineBlock::new, false),
            new Kind("Parachute", "MassComponents", Parachute::new, false),
            new Kind("Streamer", "MassComponents", Streamer::new, false),
            new Kind("Shockcord", "MassComponents", ShockCord::new, false),
            new Kind("MassComponent", "MassComponents", MassComponent::new, false));

    private final OpenRocketDocument document;
    private RocketComponent selected;
    private int revision;

    private DesignSession(OpenRocketDocument document) {
        this.document = document;
    }

    public static DesignSession open(byte[] ork) throws Exception {
        var document = OfflineFlight.load(ork);
        if (document.getSimulationCount() == 0) {
            // A file without a simulation can still be edited and flown: in calm air, as a new design.
            var rocket = document.getRocket();
            var id = rocket.getSelectedConfiguration().getId();
            if (!rocket.containsFlightConfigurationID(id) || id.isDefaultId()) {
                id = new FlightConfigurationId();
                rocket.createFlightConfiguration(id).setAllStages();
                rocket.setSelectedConfiguration(id);
            }
            document.addSimulation(Builder.simulation(document, id));
        }
        return new DesignSession(document);
    }

    /** A new rocket with only a nose cone, which is selected. */
    public static DesignSession blank(String name) throws Exception {
        var session = open(Builder.blank(name));
        for (var c : session.rocket()) if (c instanceof NoseCone) session.selected = c;
        return session;
    }

    /**
     * Adds a part where it normally belongs and in proportion to the rocket (see {@link Builder}),
     * as one undo step, and selects it. False when there is nothing to add it to yet.
     */
    public boolean build(String key) {
        for (var kind : KINDS) {
            if (!kind.key.equals(key)) continue;
            var part = kind.create.get();
            var place = Builder.place(rocket(), selected, part);
            if (place == null) return false;
            document.addUndoPosition("Add " + part.getComponentName());
            if (place.index() < 0) place.parent().addChild(part); else place.parent().addChild(part, place.index());
            Builder.size(rocket(), part);
            selected = part;
            revision++;
            return true;
        }
        throw new IllegalArgumentException("Unknown component " + key);
    }

    /** Adds a motor tube that fits the chosen motor, with the motor in it, as one undo step. */
    public boolean buildMotor(String digest, double delay) {
        var motor = MotorChooser.motor(digest);
        if (motor == null) throw new IllegalArgumentException("Unknown motor " + digest);
        var tube = new InnerTube();
        var place = Builder.place(rocket(), selected, tube);
        if (place == null || motor.getDiameter() > Builder.motorRoom(rocket(), selected) + 1e-6) return false;
        document.addUndoPosition("Add motor");
        place.parent().addChild(tube);
        Builder.motorTube(tube, motor.getDiameter(), motor.getLength());
        Builder.install(tube, OfflineFlight.configuration(document).getId(), motor, delay);
        selected = tube;
        revision++;
        return true;
    }

    public Rocket rocket() { return document.getRocket(); }

    public byte[] export() throws IOException { return OfflineFlight.export(document); }

    /** Translated text from the bundled OpenRocket l10n files (same keys as the desktop). */
    static String text(String key) {
        var translator = Application.getTranslator();
        // The desktop's missing-key handler needs an exception handler that this app does not have.
        if (!translator.checkIfKeyExists(key)) return key;
        return translator.get(key).replaceAll("<[^>]*>", "").replace('\n', ' ').trim(); // some labels are Swing HTML
    }

    /** Desktop component icon (ComponentIcons, UITheme.getComponentIcon…); mass types share one icon here. */
    static String icon(RocketComponent c) {
        if (c instanceof NoseCone) return "nosecone"; // a nose cone is also a transition
        if (c instanceof Transition) return "transition";
        if (c instanceof BodyTube) return "bodytube";
        if (c instanceof TrapezoidFinSet) return "trapezoidfin";
        if (c instanceof EllipticalFinSet) return "ellipticalfin";
        if (c instanceof FreeformFinSet) return "freeformfin";
        if (c instanceof TubeFinSet) return "tubefin";
        if (c instanceof RailButton) return "railbutton";
        if (c instanceof LaunchLug) return "launchlug";
        if (c instanceof InnerTube) return "innertube";
        if (c instanceof EngineBlock) return "engineblock";
        if (c instanceof TubeCoupler) return "tubecoupler";
        if (c instanceof CenteringRing) return "centeringring";
        if (c instanceof Bulkhead) return "bulkhead";
        if (c instanceof Parachute) return "parachute";
        if (c instanceof Streamer) return "streamer";
        if (c instanceof ShockCord) return "shockcord";
        if (c instanceof MassComponent) return "mass";
        return "stage"; // rocket, stages, boosters and pods
    }

    // ---- Selection

    public RocketComponent selected() { return selected; }

    public void select(String id) {
        selected = id == null ? null : find(id);
    }

    private RocketComponent find(String id) {
        for (RocketComponent c : rocket()) if (c.getID().toString().equals(id)) return c;
        return null;
    }

    // ---- Add (ComponentButton / BodyComponentButton)

    private static boolean addable(Kind kind, RocketComponent c) {
        if (c == null) return false;
        Class<? extends RocketComponent> type = kind.create.get().getClass();
        if (c.isCompatible(type)) return true;
        return kind.body && c instanceof BodyComponent;
    }

    /**
     * Adds a new component of {@code key} at the desktop position: inside the selection when it
     * accepts that type, otherwise (body components) right after the selected body component.
     * The desktop asks "between or at the end" for the latter; here it is always "after the
     * selection", which equals "at the end" when the selection is last. Selects the new component.
     */
    public boolean add(String key) {
        Kind kind = null;
        for (var k : KINDS) if (k.key.equals(key)) kind = k;
        if (kind == null) throw new IllegalArgumentException("Unknown component " + key);
        if (!addable(kind, selected)) return false;
        RocketComponent component = kind.create.get();
        RocketComponent parent;
        Integer index = null;
        if (selected.isCompatible(component.getClass())) {
            parent = selected;
        } else {
            parent = selected.getParent();
            index = parent.getChildPosition(selected) + 1;
        }
        document.addUndoPosition("Add " + component.getComponentName());
        if (index == null) parent.addChild(component); else parent.addChild(component, index);
        selected = component;
        revision++;
        return true;
    }

    // ---- Delete (RocketActions.isDeletable / delete)

    public static boolean deletable(RocketComponent c) {
        if (c == null || c.getParent() == null) return false;
        if (c instanceof Rocket) return false;
        return !(c instanceof AxialStage) || c instanceof ParallelStage || c.getParent().getChildCount() != 1;
    }

    /** Deletes the selection; the next sibling, else the previous one, else the parent is selected. */
    public boolean delete() {
        if (!deletable(selected)) return false;
        RocketComponent parent = selected.getParent();
        int position = parent.getChildPosition(selected);
        document.addUndoPosition("Delete " + selected.getComponentName());
        parent.removeChild(selected);
        int count = parent.getChildCount();
        selected = count == 0 ? parent : parent.getChild(Math.min(position, count - 1));
        revision++;
        return true;
    }

    // ---- Move (RocketActions.MoveUpAction / MoveDownAction)

    public boolean canMoveUp() {
        return selected != null && selected.getParent() != null && selected.getParent().getChildPosition(selected) > 0;
    }

    public boolean canMoveDown() {
        if (selected == null || selected.getParent() == null) return false;
        var parent = selected.getParent();
        return parent.getChildPosition(selected) < parent.getChildCount() - 1;
    }

    public boolean moveUp() { return move(-1); }

    public boolean moveDown() { return move(1); }

    private boolean move(int step) {
        if (step < 0 ? !canMoveUp() : !canMoveDown()) return false;
        var parent = selected.getParent();
        document.addUndoPosition("Move " + selected.getComponentName());
        parent.moveChild(selected, parent.getChildPosition(selected) + step);
        revision++;
        return true;
    }

    // ---- Undo / redo (OpenRocketDocument); components are restored as copies, so reselect by id.

    public boolean undo() { return history(true); }

    public boolean redo() { return history(false); }

    private boolean history(boolean back) {
        if (back ? !document.isUndoAvailable() : !document.isRedoAvailable()) return false;
        String id = selected == null ? null : selected.getID().toString();
        if (back) document.undo(); else document.redo();
        select(id);
        revision++;
        return true;
    }

    // ---- Snapshot for the UI

    public Snapshot snapshot() {
        var rows = new ArrayList<Row>();
        var iterator = rocket().iterator(true);
        while (iterator.hasNext()) {
            RocketComponent c = iterator.next();
            int depth = 0;
            for (var p = c.getParent(); p != null; p = p.getParent()) depth++;
            rows.add(new Row(c.getID().toString(), c.getName(), c.getComponentName(), depth, icon(c), size(c), mass(c)));
        }
        if (selected != null && find(selected.getID().toString()) == null) selected = null;
        var options = new ArrayList<AddOption>();
        for (var kind : KINDS) {
            String group = switch (kind.group) {
                case "Bodycompandfinsets" -> Lang.tr("Outside parts", "바깥 부품");
                case "Fins" -> Lang.tr("Fins", "날개");
                case "InnerComponent" -> Lang.tr("Inside parts", "안쪽 부품");
                default -> Lang.tr("Recovery and mass", "회수 장치와 질량 부품");
            };
            options.add(new AddOption(kind.key, group,
                    text("compaddbuttons." + kind.key), addable(kind, selected), icon(kind.create.get()),
                    place(kind)));
        }
        return new Snapshot(List.copyOf(rows), selected == null ? null : selected.getID().toString(), OfflineFlight.figure(document),
                List.copyOf(options), deletable(selected), canMoveUp(), canMoveDown(),
                document.isUndoAvailable(), document.isRedoAvailable(), revision, ComponentFields.fields(selected),
                takeFieldError(), motorState(selected),
                options() == null ? List.of() : ComponentFields.conditions(options()), mounts(), built(), fin(), Builder.motorRoom(rocket(), selected));
    }

    private String place(Kind kind) {
        var place = Builder.place(rocket(), selected, kind.create.get());
        return place == null ? null : place.parent().getName();
    }

    private static String mm(double meters) { return ComponentFields.format(Math.round(meters * 10000) / 10.0); }

    private static String grams(double kilograms) { return ComponentFields.format(Math.round(kilograms * 100000) / 100.0) + " g"; }

    /** The mass that the simulation uses for the part itself. */
    private static String mass(RocketComponent c) {
        return c instanceof Rocket || c instanceof ComponentAssembly ? "" : grams(c.getMass());
    }

    /** The part's main dimensions for the parts list, in symbols that need no translation. */
    private static String size(RocketComponent c) {
        if (c instanceof FinSet fins) return "× " + fins.getFinCount();
        if (c instanceof TubeFinSet fins) return "× " + fins.getFinCount();
        if (c instanceof Parachute chute) return "Ø " + mm(chute.getDiameter()) + " mm";
        if (c instanceof Streamer strip) return mm(strip.getStripWidth()) + " × " + mm(strip.getStripLength()) + " mm";
        if (c instanceof MassComponent) return "";
        if (c instanceof ShockCord cord) return mm(cord.getCordLength()) + " mm";
        double radius = c instanceof SymmetricComponent s ? Math.max(s.getForeRadius(), s.getAftRadius())
                : c instanceof RingComponent ring ? ring.getOuterRadius() : c instanceof LaunchLug lug ? lug.getOuterRadius() : Double.NaN;
        return radius > 0 ? "Ø " + mm(2 * radius) + " × " + mm(c.getLength()) + " mm" : "";
    }

    private List<Mount> mounts() {
        var mounts = new ArrayList<Mount>();
        for (var c : rocket()) {
            if (c instanceof MotorMount m && m.isMotorMount()) mounts.add(new Mount(c.getID().toString(), c.getName(), motorState(c)));
        }
        return List.copyOf(mounts);
    }

    /** Which building steps are done: step ("nose", "body", "fins", "motor", "recovery") to the part's id. */
    private java.util.Map<String, String> built() {
        var built = new java.util.HashMap<String, String>();
        for (var c : rocket()) {
            String id = c.getID().toString();
            if (c instanceof NoseCone) built.putIfAbsent("nose", id);
            if (c instanceof BodyTube) built.putIfAbsent("body", id);
            if (c instanceof FinSet || c instanceof TubeFinSet) built.putIfAbsent("fins", id);
            if (c instanceof RecoveryDevice) built.putIfAbsent("recovery", id);
            var motor = motorState(c);
            if (motor != null && motor.mount() && motor.digest() != null) built.putIfAbsent("motor", id);
        }
        return java.util.Map.copyOf(built);
    }

    // ---- Outline of the selected freeform fin set (desktop FreeformFinSetConfig)

    private FinShape fin() {
        if (!(selected instanceof FreeformFinSet fins)) return null;
        var points = fins.getFinPoints();
        double[][] shown = new double[points.length][];
        for (int i = 0; i < shown.length; i++) {
            shown[i] = new double[]{(points[i].x - points[0].x) * 1000, (points[i].y - points[0].y) * 1000};
        }
        return new FinShape(fins.getID().toString(), shown, fins.getParent() instanceof BodyTube);
    }

    /**
     * Replaces the outline (mm) as one undo step. OpenRocket ignores an outline that crosses itself,
     * so it is checked first, and again afterwards because the engine moves points out of the body.
     */
    public boolean setFin(double[][] points) {
        fieldError = null;
        if (!(selected instanceof FreeformFinSet fins)) return false;
        String problem = FinShape.problem(points);
        if (problem != null) {
            fieldError = "FinPoints: " + problem;
            return false;
        }
        var wanted = new info.openrocket.core.util.Coordinate[points.length];
        for (int i = 0; i < wanted.length; i++) {
            wanted[i] = new info.openrocket.core.util.Coordinate((points[i][0] - points[0][0]) / 1000, (points[i][1] - points[0][1]) / 1000);
        }
        var old = fins.getFinPoints();
        if (java.util.Arrays.equals(old, wanted)) return false;
        document.addUndoPosition("Modify " + fins.getComponentName());
        fins.setPoints(wanted);
        revision++;
        if (java.util.Arrays.equals(old, fins.getFinPoints())) {
            history(true);
            fieldError = "FinPoints: cross";
            return false;
        }
        return true;
    }

    // ---- Simulation conditions (desktop SimulationConditionsPanel) of the simulation that is flown

    private info.openrocket.core.simulation.SimulationOptions options() {
        int count = document.getSimulationCount();
        return count == 0 ? null : document.getSimulation(count - 1).getOptions();
    }

    /**
     * Changes one launch condition. Like the desktop, these live in the simulation, not in the
     * rocket, so they are not part of the design's undo history.
     */
    public boolean setCondition(String key, String value) {
        fieldError = null;
        var options = options();
        if (options == null) return false;
        for (var field : ComponentFields.conditions(options)) {
            if (field.key().equals(key) && sameValue(field, value)) return false;
        }
        String error = ComponentFields.setCondition(options, key, value, false);
        if (error == null) error = ComponentFields.setCondition(options, key, value, true);
        if (error != null) {
            fieldError = key + ": " + error;
            return false;
        }
        revision++;
        return true;
    }

    // ---- Motor of the selected mount (in the configuration the simulation flies)

    private MotorState motorState(RocketComponent component) {
        if (!(component instanceof MotorMount mount)) return null;
        var id = OfflineFlight.configuration(document).getId();
        var config = mount.getMotorConfig(id);
        var motor = config == null || config.isEmpty() ? null : config.getMotor();
        return new MotorState(mount.isMotorMount(), mount.getMotorMountDiameter(), component.getLength(),
                motor == null ? null : motor.getDigest(),
                motor == null ? null : RocketFigureData.motorName(motor, config.getEjectionDelay()),
                motor instanceof info.openrocket.core.motor.ThrustCurveMotor t ? t.getManufacturer().getSimpleName() : "",
                motor == null ? Double.NaN : config.getEjectionDelay(), motor == null ? "" : grams(motor.getLaunchMass()));
    }

    /** Puts a motor with an ejection delay into the selected mount, making it a motor mount (desktop motor dialog). */
    public boolean setMotor(String digest, double delay) {
        if (!(selected instanceof MotorMount mount)) return false;
        var motor = MotorChooser.motor(digest);
        if (motor == null) throw new IllegalArgumentException("Unknown motor " + digest);
        var id = OfflineFlight.configuration(document).getId();
        document.addUndoPosition("Set motor");
        if (!mount.isMotorMount()) mount.setMotorMount(true);
        var config = new info.openrocket.core.motor.MotorConfiguration(mount, id);
        config.setMotor(motor);
        config.setEjectionDelay(delay);
        mount.setMotorConfig(config, id);
        motorChanged();
        return true;
    }

    /** Removes the motor of the selected mount in the flown configuration (desktop "Remove motor"). */
    public boolean removeMotor() {
        if (!(selected instanceof MotorMount mount)) return false;
        var id = OfflineFlight.configuration(document).getId();
        var config = mount.getMotorConfig(id);
        if (config == null || config.isEmpty()) return false;
        document.addUndoPosition("Remove motor");
        mount.setMotorConfig(null, id);
        motorChanged();
        return true;
    }

    /** As the desktop motor table does after a change: lets the flight configurations refresh their motors. */
    private void motorChanged() {
        selected.fireComponentChangeEvent(info.openrocket.core.rocketcomponent.ComponentChangeEvent.MOTOR_CHANGE);
        revision++;
    }

    private String takeFieldError() {
        String error = fieldError;
        fieldError = null;
        return error;
    }

    // ---- Component settings (desktop configuration dialog fields)

    /** Last error from {@link #set}, shown next to the field; null after a successful change. */
    private String fieldError;

    public String fieldError() { return fieldError; }

    /**
     * Changes one setting of the selection (see {@link ComponentFields#set}). Unchanged values are
     * not recorded; each change is one undo step, as in the desktop dialogs.
     */
    public boolean set(String key, String value) { return set(key, value, false); }

    /** {@code merge}: part of the previous change (a held-down button), so it adds no undo step. */
    public boolean set(String key, String value, boolean merge) {
        fieldError = null;
        if (selected == null) return false;
        for (var field : ComponentFields.fields(selected)) {
            if (field.key().equals(key) && sameValue(field, value)) return false;
        }
        String error = ComponentFields.set(selected, key, value, false);
        if (error != null) {
            fieldError = key + ": " + error;
            return false;
        }
        if (!merge || !document.isUndoAvailable()) document.addUndoPosition("Modify " + selected.getComponentName());
        error = ComponentFields.set(selected, key, value, true);
        if (error != null) fieldError = key + ": " + error;
        revision++;
        return true;
    }

    private static boolean sameValue(ComponentFields.Field field, String value) {
        return switch (field.kind()) {
            case CHOICE -> value.trim().equals(String.valueOf(field.choice()));
            case TOGGLE -> Boolean.parseBoolean(value.trim()) == (field.choice() == 1);
            case TEXT -> value.trim().equals(field.value());
            default -> {
                try {
                    yield Double.parseDouble(value.trim().replace(',', '.')) == Double.parseDouble(field.value());
                } catch (NumberFormatException e) {
                    yield false;
                }
            }
        };
    }
}
