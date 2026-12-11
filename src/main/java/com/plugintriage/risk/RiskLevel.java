package com.plugintriage.risk;

import net.kyori.adventure.text.format.NamedTextColor;

/**
 * Risk bucket for a plugin. Each level carries its color for table /
 * detail rendering.
 */
public enum RiskLevel {
    SAFE(0),
    LOW(25),
    MEDIUM(50),
    HIGH(75),
    CRITICAL(100);

    private final int threshold;
    private NamedTextColor cachedColor;

    RiskLevel(int threshold) {
        this.threshold = threshold;
    }

    public NamedTextColor color() {
        if (cachedColor == null) {
            cachedColor = switch (this) {
                case SAFE -> NamedTextColor.GREEN;
                case LOW -> NamedTextColor.GREEN;
                case MEDIUM -> NamedTextColor.YELLOW;
                case HIGH -> NamedTextColor.GOLD;
                case CRITICAL -> NamedTextColor.RED;
            };
        }
        return cachedColor;
    }

    /** Bucket for a 0-100 score. */
    public static RiskLevel forScore(int score) {
        RiskLevel pick = SAFE;
        for (RiskLevel l : values()) {
            if (score >= l.threshold) {
                pick = l;
            }
        }
        return pick;
    }
}
