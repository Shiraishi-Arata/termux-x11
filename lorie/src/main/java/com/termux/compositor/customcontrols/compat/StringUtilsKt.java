package com.termux.compositor.customcontrols.compat;

/** Shim for ZalithLauncher's {@code StringUtilsKt}. */
public class StringUtilsKt {
    public static String removeSuffix(String text, String suffix) {
        if (text == null) return null;
        if (suffix != null && !suffix.isEmpty() && text.endsWith(suffix)) {
            return text.substring(0, text.length() - suffix.length());
        }
        return text;
    }

    public static String removePrefix(String text, String prefix) {
        if (text == null) return null;
        if (prefix != null && !prefix.isEmpty() && text.startsWith(prefix)) {
            return text.substring(prefix.length());
        }
        return text;
    }
}
