package com.ypemc.messagesotpenhance;

import android.content.SharedPreferences;

/** A single RemotePreferences value makes a mode/profile change atomic. */
final class Engines {
    static final String GROUP = "languages";
    static final String KEY = "engine.v1";
    static final String DEFAULT = "2fhey";
    static final String NATIVE = "google";
    static final String EXTERNAL = "external:";

    private String active;
    private GrammarExtension rules;

    static String selection(SharedPreferences prefs) {
        return prefs.getString(KEY, DEFAULT);
    }

    static boolean affectsSelection(String key) {
        return key == null || KEY.equals(key);
    }

    static String external(String component, String data) {
        if (component == null || component.isEmpty() || component.length() > 512
                || component.contains("\n")) throw new IllegalArgumentException();
        // Validate the plugin's response before making it visible to another process.
        new GrammarExtension(new PluginRules(data).patterns());
        return EXTERNAL + component + '\n' + data;
    }

    static String component(String value) {
        if (value == null || !value.startsWith(EXTERNAL)) return "";
        int stop = value.indexOf('\n');
        return stop <= EXTERNAL.length() || stop - EXTERNAL.length() > 512
                ? "" : value.substring(EXTERNAL.length(), stop);
    }

    static String name(String selection) {
        if (DEFAULT.equals(selection)) return "2FHey";
        if (!component(selection).isEmpty()) return "plugin";
        return "Google";
    }

    /** The two hosts use the same validated vocabulary but different model formats. */
    static String[] patterns(String selection) {
        if (DEFAULT.equals(selection)) return Languages.patterns();
        if (component(selection).isEmpty()) return null;
        String data = selection.substring(selection.indexOf('\n') + 1);
        return new PluginRules(data).patterns();
    }

    synchronized void select(String selection) {
        if (selection == null) selection = DEFAULT;
        if (selection.equals(active)) return;
        GrammarExtension next = null;
        try {
            String[] patterns = patterns(selection);
            if (patterns != null) next = new GrammarExtension(patterns);
        } catch (IllegalArgumentException ignored) {
            // An unsupported or damaged saved profile must leave the native loader untouched.
        }
        rules = next;
        active = selection;
    }

    synchronized byte[] apply(byte[] nativeConfig) {
        return rules == null ? nativeConfig : rules.extend(nativeConfig);
    }
}
