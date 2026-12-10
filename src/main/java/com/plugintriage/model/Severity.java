package com.plugintriage.model;

import net.kyori.adventure.text.format.NamedTextColor;

/** Severity of a single issue found during a plugin scan. */
public enum Severity {
    /** Informational - no action needed, worth knowing. */
    INFO(NamedTextColor.GREEN),
    /** Warning - the plugin works, but something is off or risky. */
    WARN(NamedTextColor.YELLOW),
    /** Error - the plugin is broken or a serious problem was detected. */
    ERROR(NamedTextColor.RED);

    private final NamedTextColor color;

    Severity(NamedTextColor color) {
        this.color = color;
    }

    /** The color used to render issues of this severity in chat/console. */
    public NamedTextColor color() {
        return color;
    }

    /** True if this severity is at least as bad as the given one. */
    public boolean atLeast(Severity other) {
        return ordinal() >= other.ordinal();
    }
}
