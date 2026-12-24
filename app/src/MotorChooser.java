// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import info.openrocket.core.database.motor.ThrustCurveMotorSet;
import info.openrocket.core.motor.Motor;
import info.openrocket.core.motor.ThrustCurveMotor;
import info.openrocket.core.startup.Application;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * The bundled motor database with the desktop motor chooser's filters
 * (swing/gui/dialogs/motor/thrustcurve: MotorRowFilter, MotorFilterPanel, ImpulseClass):
 * manufacturer, total impulse class, diameter (with the desktop tolerances and the
 * "limit diameter to the mount" rule) and text search over the shown columns.
 */
public final class MotorChooser {
    /** Desktop ImpulseClass: class letter and its total impulse range (N·s). */
    public static final String[] CLASSES = {"A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M", "N", "O"};
    private static final double[] CLASS_LOW = {-1, 2.5, 5, 10, 20, 40, 80, 160, 320, 640, 1280, 2560, 5120, 10240, 20480};
    private static final double[] CLASS_HIGH = {2.5, 5, 10, 20, 40, 80, 160, 320, 640, 1280, 2560, 5120, 10240, 20480, Double.MAX_VALUE};
    /** Desktop MotorFilterPanel standard diameters: nominal (label) and actual (filter) in metres. */
    public static final double[] DIAMETERS = {0.006, 0.013, 0.018, 0.024, 0.029, 0.032, 0.038, 0.054, 0.075, 0.098};
    private static final double[] ACTUAL = {0.006, 0.013, 0.018, 0.024, 0.029, 0.032, 0.0381, 0.054, 0.0763, 0.0983};

    /**
     * {@code manufacturer}/{@code impulseClass} null = all; {@code diameterIndex} -1 = all, else one
     * standard diameter; {@code mountDiameter} non-null limits the largest diameter to the mount.
     */
    public record Filter(String manufacturer, String impulseClass, int diameterIndex, Double mountDiameter, String search) {}

    /** One motor set (desktop table row); {@code digest} is its first thrust curve. */
    public record Row(String digest, String manufacturer, String designation, String commonName,
                      double diameter, double length, double totalImpulse, String impulseClass, String caseInfo) {}

    /** Details for the chosen set (desktop MotorInformationPanel) and its thrust curve. */
    public record Detail(Row row, double averageThrust, double maxThrust, double burnTime, double launchMass,
                         double burnoutMass, String type, String propellant, List<Double> delays,
                         double[] time, double[] thrust) {}

    private MotorChooser() {}

    private static List<ThrustCurveMotorSet> sets() {
        return Application.getThrustCurveMotorSetDatabase().getMotorSets();
    }

    public static String impulseClass(double totalImpulse) {
        for (int i = 0; i < CLASSES.length; i++) {
            if (totalImpulse > CLASS_LOW[i] && totalImpulse <= CLASS_HIGH[i]) return CLASSES[i];
        }
        return "?";
    }

    public static List<String> manufacturers() {
        var names = new TreeSet<String>();
        for (var set : sets()) names.add(set.getManufacturer().getSimpleName());
        return List.copyOf(names);
    }

    private static Row row(ThrustCurveMotorSet set) {
        ThrustCurveMotor first = set.getMotors().get(0);
        return new Row(first.getDigest(), set.getManufacturer().getSimpleName(),
                set.getDesignation() + (rocketry.figure.RocketFigureData.mini(first) ? "T" : ""),
                set.getCommonName(), set.getDiameter(), set.getLength(), set.getTotalImpulse(),
                impulseClass(set.getTotalImpulse()), set.getCaseInfo() == null ? "" : set.getCaseInfo());
    }

    /** Largest standard diameter that fits the mount (desktop setLimitDiameter). */
    static double fitDiameter(double mountDiameter) {
        int i;
        for (i = 0; i < ACTUAL.length; i++) if (mountDiameter < ACTUAL[i] - 0.0005) break;
        return i == 0 ? 0 : ACTUAL[i - 1];
    }

