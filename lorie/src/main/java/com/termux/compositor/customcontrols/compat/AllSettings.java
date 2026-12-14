package com.termux.compositor.customcontrols.compat;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

/**
 * Minimal replacement for ZalithLauncher's {@code AllSettings}, backed by the
 * default SharedPreferences. Only the keys used by the control editor exist.
 */
public class AllSettings {

    public interface SettingUnit<T> {
        T getValue();
        SettingUnit<T> put(T value);
        void save();
    }

    public static class ObjectSetting<T> implements SettingUnit<T> {
        private final SharedPreferences prefs;
        private final String key;
        private final T defaultValue;
        private final Class<T> type;

        ObjectSetting(SharedPreferences prefs, String key, T defaultValue, Class<T> type) {
            this.prefs = prefs;
            this.key = key;
            this.defaultValue = defaultValue;
            this.type = type;
        }

        @SuppressWarnings("unchecked")
        @Override
        public T getValue() {
            Object value = prefs.getAll().get(key);
            if (value == null) return defaultValue;
            if (type.isInstance(value)) return (T) value;
            if (type == Float.class && value instanceof Number) return (T) Float.valueOf(((Number) value).floatValue());
            if (type == Integer.class && value instanceof Number) return (T) Integer.valueOf(((Number) value).intValue());
            if (type == Boolean.class && value instanceof Boolean) return (T) value;
            if (type == String.class && value instanceof String) return (T) value;
            return defaultValue;
        }

        @Override
        public SettingUnit<T> put(T value) {
            SharedPreferences.Editor editor = prefs.edit();
            if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof String) editor.putString(key, (String) value);
            else editor.putString(key, String.valueOf(value));
            editor.apply();
            return this;
        }

        @Override
        public void save() {
            // put() already persists; kept for API compatibility.
        }
    }

    private static SharedPreferences prefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
    }

    /** Makes sure the preference store is available before any setting is read. */
    public static void init(Context context) {
        if (prefsHolder.prefs == null) {
            prefsHolder.prefs = prefs(context);
        }
    }

    public static SettingUnit<String> getDefaultCtrl() {
        return new ObjectSetting<>(prefsHolder.prefs, "default_ctrl", "", String.class);
    }

    /**
     * Control layout scale, in percent — same unit Yukari/Zalith use for the
     * {@code buttonscale} setting. Layout formulas divide by 100, so the
     * default is 220 to match the bundled layout.
     */
    public static SettingUnit<Float> getButtonScale() {
        return new ObjectSetting<>(prefsHolder.prefs, "button_scale", 220f, Float.class);
    }

    /** Whether the on-screen control overlay is shown in game. */
    public static SettingUnit<Boolean> getCustomControlsEnabled() {
        return new ObjectSetting<>(prefsHolder.prefs, "custom_controls_enabled", false, Boolean.class);
    }

    public static SettingUnit<Boolean> getButtonAllCaps() {
        return new ObjectSetting<>(prefsHolder.prefs, "button_allcaps", true, Boolean.class);
    }

    public static SettingUnit<Boolean> getButtonSnapping() {
        return new ObjectSetting<>(prefsHolder.prefs, "button_snapping", true, Boolean.class);
    }

    public static SettingUnit<Integer> getButtonSnappingDistance() {
        return new ObjectSetting<>(prefsHolder.prefs, "button_snapping_distance", 8, Integer.class);
    }

    /** Holds the application-wide preference store, set on editor start. */
    public static final class prefsHolder {
        public static SharedPreferences prefs;
    }
}
