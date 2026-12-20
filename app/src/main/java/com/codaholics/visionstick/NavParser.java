package com.codaholics.visionstick;

import java.util.Locale;

/**
 * Turns the text of a navigation notification (for example Google Maps' "Turn left onto MG Road")
 * into the single-character command the stick understands: "L", "R", or null for no turn.
 */
public final class NavParser {

    public static final String LEFT = "L";
    public static final String RIGHT = "R";

    private static final String[] LEFT_PHRASES = {
            "turn left", "head left", "slight left", "keep left", "sharp left", "bear left"
    };
    private static final String[] RIGHT_PHRASES = {
            "turn right", "head right", "slight right", "keep right", "sharp right", "bear right"
    };

    private NavParser() { }

    public static String parse(String title, String text) {
        StringBuilder sb = new StringBuilder();
        if (title != null) sb.append(title).append(' ');
        if (text != null) sb.append(text);
        String message = sb.toString().toLowerCase(Locale.ROOT);
        if (message.isEmpty()) return null;

        // Whichever direction is mentioned first wins ("turn left, then turn right").
        int left = firstIndexOf(message, LEFT_PHRASES);
        int right = firstIndexOf(message, RIGHT_PHRASES);
        if (left < 0 && right < 0) return null;
        if (right < 0 || (left >= 0 && left < right)) return LEFT;
        return RIGHT;
    }

    private static int firstIndexOf(String message, String[] phrases) {
        int best = -1;
        for (String phrase : phrases) {
            int i = message.indexOf(phrase);
            if (i >= 0 && (best < 0 || i < best)) best = i;
        }
        return best;
    }
}
