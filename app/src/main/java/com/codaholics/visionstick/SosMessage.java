package com.codaholics.visionstick;

import java.util.Locale;

/** Builds the emergency SMS text, with a Google Maps link when the location is known. */
public final class SosMessage {

    private SosMessage() { }

    public static String build(Double latitude, Double longitude) {
        StringBuilder sb = new StringBuilder("EMERGENCY: VisionStick user may have fallen and needs help.");
        if (latitude != null && longitude != null) {
            sb.append(String.format(Locale.ROOT,
                    " Location: https://maps.google.com/?q=%.6f,%.6f", latitude, longitude));
        } else {
            sb.append(" Location unavailable.");
        }
        return sb.toString();
    }

    /** Keeps digits and a leading '+'; returns null when the number is unusable. */
    public static String normalizePhone(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isDigit(c) || (c == '+' && sb.length() == 0)) sb.append(c);
        }
        int digits = sb.length() - (sb.length() > 0 && sb.charAt(0) == '+' ? 1 : 0);
        return digits >= 6 ? sb.toString() : null;
    }
}
