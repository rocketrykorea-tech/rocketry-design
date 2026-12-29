// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import info.openrocket.core.document.OpenRocketDocument;
import info.openrocket.core.document.StorageOptions;
import info.openrocket.core.file.GeneralRocketLoader;
import info.openrocket.core.file.openrocket.OpenRocketSaver;
import info.openrocket.core.logging.ErrorSet;
import info.openrocket.core.logging.WarningSet;
import info.openrocket.core.rocketcomponent.Parachute;
import info.openrocket.core.simulation.FlightData;
import info.openrocket.core.simulation.FlightEvent;

import rocketry.figure.RocketFigureData;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static info.openrocket.core.simulation.FlightDataType.TYPE_ALTITUDE;
import static info.openrocket.core.simulation.FlightDataType.TYPE_TIME;
import static info.openrocket.core.simulation.FlightDataType.TYPE_VELOCITY_TOTAL;

/** Local engine boundary for the first single-stage recovery edit. */
public final class OfflineFlight {
    public record Sample(double seconds, double altitudeMeters, double speedMetersPerSecond) {}
    public record Result(double apogeeMeters, double peakSpeedMetersPerSecond,
                         double landingSpeedMetersPerSecond, List<Sample> samples, byte[] ork,
                         RocketFigureData figure, List<Stat> stats, double[] time, List<Series> series,
                         List<Event> events, List<String> warnings) {
        public Series series(String name) {
            for (var s : series) if (s.name().equals(name)) return s;
            return null;
        }
    }

    /** One row of the desktop simulation summary (simulation table columns), in SI display units. */
    public record Stat(String label, double value, String unit) {}

    /** One flight data variable (desktop FlightDataType) over {@link Result#time()}, in its default unit. */
    public record Series(String name, String unit, double[] values) {}

    /** A flight event marked on the plots, named as on the desktop; {@code ejection} ones are marked strongly. */
    public record Event(String label, double time, boolean ejection) {}

    private static final List<FlightEvent.Type> PLOTTED = List.of(FlightEvent.Type.BURNOUT, FlightEvent.Type.APOGEE,
            FlightEvent.Type.EJECTION_CHARGE, FlightEvent.Type.RECOVERY_DEVICE_DEPLOYMENT, FlightEvent.Type.GROUND_HIT);

    private OfflineFlight() {}

    /**
     * Reads an ORK file. The desktop saves them zipped, and the loader then needs a file to look up
     * decals in (they are not used here, so it does not have to exist). Anything that could not be
     * read would be lost when saving again, so such files are refused; a part that only lacks its
     * catalogue entry keeps all its values.
     */
    static OpenRocketDocument load(byte[] ork) throws Exception {
        var loader = new GeneralRocketLoader(new java.io.File("design.ork"));
        var document = loader.load(new ByteArrayInputStream(ork), "design.ork");
        var lost = new ArrayList<String>();
        for (var warning : loader.getWarnings()) {
            if (!warning.toString().startsWith("No matching ComponentPreset")) lost.add(warning.toString());
        }
        if (!lost.isEmpty()) throw new IOException(Lang.tr("Cannot open this ORK: ", "이 ORK를 열 수 없습니다: ") + String.join(", ", lost));
        return document;
    }

    /** Design view only (no simulation): drawing, CG/CP, stability, length and mass. */
    public static RocketFigureData inspect(byte[] ork) throws Exception {
        return figure(load(ork));
    }

    /** The configuration the last simulation flies (its motor), else the rocket's selected one. */
    static RocketFigureData figure(OpenRocketDocument document) {
        return RocketFigureData.of(configuration(document), 0.0);
    }

    /** The flight configuration the last simulation flies, else the rocket's selected one. */
    static info.openrocket.core.rocketcomponent.FlightConfiguration configuration(OpenRocketDocument document) {
        var rocket = document.getRocket();
        if (document.getSimulationCount() > 0) {
            var id = document.getSimulation(document.getSimulationCount() - 1).getFlightConfigurationId();
            if (id != null && rocket.containsFlightConfigurationID(id)) return rocket.getFlightConfiguration(id);
        }
        return rocket.getSelectedConfiguration();
    }

