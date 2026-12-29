// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import info.openrocket.core.l10n.L10N;
import info.openrocket.core.l10n.Translator;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import java.util.Set;

/**
 * The app's seven languages (l10n/texts.tsv also keeps unused Portuguese, Italian and Russian columns). Engine texts come from OpenRocket's own translations; what those lack,
 * and the app's own texts, come from l10n/texts.tsv (key or English text, then one column per
 * language; an empty cell means OpenRocket's translation is used).
 * The engine keeps some translated names from class loading on, so a process uses one language.
 */
public final class Lang {
    /** {@code tag}: Android language tag; {@code locale}: which OpenRocket translation is used. */
    public record Language(String tag, String name, Locale locale) {
        /** Suffix of the language's l10n files. */
        public String file() { return locale.toString(); }
    }

    /** The same list is in mobile/res/xml/languages.xml (Android's per-app language setting). */
    public static final List<Language> ALL = List.of(
            new Language("ko", "한국어", Locale.KOREAN),
            new Language("en", "English", Locale.ENGLISH),
            new Language("ja", "日本語", Locale.JAPANESE),
            new Language("zh-Hans", "简体中文", Locale.SIMPLIFIED_CHINESE),
            new Language("es", "Español", new Locale("es")),
            new Language("fr", "Français", Locale.FRENCH),
            new Language("de", "Deutsch", Locale.GERMAN));

    private static Language current = of(Locale.ENGLISH);
    private static Map<String, String> extra = Map.of();
    /** Engine keys looked up so far; only collected when a check sets this. */
    public static Set<String> used;

    private Lang() {}

    /** The app language for a system locale; English when it is not one of them. */
    public static Language of(Locale locale) {
        Language english = null;
        for (var language : ALL) {
            if (language.locale().getLanguage().equals(locale.getLanguage())) return language;
            if (language.locale() == Locale.ENGLISH) english = language;
        }
        return english;
    }

    /** The language with this tag, or null. */
    public static Language byTag(String tag) {
        for (var language : ALL) if (language.tag().equals(tag)) return language;
        return null;
    }

    public static Language current() { return current; }

    /** Chooses the language; call before the engine is initialized. */
    public static void use(Language language) throws IOException {
        extra = extra(language);
        current = language;
    }

    /** Texts the app adds for {@code language}: none for English, only better engine terms for Korean. */
    public static Map<String, String> extra(Language language) throws IOException {
        var texts = new HashMap<String, String>();
        try (var stream = Lang.class.getResourceAsStream("/l10n/texts.tsv")) {
            if (stream == null) throw new IOException("l10n/texts.tsv is missing");
            var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            int column = List.of(reader.readLine().split("\t")).indexOf(language.file());
            for (String line; column > 0 && (line = reader.readLine()) != null; ) {
                String[] cells = line.split("\t");
                if (cells.length > column && !cells[column].isBlank()) texts.put(cells[0].strip(), cells[column].strip() + (cells[0].equals("Warning.EVENT_AFTER_LANDING") ? " " : ""));
            }
        }
        return texts;
    }

    /** An app text: English and Korean are in the source, the other languages in their files. */
    public static String tr(String english, String korean) {
        if (current.tag().equals("ko")) return korean;
        String text = english.strip(); // spaces around a text are layout, not part of the translation
        return extra.containsKey(text) ? english.replace(text, extra.get(text)) : english;
    }

    /** An app text in another language, given that language's {@link #extra}. */
    static String in(Language language, Map<String, String> texts, String english, String korean) {
        return language.tag().equals("ko") ? korean : texts.getOrDefault(english, english);
    }

    /** Engine translator for the chosen language, without falling back to the phone's language. */
    public static Translator translator() { return translator(current, extra); }

    static Translator translator(Language language, Map<String, String> added) {
        var control = ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES);
        var bundle = ResourceBundle.getBundle("l10n.messages", language.locale(), control);
        var english = ResourceBundle.getBundle("l10n.messages", Locale.ROOT, control);
        return new Translator() {
            @Override public String get(String key) {
                String text = added.get(key);
                if (text == null) text = bundle.getString(key);
                if (used != null) used.add(key);
                return text;
            }

            @Override public String get(String base, String text) {
                try {
                    return get(base + "." + L10N.normalize(text));
                } catch (MissingResourceException e) {
                    return text;
                }
            }

            /** ORK files keep the English names, so texts added by the app are mapped back too. */
            @Override public String getBaseText(String base, String translation) {
                String prefix = base + ".";
                for (String key : bundle.keySet()) {
                    if (key.startsWith(prefix) && translation.equals(added.getOrDefault(key, bundle.getString(key)))) {
                        return english.getString(key);
                    }
                }
                return translation;
            }

            @Override public boolean checkIfKeyExists(String key) {
                return added.containsKey(key) || bundle.containsKey(key);
            }
        };
    }
}
