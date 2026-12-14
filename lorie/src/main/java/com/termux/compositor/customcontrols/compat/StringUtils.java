package com.termux.compositor.customcontrols.compat;

import java.util.Arrays;

/** Shim for the subset of ZalithLauncher's {@code StringUtils} used here. */
public class StringUtils {
    public static String insertSpace(Object prefixString, Object... suffixString) {
        return insertSpace(prefixString == null ? null : prefixString.toString(),
                Arrays.stream(suffixString).map(Object::toString).toArray(String[]::new));
    }

    public static String insertSpace(String prefixString, String... suffixString) {
        return insertString(" ", prefixString, suffixString);
    }

    private static String insertString(String insert, String prefixString, String... suffixString) {
        StringBuilder builder = new StringBuilder();
        if (prefixString != null) builder.append(prefixString);
        for (String s : suffixString) {
            if (s == null) continue;
            if (builder.length() > 0) builder.append(insert);
            builder.append(s);
        }
        return builder.toString();
    }
}