    public static Result simulate(byte[] ork, int seed, Double newParachuteDiameterMeters)
            throws Exception {
        var document = load(ork);
        if (document.getSimulationCount() == 0) {
            throw new IOException(Lang.tr("This design has no flight to calculate.", "시뮬레이션할 비행 설정이 없는 설계입니다."));
        }
        for (int i = 0; i < document.getSimulationCount(); i++) {
            if (!document.getSimulation(i).getSimulationExtensions().isEmpty()) {
                throw new IOException(Lang.tr("Simulation extensions are not supported.", "시뮬레이션 확장 기능은 지원하지 않습니다."));
            }
        }

        if (newParachuteDiameterMeters != null) {
            if (!Double.isFinite(newParachuteDiameterMeters) || newParachuteDiameterMeters <= 0) {
                throw new IllegalArgumentException("Parachute diameter must be positive and finite");
            }
            Parachute parachute = null;
            for (var component : document.getRocket()) {
                if (component instanceof Parachute candidate) {
                    if (parachute != null) {
                        throw new IOException("The recovery edit requires exactly one parachute");
                    }
                    parachute = candidate;
                }
            }
            if (parachute == null) {
                throw new IOException("No parachute to edit");
            }
            parachute.setDiameter(newParachuteDiameterMeters);
        }

        var simulation = document.getSimulation(document.getSimulationCount() - 1);
        simulation.getOptions().setRandomSeed(seed);
        simulation.simulate();
        FlightData flight = simulation.getSimulatedData();
        if (flight == null || flight.getBranchCount() != 1) {
            throw new IOException(Lang.tr("Only single-stage flights are supported: ", "1단 로켓만 지원합니다: ")
                    + (flight == null ? "no flight data" : flight.getBranchCount() + " branches"));
        }
        var abort = flight.getBranch(0).getFirstEvent(FlightEvent.Type.SIM_ABORT);
        if (abort != null) {
            throw new IOException(Lang.tr("Simulation aborted: ", "시뮬레이션이 중단되었습니다: ") + abort.getData());
        }
        if (flight.getBranch(0).getFirstEvent(FlightEvent.Type.GROUND_HIT) == null) {
            throw new IOException(Lang.tr("The simulation ended before landing.", "착지하기 전에 시뮬레이션이 끝났습니다."));
        }

        // Like the desktop, warnings come with the results instead of replacing them.
        var warnings = new ArrayList<String>();
        for (var warning : flight.getWarningSet()) warnings.add(warning.toString());
        var branch = flight.getBranch(0);
        var times = branch.get(TYPE_TIME);
        var altitude = branch.get(TYPE_ALTITUDE);
        var speed = branch.get(TYPE_VELOCITY_TOTAL);
        List<Sample> samples = new ArrayList<>(times.size());
        for (int i = 0; i < times.size(); i++) {
            samples.add(new Sample(times.get(i), altitude.get(i), speed.get(i)));
        }

        double[] time = new double[times.size()];
        for (int i = 0; i < time.length; i++) time[i] = times.get(i);
        var series = new ArrayList<Series>();
        for (var type : branch.getTypes()) {
            if (type == TYPE_TIME) continue;
            var values = branch.get(type);
            if (values == null || values.size() != time.length) continue;
            var unit = type.getUnitGroup().getDefaultUnit();
            double[] shown = new double[time.length];
            boolean any = false;
            for (int i = 0; i < shown.length; i++) {
                shown[i] = unit.toUnit(values.get(i));
                any |= Double.isFinite(shown[i]);
            }
            if (any) series.add(new Series(type.getName(), unit.getUnit().replace("​", "").trim(), shown));
        }
        var stats = List.of(
                new Stat(DesignSession.text("simpanel.col.Apogee"), flight.getMaxAltitude(), "m"),
                new Stat(DesignSession.text("simpanel.col.Maxvelocity"), flight.getMaxVelocity(), "m/s"),
                new Stat(DesignSession.text("simpanel.col.Maxacceleration"), flight.getMaxAcceleration(), "m/s²"),
                new Stat(DesignSession.text("FlightDataType.TYPE_MACH_NUMBER"), flight.getMaxMachNumber(), ""),
                new Stat(DesignSession.text("simpanel.col.Timetoapogee"), flight.getTimeToApogee(), "s"),
                new Stat(DesignSession.text("simpanel.col.Flighttime"), flight.getFlightTime(), "s"),
                new Stat(DesignSession.text("simpanel.col.Groundhitvelocity"), flight.getGroundHitVelocity(), "m/s"),
                new Stat(DesignSession.text("simpanel.col.Velocityoffrod"), flight.getLaunchRodVelocity(), "m/s"),
                new Stat(DesignSession.text("simpanel.col.Velocityatdeploy"), flight.getDeploymentVelocity(), "m/s"),
                new Stat(DesignSession.text("simpanel.col.OptimumCoastTime"), flight.getOptimumDelay(), "s"));
        var events = new ArrayList<Event>();
        for (var event : branch.getEvents()) {
            var type = event.getType();
            if (!PLOTTED.contains(type)) continue;
            boolean ejection = type == FlightEvent.Type.EJECTION_CHARGE || type == FlightEvent.Type.RECOVERY_DEVICE_DEPLOYMENT;
            // Clustered motors, and a parachute that opens with the charge, share one mark.
            boolean marked = events.stream().anyMatch(e -> Math.abs(e.time() - event.getTime()) < 0.05
                    && (e.label().equals(type.toString()) || type == FlightEvent.Type.RECOVERY_DEVICE_DEPLOYMENT && e.ejection()));
            if (!marked) events.add(new Event(type.toString(), event.getTime(), ejection));
        }
        return new Result(flight.getMaxAltitude(), flight.getMaxVelocity(),
                flight.getGroundHitVelocity(), List.copyOf(samples), export(document), figure(document),
                stats, time, List.copyOf(series), List.copyOf(events),
                List.copyOf(warnings));
    }

    static byte[] export(OpenRocketDocument document) throws IOException {
        var output = new ByteArrayOutputStream();
        var options = new StorageOptions();
        options.setSaveSimulationData(true);
        var warnings = new WarningSet();
        var errors = new ErrorSet();
        new OpenRocketSaver().save(output, document, options, warnings, errors);
        if (warnings.size() > 0 || errors.size() > 0) {
            throw new IOException("ORK export reported warnings or errors");
        }
        return output.toByteArray();
    }
}
