// SPDX-License-Identifier: GPL-3.0-or-later
import info.openrocket.core.startup.Application;
import rocketry.offline.Lang;
import rocketry.offline.SelfTest;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Properties;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * PC check of the app's languages. App texts: every tr("…") in the sources. Engine texts: every key
 * used while the self-test runs, named in the sources, or shown for warnings and aborted flights.
 * Each needs a translation with the same format fields. With an output folder, writes what is missing.
 */
public final class TextCheck {
    private static final Pattern TR = Pattern.compile("\\btr\\(\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern EXAMPLE = Pattern.compile("new Example\\(\"[a-z]+\", \"([^\"]+)\"");
    private static final Pattern KEY = Pattern.compile("\"([A-Za-z][A-Za-z0-9]*(?:\\.[A-Za-z0-9_]+)+)\"");
    private static final Pattern FIELD = Pattern.compile("%[-+0-9.]*[a-zA-Z%]|\\{[^}]*}");

    /** Looked up while the engine loads but never shown by the app (desktop status, 3D export, staging, groups). */
    private static final Pattern HIDDEN = Pattern.compile("^(FlightDataTypeGroup|MaterialGroup|LevelOfDetail|Simulation\\.Status"
            + "|Stage\\.SeparationEvent|TriangulationMethod|Databases\\.materials\\.types|CADataType|CADomainDataType)\\.|^Shape\\..*\\.desc"
            + "|^FlightEvent\\.Type\\.(EXCEPTION|SIM_ABORT|SIM_WARN|TUMBLE)$|^Warning\\.(OBJ_|LISTENERS_AFFECTED|EARLY_SEPARATION|SEPARATION_ORDER|EMPTY_BRANCH)");
    /** Engine entries that were left in English: no native letters in ja/zh/ru, or the same words elsewhere. */
    private static boolean untranslated(String language, String text, String english) {
        if (!english.matches("(?s).*[A-Za-z]{4}.*")) return false;
        if (language.matches("ja|zh-Hans|ru")) return text.chars().noneMatch(c -> c > 0x3ff) && !english.matches("[A-Z0-9 ./-]+");
        return text.equals(english) && english.trim().contains(" ");
    }
    /** Trade names that stay as they are. */
    private static boolean tradeName(String key) {
        return key.matches("material\\.(blue_tube|quantum_tubing|depron_xps|kraft_phenolic|polycarbonate_lexan|ripstop_nylon)");
    }

    private static Properties file(String name) throws Exception {
        var texts = new Properties();
        try (var stream = TextCheck.class.getResourceAsStream("/l10n/" + name)) {
            if (stream != null) texts.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return texts;
    }

    private static TreeSet<String> fields(String text) {
        var found = new TreeSet<String>();
        var matcher = FIELD.matcher(text);
        while (matcher.find()) found.add(matcher.group());
        return found;
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.util.prefs.PreferencesFactory", MemoryFactory.class.getName());
        Lang.use(Lang.of(java.util.Locale.ENGLISH));
        Lang.used = java.util.Collections.synchronizedSet(new TreeSet<>());
        Application.initialize(TextCheck.class.getResourceAsStream("/datafiles/thrustcurves/thrustcurves.ser"));
        SelfTest.run();
        var english = file("messages.properties");
        var needed = new TreeMap<String, String>(); // key or app text -> English
        for (String key : Lang.used) if (english.containsKey(key)) needed.put(key, english.getProperty(key));
        for (String key : english.stringPropertyNames()) {
            if (key.startsWith("Warning.") || key.startsWith("SimulationAbort") || key.startsWith("FlightEvent.Type.")) {
                needed.put(key, english.getProperty(key));
            }
        }
        var appTexts = new TreeSet<String>();
        for (int i = 0; i < 2; i++) {
            try (var paths = Files.list(Path.of(args[i]))) {
                for (var path : paths.filter(p -> p.toString().endsWith(".java")).toList()) {
                    String source = Files.readString(path);
                    var key = KEY.matcher(source);
                    while (key.find()) if (english.containsKey(key.group(1))) needed.put(key.group(1), english.getProperty(key.group(1)));
                    var tr = TR.matcher(source);
                    while (tr.find()) appTexts.add(tr.group(1).strip());
                    var example = EXAMPLE.matcher(source);
                    while (example.find()) appTexts.add(example.group(1));
                }
            }
        }
        needed.entrySet().removeIf(e -> e.getValue().isBlank() || HIDDEN.matcher(e.getKey()).find());
        int engine = needed.size(), problems = 0;
        for (String text : appTexts) needed.put(text, text);
        for (var language : Lang.ALL) {
            if (language.tag().equals("en")) continue;
            var own = file("messages_" + language.file() + ".properties");
            var extra = Lang.extra(language);
            var missing = new ArrayList<String>();
            for (var entry : needed.entrySet()) {
                boolean app = appTexts.contains(entry.getKey());
                if (app && language.tag().equals("ko")) continue; // Korean app texts are in the source
                String text = extra.getOrDefault(entry.getKey(), app ? null : own.getProperty(entry.getKey()));
                if (text == null || text.isBlank() && !entry.getValue().isBlank()) {
                    missing.add(entry.getKey() + "\t" + entry.getValue().replace("\n", "\\n"));
                } else if (!extra.containsKey(entry.getKey()) && !tradeName(entry.getKey()) && untranslated(language.tag(), text, entry.getValue())) {
                    missing.add(entry.getKey() + "\t" + entry.getValue().replace("\n", "\\n") + "\t(still English)");
                } else if (extra.containsKey(entry.getKey()) && !fields(text).equals(fields(entry.getValue()))) {
                    missing.add(entry.getKey() + "\t" + entry.getValue() + "\t(format fields differ: " + text + ")");
                }
            }
            for (String key : extra.keySet()) {
                if (!needed.containsKey(key) && !english.containsKey(key)) missing.add(key + "\t(no longer used)");
            }
            problems += missing.size();
            System.out.println(language.tag() + ": " + missing.size() + " problems");
            if (args.length > 2) Files.write(Path.of(args[2], "missing_" + language.file() + ".txt"), missing);
            else missing.stream().limit(10).forEach(m -> System.out.println("  " + m));
        }
        System.out.println(Lang.ALL.size() + " languages, " + appTexts.size() + " app texts, " + engine + " engine texts");
        if (problems > 0) {
            System.out.println("FAIL texts: " + problems + " problems");
            System.exit(1);
        }
        System.out.println("PASS texts");
        System.exit(0);
    }
}
