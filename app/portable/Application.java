// SPDX-License-Identifier: GPL-3.0-or-later
package info.openrocket.core.startup;

import info.openrocket.core.database.ComponentPresetDao;
import info.openrocket.core.database.ComponentPresetDatabase;
import info.openrocket.core.database.motor.ThrustCurveMotorSetDatabase;
import info.openrocket.core.formatting.RocketDescriptor;
import info.openrocket.core.rocketcomponent.FlightConfigurationId;
import info.openrocket.core.rocketcomponent.Rocket;
import info.openrocket.core.l10n.ClassBasedTranslator;
import info.openrocket.core.l10n.ExceptionSuppressingTranslator;
import info.openrocket.core.l10n.Translator;
import info.openrocket.core.motor.ThrustCurveMotor;
import info.openrocket.core.preferences.ApplicationPreferences;
import info.openrocket.core.startup.providers.CoreApplicationPreferencesProvider.CoreApplicationPreferences;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.IOException;
import java.util.List;

/** Android smoke build's service registry. The motor stream must come from bundled assets. */
public final class Application {
    private static final RocketDescriptor descriptor = new RocketDescriptor() {
        public String format(Rocket rocket, FlightConfigurationId id) {
            return rocket.getFlightConfiguration(id).getName();
        }

        public String format(String name, Rocket rocket, FlightConfigurationId id) {
            return name;
        }
    };
    private static ApplicationPreferences preferences;
    private static Translator translator;
    private static ThrustCurveMotorSetDatabase motors;
    private static ComponentPresetDao presets;
    private static ExceptionHandler exceptionHandler;

    private Application() {}

    public static synchronized void initialize(InputStream bundledMotors) throws IOException, ClassNotFoundException {
        if (motors != null) {
            throw new IllegalStateException("Already initialized");
        }
        var database = new ThrustCurveMotorSetDatabase();
        try (var stream = new ObjectInputStream(bundledMotors)) {
            for (Object motor : (List<?>) stream.readObject()) {
                database.addMotor((ThrustCurveMotor) motor);
            }
        }
        preferences = new CoreApplicationPreferences();
        translator = rocketry.offline.Lang.translator();
        presets = new ComponentPresetDatabase();
        motors = database;
    }

    public static boolean useSafetyChecks() { return false; }

    public static Translator getTranslator() {
        return new ExceptionSuppressingTranslator(new ClassBasedTranslator(translator, 1));
    }

    public static RocketDescriptor getRocketDescriptor() { return descriptor; }
    public static ApplicationPreferences getPreferences() { return preferences; }
    public static ExceptionHandler getExceptionHandler() { return exceptionHandler; }
    public static void setExceptionHandler(ExceptionHandler handler) { exceptionHandler = handler; }
    public static info.openrocket.core.database.motor.MotorDatabase getMotorSetDatabase() { return motors; }
    public static ThrustCurveMotorSetDatabase getThrustCurveMotorSetDatabase() { return motors; }
    public static ComponentPresetDao getComponentPresetDao() { return presets; }
}


