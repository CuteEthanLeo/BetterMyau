package myau.ui;

import myau.Myau;
import myau.module.Module;
import myau.module.modules.GuiModule;
import myau.property.Property;
import myau.property.properties.ModeProperty;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Display language of the click GUI, the HUD module list and the toggle notifications.
 * <p>
 * Only what is drawn is translated. Module, setting and mode names stay English everywhere else
 * (configs, commands, saved GUI state), so switching the language never touches a config. Every
 * lookup falls back to the English text when a table has no entry for it.
 * <p>
 * Tables: {@code /assets/bettermyau/i18n/<code>.lang}, UTF-8, {@code key=value}, {@code #} comments.
 * Keys: {@code module.<Name>}, {@code category.<Name>}, {@code setting.<Module>.<prop>} before
 * {@code setting.<prop>}, {@code mode.<Module>.<prop>.<value>} before {@code mode.<value>}, {@code ui.<id>}.
 */
public final class Lang {
    /** Saved in the config by these names: only append. */
    public static final String[] CODES = {"EN_US", "ZH_CN", "ZH_TW", "JA_JP", "KO_KR", "RU_RU", "ES_ES", "PT_BR", "FR_FR", "DE_DE"};
    /** Each language in its own words, so it can be found from any language. */
    public static final String[] NATIVE = {"English", "简体中文", "繁體中文", "日本語", "한국어", "Русский", "Español", "Português (BR)", "Français", "Deutsch"};

    private static final Map<String, Map<String, String>> TABLES = new HashMap<>();
    private static GuiModule gui;

    private Lang() {
    }

    /** Index into {@link #CODES} of the selected language; 0 (English) until the modules exist. */
    public static int index() {
        try {
            if (gui == null) {
                if (Myau.moduleManager == null) return 0;
                gui = (GuiModule) Myau.moduleManager.modules.get(GuiModule.class);
                if (gui == null) return 0;
            }
            int i = gui.language.getValue();
            return i >= 0 && i < CODES.length ? i : 0;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    public static boolean english() {
        return index() == 0;
    }

    private static Map<String, String> table() {
        int i = index();
        if (i == 0) return null;
        return TABLES.computeIfAbsent(CODES[i], Lang::load);
    }

    private static Map<String, String> load(String code) {
        String file = "/assets/bettermyau/i18n/" + code.toLowerCase(Locale.ROOT) + ".lang";
        Map<String, String> map = new HashMap<>();
        try (InputStream in = Lang.class.getResourceAsStream(file)) {
            if (in == null) {
                Myau.LOGGER.warn("Language table {} is missing", file);
                return Collections.emptyMap();
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isEmpty() && line.charAt(0) == '﻿') line = line.substring(1);
                if (line.isEmpty() || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String value = line.substring(eq + 1).trim();
                if (!value.isEmpty()) map.put(line.substring(0, eq).trim(), value);
            }
        } catch (Exception e) {
            Myau.LOGGER.warn("Could not read language table {}", file, e);
        }
        return map;
    }

    /** The translation of {@code key} in the selected language, or null. */
    public static String get(String key) {
        Map<String, String> t = table();
        return t == null ? null : t.get(key);
    }

    private static String or(String key, String english) {
        String s = get(key);
        return s == null ? english : s;
    }

    // ================================================================ lookups

    public static String module(Module module) {
        return module(module.getName());
    }

    public static String module(String name) {
        return or("module." + name, name);
    }

    public static String category(String name) {
        return or("category." + name, name);
    }

    /** Label of a setting: "range" becomes "Range" in English. */
    public static String setting(Property<?> property) {
        String name = property.getName();
        Map<String, String> t = table();
        if (t != null) {
            Module owner = property.getOwner();
            String s = owner == null ? null : t.get("setting." + owner.getName() + "." + name);
            if (s == null) s = t.get("setting." + name);
            if (s != null) return s;
        }
        return label(name);
    }

    /** Option {@code index} of a mode setting as it is shown. */
    public static String mode(ModeProperty property, int index) {
        String[] values = property.getModes();
        if (index < 0 || index >= values.length) return "";
        Map<String, String> t = table(); // also finds the GUI module for the check below
        // The language list always shows each language in its own words.
        if (gui != null && property == gui.language && index < NATIVE.length) return NATIVE[index];
        String value = values[index];
        if (t == null) return value;
        Module owner = property.getOwner();
        String s = owner == null ? null : t.get("mode." + owner.getName() + "." + property.getName() + "." + value);
        if (s == null) s = t.get("mode." + value);
        return s == null ? value : s;
    }

    /** The current option of a mode setting as it is shown. */
    public static String mode(ModeProperty property) {
        return mode(property, property.getValue());
    }

    /** A word of a module's HUD suffix (mostly a mode name); numbers and the like stay as they are. */
    public static String suffix(String text) {
        return or("mode." + text, text);
    }

    /** Fixed interface text, {@code english} when the table has none. */
    public static String ui(String id, String english) {
        return or("ui." + id, english);
    }

    /** Search: the English name or the shown name contains the lower-cased query. */
    public static boolean matches(Module module, String query) {
        if (query.isEmpty()) return true;
        if (module.getName().toLowerCase(Locale.ROOT).contains(query)) return true;
        String shown = get("module." + module.getName());
        return shown != null && shown.toLowerCase(Locale.ROOT).contains(query);
    }

    /** English label of a setting name: dashes and underscores to spaces, first letter upper case. */
    public static String label(String name) {
        String text = name.replace('-', ' ').replace('_', ' ');
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
