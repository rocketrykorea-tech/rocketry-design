// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import info.openrocket.core.startup.Application;
import java.nio.file.Files;
import java.util.Locale;

public final class SmokeActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        var label = new TextView(this);
        label.setText("Running local OpenRocket check…");
        setContentView(label);
        new Thread(() -> {
            String report;
            try {
                Application.initialize(getAssets().open("thrustcurves.ser"));
                byte[] input;
                try (var stream = getAssets().open("reference.ork")) {
                    input = stream.readAllBytes();
                }
                var baseline = OfflineFlight.simulate(input, 42, null);
                var edited = OfflineFlight.simulate(input, 42, 0.25);
                var exported = getFilesDir().toPath().resolve("edited.ork");
                Files.write(exported, edited.ork());
                var reopened = OfflineFlight.simulate(Files.readAllBytes(exported), 42, null);
                var starter = OfflineFlight.simulate(StarterDesign.create(), 42, null);
                if (Math.abs(baseline.apogeeMeters() - 93.418) > 0.002
                        || Math.abs(baseline.peakSpeedMetersPerSecond() - 55.900) > 0.002
                        || Math.abs(baseline.landingSpeedMetersPerSecond() - 4.692) > 0.002
                        || edited.landingSpeedMetersPerSecond() >= baseline.landingSpeedMetersPerSecond()
                        || Math.abs(edited.landingSpeedMetersPerSecond() - reopened.landingSpeedMetersPerSecond()) > 0.002
                        || starter.samples().isEmpty()) {
                    throw new IllegalStateException("Comparison failed");
                }
                report = String.format(Locale.ROOT, "PASS: apogee %.6f m, edited and reopened landing %.6f / %.6f m/s, new design %.6f m",
                        baseline.apogeeMeters(), edited.landingSpeedMetersPerSecond(),
                        reopened.landingSpeedMetersPerSecond(), starter.apogeeMeters());
            } catch (Exception | LinkageError ex) {
                Log.e("RocketrySmoke", "Offline check failed", ex);
                report = "FAIL: " + ex;
            }
            String result = report;
            Log.i("RocketrySmoke", result);
            runOnUiThread(() -> label.setText(result));
        }).start();
    }
}
