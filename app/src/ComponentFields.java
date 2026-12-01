// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import info.openrocket.core.database.Databases;
import info.openrocket.core.material.Material;
import info.openrocket.core.rocketcomponent.*;
import info.openrocket.core.rocketcomponent.position.AxialMethod;
import info.openrocket.core.simulation.SimulationOptions;
import info.openrocket.core.unit.Unit;
import info.openrocket.core.unit.UnitGroup;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The editable settings of one component, following the desktop configuration dialogs
 * (swing/gui/configdialog/*Config.java): the same bean property names as their
 * DoubleModel/BooleanModel/EnumModel/IntegerModel, the same label keys, the same lower bounds and
 * the same "diameter = 2 × radius" multipliers. Values are shown in mm, g, °, g/cm³, s and m.
 * Out of scope: CG/CD overrides, shoulders, fillets, tab position reference, motor-specific deployment overrides, appearance. Fin points: {@link FinShape}.
 */
public final class ComponentFields {
    public enum Kind { TEXT, NUMBER, INTEGER, TOGGLE, CHOICE, HEADER, INFO }

    /** One field as shown; INFO is read-only. {@code value} is display text; for CHOICE, {@code choice} indexes {@code choices}. */
    public record Field(String key, String label, Kind kind, String unit, String value, List<String> choices, int choice) {}

    private enum U {
        LENGTH(UnitGroup.UNITS_LENGTH, "mm"), MASS(UnitGroup.UNITS_MASS, "g"), ANGLE(UnitGroup.UNITS_ANGLE, null),
        DENSITY(UnitGroup.UNITS_DENSITY_BULK, "g/cm³"),
        SURFACE(UnitGroup.UNITS_DENSITY_SURFACE, "g/m²"), LINE(UnitGroup.UNITS_DENSITY_LINE, "g/m"), DISTANCE(UnitGroup.UNITS_DISTANCE, "m"),
        TIME(UnitGroup.UNITS_SHORT_TIME, "s"), COEFFICIENT(UnitGroup.UNITS_COEFFICIENT, null),
        SHAPE(UnitGroup.UNITS_SHAPE_PARAMETER, null), NONE(UnitGroup.UNITS_NONE, null),
        WINDSPEED(UnitGroup.UNITS_WINDSPEED, "m/s"), RELATIVE(UnitGroup.UNITS_RELATIVE, "%"),
        TEMPERATURE(UnitGroup.UNITS_TEMPERATURE, "°C"), PRESSURE(UnitGroup.UNITS_PRESSURE, "mbar"),
        LATITUDE(UnitGroup.UNITS_LATITUDE, null), LONGITUDE(UnitGroup.UNITS_LONGITUDE, null);

        final UnitGroup group;
        final String name;

        U(UnitGroup group, String name) {
            this.group = group;
            this.name = name;
        }

        Unit unit() {
            if (name != null) for (Unit u : group.getUnits()) if (u.getUnit().equals(name)) return u;
            return group.getDefaultUnit();
        }
    }

    /** Where a property lives: the component, its default deployment, the simulation options or their average wind. */
    private static final int COMPONENT = 0, DEPLOY = 1, OPTIONS = 2, WIND = 3, HEADER = 4, INFO = 5;

    /** {@code prop} is the desktop bean name on the object chosen by {@code target}. */
    private record Spec(String prop, String label, U unit, double multiplier, double min, double max, int target) {}

    private static Spec n(String prop, String label, U unit) { return new Spec(prop, label, unit, 1, 0, Double.POSITIVE_INFINITY, COMPONENT); }
    private static Spec d(String prop, String label) { return new Spec(prop, label, U.LENGTH, 2, 0, Double.POSITIVE_INFINITY, COMPONENT); }
    private static Spec any(String prop, String label, U unit) { return new Spec(prop, label, unit, 1, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, COMPONENT); }
    private static Spec range(String prop, String label, U unit, double min, double max) { return new Spec(prop, label, unit, 1, min, max, COMPONENT); }
    private static Spec other(String prop, String label) { return new Spec(prop, label, U.NONE, 1, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, COMPONENT); }
    private static Spec deploy(String prop, String label, U unit) { return new Spec(prop, label, unit, 1, 0, Double.POSITIVE_INFINITY, DEPLOY); }

    private static Spec info(String prop, String label) { return new Spec(prop, label, U.NONE, 1, 0, 0, INFO); }

    private static final String MATERIAL = "Material", LINE_MATERIAL = "LineMaterial", NAME = "Name", DENSITY = "Density";
    private static final String CALCULATED = "CalculatedMass", OVERRIDDEN = "MassOverridden", OVERRIDDEN_BY = "MassOverriddenBy";

    private ComponentFields() {}

    /** The dialog's settings, each material's density below it, and the mass (desktop Override tab). */
    private static List<Spec> specs(RocketComponent c) {
        var result = new ArrayList<Spec>();
        boolean mass = false;
        for (Spec spec : dialog(c)) {
            if (spec.prop.equals("AxialMethod") && !mass) {
                mass(result, c);
                mass = true;
            }
            result.add(spec);
            if (spec.prop.equals(MATERIAL) || spec.prop.equals(LINE_MATERIAL)) {
                result.add(info(spec.prop + DENSITY, "custmatdlg.lbl.Materialdensity"));
            }
            if (spec.prop.equals(MATERIAL)) {
                mass(result, c);
                mass = true;
            }
        }
        if (!mass) mass(result, c);
        return result;
    }

    private static void mass(List<Spec> s, RocketComponent c) {
        if (c instanceof Rocket || c instanceof ComponentAssembly) return;
        if (c.getMassOverriddenBy() != null) s.add(info(OVERRIDDEN_BY, "RocketCompCfg.lbl.MassOverriddenBy"));
        if (c instanceof MassComponent && !c.isMassOverridden()) return; // its own mass is already typed in
        s.add(info(CALCULATED, "RocketCompCfg.lbl.Componentmass"));
        s.add(other(OVERRIDDEN, "RocketCompCfg.checkbox.Overridemass"));
        if (!c.isMassOverridden()) return;
        s.add(n("OverrideMass", "RocketCompCfg.lbl.Mass", U.MASS));
        if (c.getChildCount() > 0) s.add(other("SubcomponentsOverriddenMass", "RocketCompCfg.checkbox.OverrideSubcomponents"));
    }

    /** Desktop dialog order for the component's class. */
    private static List<Spec> dialog(RocketComponent c) {
        var s = new ArrayList<Spec>();
        s.add(other(NAME, "RocketCompCfg.lbl.Componentname"));
        if (c instanceof NoseCone) {
            s.add(other("ShapeType", "NoseConeCfg.lbl.Noseconeshape"));
            s.add(range("ShapeParameter", "NoseConeCfg.lbl.Shapeparam", U.SHAPE, 0, 1));
            s.add(n("Length", "NoseConeCfg.lbl.Noseconelength", U.LENGTH));
            s.add(d("BaseRadius", "NoseConeCfg.lbl.Basediam"));
            s.add(other("BaseRadiusAutomatic", "NoseConeCfg.checkbox.Automatic"));
            s.add(n("Thickness", "NoseConeCfg.lbl.Wallthickness", U.LENGTH));
            s.add(other("Filled", "NoseConeCfg.checkbox.Filled"));
            s.add(other(MATERIAL, "MaterialPanel.lbl.ComponentMaterial"));
        } else if (c instanceof Transition) {
            s.add(other("ShapeType", "TransitionCfg.lbl.Transitionshape"));
            s.add(other("Clipped", "TransitionCfg.checkbox.Clipped"));
            s.add(range("ShapeParameter", "TransitionCfg.lbl.Shapeparam", U.SHAPE, 0, 1));
            s.add(n("Length", "TransitionCfg.lbl.Transitionlength", U.LENGTH));
            s.add(d("ForeRadius", "TransitionCfg.lbl.Forediam"));
            s.add(other("ForeRadiusAutomatic", "TransitionCfg.checkbox.Automatic"));
            s.add(d("AftRadius", "TransitionCfg.lbl.Aftdiam"));
            s.add(other("AftRadiusAutomatic", "TransitionCfg.checkbox.Automatic"));
            s.add(n("Thickness", "TransitionCfg.lbl.Wallthickness", U.LENGTH));
            s.add(other("Filled", "TransitionCfg.checkbox.Filled"));
            s.add(other(MATERIAL, "MaterialPanel.lbl.ComponentMaterial"));
        } else if (c instanceof BodyTube) {
            s.add(n("Length", "BodyTubecfg.lbl.Bodytubelength", U.LENGTH));
            s.add(d("OuterRadius", "BodyTubecfg.lbl.Outerdiameter"));
            s.add(other("OuterRadiusAutomatic", "BodyTubecfg.checkbox.Automatic"));
            s.add(d("InnerRadius", "BodyTubecfg.lbl.Innerdiameter"));
            s.add(n("Thickness", "BodyTubecfg.lbl.Wallthickness", U.LENGTH));
            s.add(other("Filled", "BodyTubecfg.checkbox.Filled"));
            s.add(other(MATERIAL, "MaterialPanel.lbl.ComponentMaterial"));
            motorMount(s);
        } else if (c instanceof TrapezoidFinSet) {
            s.add(range("FinCount", "TrapezoidFinSetCfg.lbl.Nbroffins", U.NONE, 1, 8));
            s.add(range("CantAngle", "TrapezoidFinSetCfg.lbl.Fincant", U.ANGLE, -FinSet.MAX_CANT_RADIANS, FinSet.MAX_CANT_RADIANS));
            s.add(n("RootChord", "TrapezoidFinSetCfg.lbl.Rootchord", U.LENGTH));
            s.add(n("TipChord", "TrapezoidFinSetCfg.lbl.Tipchord", U.LENGTH));
            s.add(n("Height", "TrapezoidFinSetCfg.lbl.Height", U.LENGTH));
            s.add(any("Sweep", "TrapezoidFinSetCfg.lbl.Sweeplength", U.LENGTH));
            s.add(any("SweepAngle", "TrapezoidFinSetCfg.lbl.Sweepangle", U.ANGLE));
            finCommon(s, "TrapezoidFinSetCfg.lbl.FincrossSection", "TrapezoidFinSetCfg.lbl.Thickness");
        } else if (c instanceof EllipticalFinSet) {
            s.add(range("FinCount", "EllipticalFinSetCfg.Nbroffins", U.NONE, 1, 8));
            s.add(range("CantAngle", "EllipticalFinSetCfg.Fincant", U.ANGLE, -FinSet.MAX_CANT_RADIANS, FinSet.MAX_CANT_RADIANS));
            s.add(n("Length", "EllipticalFinSetCfg.Rootchord", U.LENGTH));
            s.add(n("Height", "EllipticalFinSetCfg.Height", U.LENGTH));
            finCommon(s, "EllipticalFinSetCfg.FincrossSection", "EllipticalFinSetCfg.Thickness");
        } else if (c instanceof FreeformFinSet) {
            s.add(range("FinCount", "TrapezoidFinSetCfg.lbl.Nbroffins", U.NONE, 1, 8));
            s.add(range("CantAngle", "TrapezoidFinSetCfg.lbl.Fincant", U.ANGLE, -FinSet.MAX_CANT_RADIANS, FinSet.MAX_CANT_RADIANS));
            finCommon(s, "TrapezoidFinSetCfg.lbl.FincrossSection", "TrapezoidFinSetCfg.lbl.Thickness");
        } else if (c instanceof TubeFinSet) {
            s.add(range("FinCount", "TubeFinSetCfg.lbl.Nbroffins", U.NONE, 1, 8));
            s.add(n("Length", "TubeFinSetCfg.lbl.Length", U.LENGTH));
            s.add(d("OuterRadius", "TubeFinSetCfg.lbl.Outerdiam"));
            s.add(d("InnerRadius", "TubeFinSetCfg.lbl.Innerdiam"));
            s.add(n("Thickness", "TubeFinSetCfg.lbl.Thickness", U.LENGTH));
            s.add(any("BaseRotation", "TubeFinSetCfg.lbl.Finrotation", U.ANGLE));
            s.add(other(MATERIAL, "MaterialPanel.lbl.ComponentMaterial"));
        } else if (c instanceof LaunchLug) {
            s.add(n("Length", "LaunchLugCfg.lbl.Length", U.LENGTH));
            s.add(d("OuterRadius", "LaunchLugCfg.lbl.Outerdiam"));
            s.add(d("InnerRadius", "LaunchLugCfg.lbl.Innerdiam"));
            s.add(n("Thickness", "LaunchLugCfg.lbl.Thickness", U.LENGTH));
            s.add(range("AngleOffset", "LaunchLugCfg.lbl.Angle", U.ANGLE, -Math.PI, Math.PI));
            s.add(other(MATERIAL, "MaterialPanel.lbl.ComponentMaterial"));
        } else if (c instanceof RailButton) {
            s.add(n("OuterDiameter", "RailBtnCfg.lbl.OuterDiam", U.LENGTH));
            s.add(n("InnerDiameter", "RailBtnCfg.lbl.InnerDiam", U.LENGTH));
            s.add(n("BaseHeight", "RailBtnCfg.lbl.BaseHeight", U.LENGTH));
            s.add(n("FlangeHeight", "RailBtnCfg.lbl.FlangeHeight", U.LENGTH));
            s.add(n("TotalHeight", "RailBtnCfg.lbl.TotalHeight", U.LENGTH));
            s.add(n("ScrewHeight", "RailBtnCfg.lbl.ScrewHeight", U.LENGTH));
            s.add(range("AngleOffset", "RailBtnCfg.lbl.Angle", U.ANGLE, -Math.PI, Math.PI));
            s.add(other(MATERIAL, "MaterialPanel.lbl.ComponentMaterial"));
        } else if (c instanceof RingComponent) {
            // InnerTube, TubeCoupler, CenteringRing, Bulkhead, EngineBlock (ThicknessRingComponentConfig etc.)
            s.add(n("Length", "ThicknessRingCompCfg.tab.Length", U.LENGTH));
            s.add(d("OuterRadius", "ThicknessRingCompCfg.tab.Outerdiam"));
            if (!(c instanceof InnerTube)) s.add(other("OuterRadiusAutomatic", "ringcompcfg.Automatic"));
            if (!(c instanceof Bulkhead)) {
                s.add(d("InnerRadius", "ThicknessRingCompCfg.tab.Innerdiam"));
                if (c instanceof CenteringRing) s.add(other("InnerRadiusAutomatic", "ringcompcfg.Automatic"));
                if (!(c instanceof CenteringRing)) s.add(n("Thickness", "ThicknessRingCompCfg.tab.Wallthickness", U.LENGTH));
            }
            s.add(other(MATERIAL, "MaterialPanel.lbl.ComponentMaterial"));
            if (c instanceof InnerTube) motorMount(s);
        } else if (c instanceof MassComponent) {
            s.add(other("MassComponentType", "MassComponentCfg.lbl.type"));
            s.add(n("ComponentMass", "MassComponentCfg.lbl.Mass", U.MASS));
            s.add(n("Density", "MassComponentCfg.lbl.Density", U.DENSITY));
            s.add(n("Length", "MassComponentCfg.lbl.Length", U.LENGTH));
            s.add(d("Radius", "MassComponentCfg.lbl.Diameter"));
            s.add(n("RadialPosition", "MassComponentCfg.lbl.Radialdistance", U.LENGTH));
            s.add(any("RadialDirection", "MassComponentCfg.lbl.Radialdirection", U.ANGLE));
        } else if (c instanceof Parachute) {
            s.add(n("Diameter", "ParachuteCfg.lbl.Diameter", U.LENGTH));
            s.add(other(MATERIAL, "ParachuteCfg.lbl.Material"));
            s.add(n("CD", "ParachuteCfg.lbl.longA1", U.COEFFICIENT));
            s.add(range("LineCount", "ParachuteCfg.lbl.Numberoflines", U.NONE, 0, Double.POSITIVE_INFINITY));
            s.add(n("LineLength", "ParachuteCfg.lbl.Linelength", U.LENGTH));
            s.add(other("LineMaterial", "ParachuteCfg.lbl.Material"));
            s.add(n("Length", "ParachuteCfg.lbl.Packedlength", U.LENGTH));
            s.add(d("Radius", "ParachuteCfg.lbl.Packeddiam"));
            recovery(s, "ParachuteCfg.lbl.");
        } else if (c instanceof Streamer) {
            s.add(n("StripLength", "StreamerCfg.lbl.Striplength", U.LENGTH));
            s.add(n("StripWidth", "StreamerCfg.lbl.Stripwidth", U.LENGTH));
            s.add(other(MATERIAL, "StreamerCfg.lbl.Material"));
            s.add(n("CD", "StreamerCfg.lbl.longA1", U.COEFFICIENT));
            s.add(n("Length", "StreamerCfg.lbl.Packedlength", U.LENGTH));
            s.add(d("Radius", "StreamerCfg.lbl.Packeddiam"));
            recovery(s, "StreamerCfg.lbl.");
        } else if (c instanceof ShockCord) {
            s.add(n("CordLength", "ShockCordCfg.lbl.Shockcordlength", U.LENGTH));
            s.add(other(MATERIAL, "MaterialPanel.lbl.ComponentMaterial"));
            s.add(n("Length", "ShockCordCfg.lbl.Packedlength", U.LENGTH));
            s.add(d("Radius", "ShockCordCfg.lbl.Packeddiam"));
        }
        // Placement (desktop PlacementPanel) for parts positioned inside or on a body component.
        if (!(c instanceof BodyComponent) && !(c instanceof ComponentAssembly) && !(c instanceof Rocket)) {
            s.add(other("AxialMethod", "PlacementPanel.lbl.PosRelativeTo"));
            s.add(any("AxialOffset", "PlacementPanel.lbl.plus", U.LENGTH));
        }
        return s;
    }

    /** Desktop MotorConfig tab: "This component is a motor mount" and motor overhang. */
    private static void motorMount(List<Spec> s) {
        s.add(other("MotorMount", "MotorCfg.checkbox.compmotormount"));
        s.add(any("MotorOverhang", "MotorCfg.lbl.Motoroverhang", U.LENGTH));
    }

    private static void finCommon(List<Spec> s, String crossSection, String thickness) {
        s.add(other("CrossSection", crossSection));
        s.add(n("Thickness", thickness, U.LENGTH));
        s.add(any("BaseRotation", "FinSetCfg.lbl.FinRotation", U.ANGLE));
        s.add(other(MATERIAL, "MaterialPanel.lbl.ComponentMaterial"));
        s.add(n("TabLength", "FinSetConfig.lbl.Tablength", U.LENGTH));
        s.add(n("TabHeight", "FinSetConfig.lbl.Tabheight", U.LENGTH));
        s.add(any("TabOffset", "FinSetConfig.lbl.Tabposition", U.LENGTH));
    }

    private static void recovery(List<Spec> s, String prefix) {
        s.add(new Spec("DeployEvent", prefix + "Deploysat", U.NONE, 1, 0, 0, DEPLOY));
        s.add(deploy("DeployDelay", prefix + "plusdelay", U.TIME));
        s.add(deploy("DeployAltitude", prefix + "Altitude", U.DISTANCE));
        s.add(n("RadialPosition", prefix + "Radialdistance", U.LENGTH));
        s.add(any("RadialDirection", prefix + "Radialdirection", U.ANGLE));
    }

    // ---- Reading

    static List<Field> fields(RocketComponent c) {
        return c == null ? List.of() : fields(c, specs(c));
    }

    private static List<Field> fields(Object c, List<Spec> specs) {
        var result = new ArrayList<Field>();
        for (Spec spec : specs) {
            try {
                Field field = read(c, spec);
                if (field != null) result.add(field);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // Property absent on this subclass (as the desktop dialog would hide it).
            }
        }
        return List.copyOf(result);
    }

    /** Settings that {@link #fields} would hide or show untranslated; the self-test expects none. */
    static List<String> problems(RocketComponent c) { return problems(c, specs(c)); }

    static List<String> problems(SimulationOptions options) { return problems(options, conditionSpecs()); }

    private static List<String> problems(Object c, List<Spec> specs) {
        var result = new ArrayList<String>();
        for (Spec spec : specs) {
            String name = c.getClass().getSimpleName() + "." + spec.prop;
            if (DesignSession.text(spec.label).equals(spec.label)) result.add(name + ": no text for " + spec.label);
            try {
                read(c, spec);
            } catch (ReflectiveOperationException | RuntimeException e) {
                result.add(name + ": " + e);
            }
        }
        return result;
    }

    private static String label(Spec spec) {
        String text = DesignSession.text(spec.label);
        return text.endsWith(":") || text.endsWith("：") ? text.substring(0, text.length() - 1).trim() : text;
    }

    private static Object target(Object c, Spec spec) {
        return switch (spec.target) {
            case DEPLOY -> ((RecoveryDevice) c).getDeploymentConfigurations().getDefault();
            case WIND -> ((SimulationOptions) c).getAverageWindModel();
            default -> c;
        };
    }

    private static Method getter(Object target, String prop) throws NoSuchMethodException {
        try {
            return target.getClass().getMethod("get" + prop);
        } catch (NoSuchMethodException e) {
            return target.getClass().getMethod("is" + prop);
        }
    }

    private static Method setter(Object target, String prop, Class<?> type) throws NoSuchMethodException {
        for (Method m : target.getClass().getMethods()) {
            if (m.getName().equals("set" + prop) && m.getParameterCount() == 1
                    && m.getParameterTypes()[0].isAssignableFrom(type)) {
                return m;
            }
        }
        throw new NoSuchMethodException("set" + prop);
    }

    private static Field read(Object c, Spec spec) throws ReflectiveOperationException {
        String label = label(spec);
        if (spec.target == HEADER) return new Field(spec.prop, label, Kind.HEADER, "", "", List.of(), 0);
        if (spec.target == INFO) {
            var part = (RocketComponent) c;
            if (spec.prop.equals(OVERRIDDEN_BY)) {
                return new Field(spec.prop, label.replace("%s", part.getMassOverriddenBy().getName()), Kind.INFO, "", "", List.of(), 0);
            }
            if (spec.prop.equals(CALCULATED)) {
                return new Field(spec.prop, label, Kind.INFO, "g", format(Math.round(U.MASS.unit().toUnit(part.getComponentMass()) * 100) / 100.0), List.of(), 0);
            }
            var material = (Material) getter(c, spec.prop.substring(0, spec.prop.length() - DENSITY.length())).invoke(c);
            U unit = switch (material.getType()) {
                case SURFACE -> U.SURFACE;
                case LINE -> U.LINE;
                default -> U.DENSITY;
            };
            return new Field(spec.prop, label, Kind.INFO, unit.name, format(unit.unit().toUnit(material.getDensity())), List.of(), 0);
        }
        if (spec.prop.equals(MATERIAL) || spec.prop.equals(LINE_MATERIAL)) {
            Material current = (Material) getter(c, spec.prop).invoke(c);
            setter(c, spec.prop, Material.class);
            var names = new ArrayList<String>();
            int index = -1;
            for (Material m : materials(current.getType())) {
                if (m.equals(current)) index = names.size();
                names.add(m.getName());
            }
            if (index < 0) {
                index = names.size();
                names.add(current.getName()); // a material from the file, not in the bundled list
            }
            return new Field(spec.prop, label, Kind.CHOICE, "", current.getName(), List.copyOf(names), index);
        }
        Object target = target(c, spec);
        Method get = getter(target, spec.prop);
        Class<?> type = get.getReturnType();
        Object value = get.invoke(target);
        setter(target, spec.prop, type == double.class ? double.class : type == int.class ? int.class
                : type == boolean.class ? boolean.class : type);
        if (spec.prop.equals("AxialMethod")) {
            var names = new ArrayList<String>();
            int index = 0;
            for (int i = 0; i < AxialMethod.axialOffsetMethods.length; i++) {
                if (AxialMethod.axialOffsetMethods[i] == value) index = i;
                names.add(AxialMethod.axialOffsetMethods[i].toString());
            }
            return new Field(spec.prop, label, Kind.CHOICE, "", String.valueOf(value), List.copyOf(names), index);
        }
        if (type.isEnum()) {
            var names = new ArrayList<String>();
            int index = 0;
            Object[] constants = type.getEnumConstants();
            for (int i = 0; i < constants.length; i++) {
                if (constants[i] == value) index = i;
                names.add(constants[i].toString());
            }
            return new Field(spec.prop, label, Kind.CHOICE, "", String.valueOf(value), List.copyOf(names), index);
        }
        if (type == boolean.class) {
            return new Field(spec.prop, label, Kind.TOGGLE, "", String.valueOf(value), List.of(), (Boolean) value ? 1 : 0);
        }
        if (type == String.class) {
            return new Field(spec.prop, label, Kind.TEXT, "", (String) value, List.of(), 0);
        }
        if (type == int.class) {
            return new Field(spec.prop, label, Kind.INTEGER, "", String.valueOf(value), List.of(), 0);
        }
        if (type == double.class) {
            if (spec.prop.equals("ShapeParameter") && c instanceof Transition t && !t.getShapeType().usesParameter()) {
                return null; // desktop disables it; hidden here
            }
            Unit unit = spec.unit.unit();
            double shown = unit.toUnit((Double) value * spec.multiplier);
            return new Field(spec.prop, label, Kind.NUMBER, unit.getUnit().replace("​", "").trim(),
                    format(shown), List.of(), 0);
        }
        return null;
    }

    private static List<Material> materials(Material.Type type) {
        var list = new ArrayList<Material>();
        var database = switch (type) {
            case BULK -> Databases.BULK_MATERIAL;
            case SURFACE -> Databases.SURFACE_MATERIAL;
            case LINE -> Databases.LINE_MATERIAL;
            default -> null;
        };
        if (database != null) for (Material m : database) list.add(m);
        return list;
    }

    static String format(double value) {
        if (!Double.isFinite(value)) return "";
        String text = String.format(Locale.ROOT, "%.4f", value);
        text = text.replaceAll("0+$", "");
        return text.endsWith(".") ? text.substring(0, text.length() - 1) : text;
    }

    // ---- Writing

    /** Applies a text, number, choice index ("0".."n") or toggle ("true"/"false"); returns an error or null. */
    static String set(RocketComponent c, String key, String input, boolean apply) {
        return set(c, specs(c), key, input, apply);
    }

    /** Simulation conditions (desktop SimulationConditionsPanel) of one simulation's options. */
    static List<Field> conditions(SimulationOptions options) {
        return fields(options, conditionSpecs());
    }

    static String setCondition(SimulationOptions options, String key, String input, boolean apply) {
        return set(options, conditionSpecs(), key, input, apply);
    }

    /** What a phone user changes most; everything else is behind "advanced settings". */
    private static final java.util.Set<String> BASIC = java.util.Set.of(
            NAME, MATERIAL, MATERIAL + DENSITY, CALCULATED, OVERRIDDEN, OVERRIDDEN_BY, "OverrideMass",
            "SubcomponentsOverriddenMass", "ShapeType", "Length", "BaseRadius", "OuterRadius", "ForeRadius", "AftRadius", "Thickness",
            "FinCount", "RootChord", "TipChord", "Height", "Sweep", "ComponentMass", "Diameter", "DeployEvent",
            "DeployDelay", "DeployAltitude", "StripLength", "StripWidth", "CordLength", "OuterDiameter", "TotalHeight",
            "AxialMethod", "AxialOffset", "MotorMount",
            "Average", "LaunchAltitude", "LaunchRodLength", "LaunchRodAngle");

    /** The basic fields in order, with only the section headers that still have fields below them. */
    static List<Field> basic(List<Field> fields) {
        var result = new ArrayList<Field>();
        Field header = null;
        for (Field field : fields) {
            if (field.kind() == Kind.HEADER) {
                header = field;
                continue;
            }
            // With a multi-level wind model the average wind has no effect, so its choice must be visible.
            boolean otherWind = field.key().equals("WindModelType") && field.choice() != 0;
            if (!BASIC.contains(field.key()) && !otherWind) continue;
            if (header != null) result.add(header);
            header = null;
            result.add(field);
        }
        return List.copyOf(result);
    }

    private static Spec header(String label) { return new Spec("#" + label, label, U.NONE, 1, 0, 0, HEADER); }
    private static Spec option(String prop, String label, U unit, double min, double max) { return new Spec(prop, label, unit, 1, min, max, OPTIONS); }
    private static Spec wind(String prop, String label, U unit, double min, double max) { return new Spec(prop, label, unit, 1, min, max, WIND); }

    /** Desktop SimulationConditionsPanel order, bounds and units (average wind model fields). */
    private static List<Spec> conditionSpecs() {
        double inf = Double.POSITIVE_INFINITY;
        return List.of(
                header("simedtdlg.lbl.Wind"),
                option("WindModelType", "simedtdlg.lbl.WindModelSelection", U.NONE, 0, 0),
                wind("Average", "simedtdlg.lbl.Averwindspeed", U.WINDSPEED, 0, inf),
                wind("StandardDeviation", "simedtdlg.lbl.Stddeviation", U.WINDSPEED, 0, inf),
                wind("TurbulenceIntensity", "simedtdlg.lbl.Turbulenceintensity", U.RELATIVE, 0, 1),
                wind("Direction", "simedtdlg.lbl.Winddirection", U.ANGLE, 0, 2 * Math.PI),
                header("simedtdlg.border.Atmoscond"),
                option("ISAAtmosphere", "simedtdlg.checkbox.InterStdAtmosphere", U.NONE, 0, 0),
                option("LaunchTemperature", "simedtdlg.lbl.Temperature", U.TEMPERATURE, 0, inf),
                option("LaunchPressure", "simedtdlg.lbl.Pressure", U.PRESSURE, 0, inf),
                header("simedtdlg.lbl.Launchsite"),
                option("LaunchLatitude", "simedtdlg.lbl.Latitude", U.LATITUDE, -90, 90),
                option("LaunchLongitude", "simedtdlg.lbl.Longitude", U.LONGITUDE, -180, 180),
                option("LaunchAltitude", "simedtdlg.lbl.Altitude", U.DISTANCE, 0,
                        info.openrocket.core.models.atmosphere.ExtendedISAModel.getMaximumAllowedAltitude()),
                header("simedtdlg.border.Launchrod"),
                option("LaunchRodLength", "simedtdlg.lbl.Length", U.DISTANCE, 0, inf),
                option("LaunchIntoWind", "simedtdlg.checkbox.Intowind", U.NONE, 0, 0),
                option("LaunchRodAngle", "simedtdlg.lbl.Angle", U.ANGLE,
                        -SimulationOptions.MAX_LAUNCH_ROD_ANGLE, SimulationOptions.MAX_LAUNCH_ROD_ANGLE),
                option("LaunchRodDirection", "simedtdlg.lbl.Direction", U.ANGLE, 0, 2 * Math.PI));
    }

    private static String set(Object root, List<Spec> specs, String key, String input, boolean apply) {
        Spec spec = null;
        for (Spec s : specs) if (s.prop.equals(key) && s.target != HEADER && s.target != INFO) spec = s;
        if (spec == null) return "Unknown setting " + key;
        try {
            if (key.equals(MATERIAL) || key.equals("LineMaterial")) {
                Object c = root;
                Material current = (Material) getter(root, key).invoke(root);
                var list = materials(current.getType());
                int index = Integer.parseInt(input.trim());
                if (index == list.size()) return null; // the file's own material, unchanged
                apply(apply, setter(root, key, Material.class), root, list.get(index));
                return null;
            }
            Object target = target(root, spec);
            Class<?> type = getter(target, key).getReturnType();
            if (key.equals("AxialMethod")) {
                var method = AxialMethod.axialOffsetMethods[Integer.parseInt(input.trim())];
                if (apply) ((RocketComponent) root).setAxialMethod(method);
                return null;
            }
            if (type.isEnum()) {
                apply(apply, setter(target, key, type), target, type.getEnumConstants()[Integer.parseInt(input.trim())]);
                return null;
            }
            if (type == boolean.class) {
                // Like the desktop, the typed mass starts at the calculated one (the getter copies it).
                if (apply && key.equals(OVERRIDDEN)) ((RocketComponent) target).getOverrideMass();
                apply(apply, setter(target, key, boolean.class), target, Boolean.parseBoolean(input.trim()));
                return null;
            }
            if (type == String.class) {
                String text = input.trim();
                if (text.isEmpty()) return "empty";
                apply(apply, setter(target, key, String.class), target, text);
                return null;
            }
            double number = Double.parseDouble(input.trim().replace(',', '.'));
            if (!Double.isFinite(number)) return "not a number";
            if (type == int.class) {
                if (number != Math.rint(number) || number < spec.min || number > spec.max) {
                    return range(spec, Unit.NOUNIT);
                }
                apply(apply, setter(target, key, int.class), target, (int) number);
                return null;
            }
            Unit unit = spec.unit.unit();
            double si = unit.fromUnit(number) / spec.multiplier;
            if (si < spec.min - 1e-12 || si > spec.max + 1e-12) return range(spec, unit);
            apply(apply, setter(target, key, double.class), target, si);
            return null;
        } catch (NumberFormatException e) {
            return "not a number";
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
    }

    private static void apply(boolean apply, Method setter, Object target, Object value) throws ReflectiveOperationException {
        if (apply) setter.invoke(target, value);
    }

    private static String range(Spec spec, Unit unit) {
        String low = Double.isInfinite(spec.min) ? "" : format(unit.toUnit(spec.min * spec.multiplier));
        String high = Double.isInfinite(spec.max) ? "" : format(unit.toUnit(spec.max * spec.multiplier));
        return "range " + (low.isEmpty() ? "…" : low) + " – " + (high.isEmpty() ? "…" : high);
    }
}
