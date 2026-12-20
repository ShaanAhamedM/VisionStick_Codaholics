package com.codaholics.visionstick;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Decides when an on-device detection is worth speaking out loud, so the user hears
 * "person ahead" once instead of a sentence for every camera frame.
 */
public final class ObstacleAnnouncer {

    /** COCO classes that matter to someone walking with a cane. */
    private static final Set<String> OBSTACLES = new HashSet<>(Arrays.asList(
            "person", "bicycle", "car", "motorcycle", "bus", "truck", "traffic light",
            "fire hydrant", "stop sign", "bench", "dog", "cat", "chair", "couch",
            "potted plant", "bed", "dining table", "toilet", "suitcase", "backpack", "door"
    ));

    private final float minScore;
    private final float minAreaFraction;
    private final long sameLabelCooldownMs;
    private final long anyLabelCooldownMs;

    private String lastLabel;
    private long lastLabelAt = Long.MIN_VALUE / 2;
    private long lastAnyAt = Long.MIN_VALUE / 2;

    public ObstacleAnnouncer() {
        this(0.5f, 0.04f, 6000, 2500);
    }

    public ObstacleAnnouncer(float minScore, float minAreaFraction,
                             long sameLabelCooldownMs, long anyLabelCooldownMs) {
        this.minScore = minScore;
        this.minAreaFraction = minAreaFraction;
        this.sameLabelCooldownMs = sameLabelCooldownMs;
        this.anyLabelCooldownMs = anyLabelCooldownMs;
    }

    /**
     * @param centerX     horizontal centre of the box, 0 (left edge) to 1 (right edge)
     * @param areaFraction box area divided by frame area, 0 to 1
     * @return the phrase to speak, or null to stay quiet
     */
    public synchronized String consider(String label, float score, float centerX,
                                        float areaFraction, long nowMs) {
        if (label == null) return null;
        String name = label.toLowerCase(Locale.ROOT).trim();
        if (!OBSTACLES.contains(name)) return null;
        if (score < minScore || areaFraction < minAreaFraction) return null;
        if (nowMs - lastAnyAt < anyLabelCooldownMs) return null;
        if (name.equals(lastLabel) && nowMs - lastLabelAt < sameLabelCooldownMs) return null;

        lastLabel = name;
        lastLabelAt = nowMs;
        lastAnyAt = nowMs;
        return name + " " + direction(centerX);
    }

    static String direction(float centerX) {
        if (centerX < 0.33f) return "on your left";
        if (centerX > 0.67f) return "on your right";
        return "ahead";
    }
}
