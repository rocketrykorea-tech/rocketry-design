// SPDX-License-Identifier: GPL-3.0-or-later
import info.openrocket.core.startup.Application;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import rocketry.offline.OfflineFlight;
import rocketry.offline.StarterDesign;

public final class PortableSmoke {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.util.prefs.PreferencesFactory", MemoryFactory.class.getName());
        Application.initialize(PortableSmoke.class.getResourceAsStream("/datafiles/thrustcurves/thrustcurves.ser"));

        byte[] source = Files.readAllBytes(Path.of(args[0]));
        var before = OfflineFlight.simulate(source, 42, null);
        var after = OfflineFlight.simulate(source, 42, 0.25);
        var reopened = OfflineFlight.simulate(after.ork(), 42, null);
        if (Math.abs(before.apogeeMeters() - 93.418) > 0.002
                || Math.abs(before.peakSpeedMetersPerSecond() - 55.900) > 0.002
                || Math.abs(before.landingSpeedMetersPerSecond() - 4.692) > 0.002
                || after.landingSpeedMetersPerSecond() >= before.landingSpeedMetersPerSecond()
                || Math.abs(after.landingSpeedMetersPerSecond() - reopened.landingSpeedMetersPerSecond()) > 0.002
                || before.samples().isEmpty() || after.samples().isEmpty()) {
            throw new IllegalStateException("Offline engine regression");
        }
        var starter = OfflineFlight.simulate(StarterDesign.create(), 42, null);
        System.out.println("Mobile self-test (JVM): " + rocketry.offline.SelfTest.run());
        System.out.printf(Locale.ROOT, "New design: %.6f m apogee, %d samples%n",
                starter.apogeeMeters(), starter.samples().size());
        System.out.println("New design view: " + starter.figure().summary);
        System.out.printf(Locale.ROOT, "PASS: apogee %.6f -> %.6f m, landing %.6f -> %.6f -> %.6f m/s%n",
                before.apogeeMeters(), after.apogeeMeters(), before.landingSpeedMetersPerSecond(),
                after.landingSpeedMetersPerSecond(), reopened.landingSpeedMetersPerSecond());
    }
}


