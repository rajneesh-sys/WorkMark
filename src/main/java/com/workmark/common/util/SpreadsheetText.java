package com.workmark.common.util;

/** Neutralizes spreadsheet formula injection for values written to CSV/XLSX downloads. */
public final class SpreadsheetText {
    private SpreadsheetText() {}

    public static Object safe(Object value) {
        if (value == null || value instanceof Number || value instanceof Boolean) return value;
        String text = value.toString();
        int index = 0;
        while (index < text.length() && (Character.isWhitespace(text.charAt(index))
                || Character.isSpaceChar(text.charAt(index)) || Character.isISOControl(text.charAt(index))
                || Character.getType(text.charAt(index)) == Character.FORMAT)) index++;
        if ((!text.isEmpty() && (Character.isISOControl(text.charAt(0))
                || Character.getType(text.charAt(0)) == Character.FORMAT))
                || (index < text.length() && "=+-@".indexOf(text.charAt(index)) >= 0)) {
            return "'" + text;
        }
        return text;
    }
}
