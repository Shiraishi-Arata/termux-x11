package com.termux.compositor.customcontrols;

/**
 * Metadata attached to a control layout (name/version/author/description).
 * Ported from YukariLauncher's ControlInfoData.
 */
public class ControlInfoData implements Comparable<ControlInfoData> {
    public String fileName = null;
    public String name = "null";
    public String version = "null";
    public String author = "null";
    public String desc = "null";

    public ControlInfoData() {
    }

    public ControlInfoData(String fileName, String name, String version, String author, String desc) {
        this.fileName = fileName;
        this.name = name;
        this.version = version;
        this.author = author;
        this.desc = desc;
    }

    @Override
    public int compareTo(ControlInfoData other) {
        if (other == null) throw new NullPointerException("Cannot compare to null.");
        String thisName = this.fileName != null ? this.fileName : this.name;
        String otherName = other.fileName != null ? other.fileName : other.name;
        return compareChar(thisName, otherName);
    }

    private static int compareChar(String first, String second) {
        int firstLength = first.length();
        int secondLength = second.length();
        int limit = Math.min(firstLength, secondLength);
        for (int i = 0; i < limit; i++) {
            int compare = Character.toLowerCase(first.charAt(i)) - Character.toLowerCase(second.charAt(i));
            if (compare != 0) return compare;
        }
        return Integer.compare(firstLength, secondLength);
    }
}