    public static List<Row> list(Filter filter) {
        var terms = new ArrayList<String>();
        if (filter.search() != null) {
            for (String s : filter.search().toLowerCase(Locale.ROOT).split("\\s+")) if (!s.isBlank()) terms.add(s);
        }
        Double min = filter.diameterIndex() >= 0 ? ACTUAL[filter.diameterIndex()] : null;
        Double max = min;
        if (filter.mountDiameter() != null) {
            double fit = fitDiameter(filter.mountDiameter());
            max = max == null ? fit : Math.min(max, fit);
        }
        var rows = new ArrayList<Row>();
        for (var set : sets()) {
            if (filter.manufacturer() != null && !set.getManufacturer().getSimpleName().equals(filter.manufacturer())) continue;
            // MotorRowFilter.filterBySize tolerances.
            if (min != null && set.getDiameter() <= min - 0.0015) continue;
            if (max != null && set.getDiameter() >= max + 0.0004) continue;
            if (filter.impulseClass() != null && !impulseClass(set.getTotalImpulse()).equals(filter.impulseClass())) continue;
            var row = row(set);
            String text = (row.manufacturer() + " " + row.designation() + " " + row.commonName() + " " + row.caseInfo()
                    + " " + set.getManufacturer().getDisplayName()).toLowerCase(Locale.ROOT);
            // "A3-4T" as printed on the motor: every delay of the set can be searched too.
            var names = new StringBuilder(text);
            for (double delay : set.getDelays()) {
                names.append(' ').append(rocketry.figure.RocketFigureData.motorName(set.getMotors().get(0), delay).toLowerCase(Locale.ROOT));
            }
            if (terms.stream().allMatch(term -> names.indexOf(term) >= 0)) rows.add(row);
        }
        // The default motor comes first whenever the filters include it.
        rows.sort((a, b) -> a.digest().equals(Builder.MOTOR) != b.digest().equals(Builder.MOTOR)
                ? (a.digest().equals(Builder.MOTOR) ? -1 : 1) : a.totalImpulse() != b.totalImpulse() ? Double.compare(a.totalImpulse(), b.totalImpulse())
                : (a.manufacturer() + a.designation()).compareTo(b.manufacturer() + b.designation()));
        return rows;
    }

    public static ThrustCurveMotor motor(String digest) {
        for (var set : sets()) for (var m : set.getMotors()) if (m.getDigest().equals(digest)) return m;
        return null;
    }

    private static ThrustCurveMotorSet setOf(String digest) {
        for (var set : sets()) for (var m : set.getMotors()) if (m.getDigest().equals(digest)) return set;
        return null;
    }

    public static Detail detail(String digest) {
        var set = setOf(digest);
        var m = motor(digest);
        if (set == null || m == null) return null;
        Motor.Type type = m.getMotorType();
        String propellant = m.getPropellantInfo() == null ? "" : m.getPropellantInfo().trim();
        return new Detail(row(set), m.getAverageThrustEstimate(), m.getMaxThrustEstimate(), m.getBurnTimeEstimate(),
                m.getLaunchMass(), m.getBurnoutMass(), typeName(type),
                propellant.equalsIgnoreCase("black powder") ? Lang.tr("Black powder", "흑색 화약") : propellant, List.copyOf(set.getDelays()),
                m.getTimePoints().clone(), m.getThrustPoints().clone());
    }

    /** The engine has these names in English only. */
    private static String typeName(Motor.Type type) {
        if (type == null) return "";
        return switch (type) {
            case SINGLE -> Lang.tr("Single-use", "일회용");
            case RELOAD -> Lang.tr("Reloadable", "재사용 케이스");
            case HYBRID -> Lang.tr("Hybrid", "하이브리드");
            default -> "";
        };
    }

    /** Delay text as on the desktop: seconds, or "P" for a plugged motor. */
    public static String delay(double seconds) {
        if (Double.isInfinite(seconds) || Double.isNaN(seconds)) return "P";
        return ComponentFields.format(seconds);
    }
}
