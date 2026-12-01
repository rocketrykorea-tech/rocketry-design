// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import info.openrocket.core.document.OpenRocketDocumentFactory;
import info.openrocket.core.document.Simulation;
import info.openrocket.core.rocketcomponent.BodyTube;
import info.openrocket.core.rocketcomponent.DeploymentConfiguration.DeployEvent;
import info.openrocket.core.rocketcomponent.FlightConfigurationId;
import info.openrocket.core.rocketcomponent.InnerTube;
import info.openrocket.core.rocketcomponent.LaunchLug;
import info.openrocket.core.motor.MotorConfiguration;
import info.openrocket.core.rocketcomponent.NoseCone;
import info.openrocket.core.rocketcomponent.Parachute;
import info.openrocket.core.rocketcomponent.Transition;
import info.openrocket.core.rocketcomponent.TrapezoidFinSet;
import info.openrocket.core.rocketcomponent.position.AxialMethod;
import info.openrocket.core.startup.Application;

public final class StarterDesign {
    private StarterDesign() {}

    public record Dimensions(double nose, double body, double diameter,
                             double finSpan, double finRoot, double finTip, double chute) {}

    public record MotorChoice(info.openrocket.core.motor.ThrustCurveMotor motor, double delay) {
        @Override public String toString() {
            return motor.getManufacturer().getDisplayName() + " " + motor.getDesignation(delay)
                    + " · " + String.format(java.util.Locale.ROOT, "%.0f N·s", motor.getTotalImpulseEstimate());
        }
    }

    public static java.util.List<MotorChoice> motors() {
        var choices = new java.util.ArrayList<MotorChoice>();
        for (var motor : Application.getThrustCurveMotorSetDatabase().findMotors(null, null, null, null, 0.018, Double.NaN)) {
            if (Math.abs(motor.getDiameter() - 0.018) > 0.0005 || motor.getLength() > 0.085) continue;
            for (double delay : motor.getStandardDelays()) {
                if (Double.isFinite(delay)) choices.add(new MotorChoice(motor, delay));
            }
        }
        choices.sort(java.util.Comparator.comparing(MotorChoice::toString));
        return choices;
    }

    /** Create the reference geometry for the engine regression test. */
    public static byte[] create() throws Exception {
        var matches = Application.getMotorSetDatabase().findMotors(
                "635c2a7fecb9f68483c0a091b3f799c9", null, "WECO Feuerwerk", "A8", 0.018, 0.070);
        if (matches.size() != 1 || !"635c2a7fecb9f68483c0a091b3f799c9".equals(matches.get(0).getDigest())) {
            throw new IllegalStateException("The reference WECO A8 motor is unavailable");
        }
        return create("Starter design", new Dimensions(0.045, 0.155, 0.025, 0.050,
                0.050, 0.025, 0.21), new MotorChoice((info.openrocket.core.motor.ThrustCurveMotor) matches.get(0), 3));
    }

    public static byte[] create(String name, Dimensions size, MotorChoice choice) throws Exception {
        var document = OpenRocketDocumentFactory.createNewRocket();
        var rocket = document.getRocket();
        rocket.setName(name);
        var stage = rocket.getStage(0);
        var nose = new NoseCone(Transition.Shape.OGIVE, size.nose(), size.diameter() / 2);
        nose.setAftRadiusAutomatic(false);
        nose.setThickness(0.0012);
        stage.addChild(nose);
        var body = new BodyTube(size.body(), size.diameter() / 2, 0.0012);
        body.setOuterRadiusAutomatic(false);
        stage.addChild(body);

        var fins = new TrapezoidFinSet();
        fins.setFinCount(3);
        fins.setRootChord(size.finRoot());
        fins.setTipChord(size.finTip());
        fins.setSweep(0.012);
        fins.setHeight(size.finSpan());
        fins.setThickness(0.002);
        body.addChild(fins);
        var mount = new InnerTube();
        mount.setLength(0.085);
        mount.setOuterRadius(0.010);
        mount.setThickness(0.0008);
        mount.setAxialMethod(AxialMethod.BOTTOM);
        body.addChild(mount);
        var lug = new LaunchLug();
        lug.setOuterRadius(0.003);
        lug.setLength(0.030);
        lug.setThickness(0.001);
        body.addChild(lug);
        var parachute = new Parachute();
        parachute.setDiameter(size.chute());
        parachute.setLineLength(0.21);
        parachute.getDeploymentConfigurations().getDefault().setDeployEvent(DeployEvent.APOGEE);
        parachute.setAxialMethod(AxialMethod.TOP);
        parachute.setAxialOffset(0.010);
        body.addChild(parachute);

        var id = new FlightConfigurationId();
        rocket.createFlightConfiguration(id).setAllStages();
        rocket.setSelectedConfiguration(id);
        mount.setMotorMount(true);
        var motor = new MotorConfiguration(mount, id);
        motor.setMotor(choice.motor());
        motor.setEjectionDelay(choice.delay());
        mount.setMotorConfig(motor, id);

        var simulation = new Simulation(document, rocket);
        simulation.setFlightConfigurationId(id);
        var conditions = simulation.getOptions();
        conditions.setWindSpeedAverage(0);
        conditions.setWindSpeedDeviation(0);
        conditions.setLaunchAltitude(0);
        conditions.setLaunchRodLength(1);
        document.addSimulation(simulation);
        return OfflineFlight.export(document);
    }
}


