package com.plugintriage.model;

import net.kyori.adventure.text.format.NamedTextColor;

/** Severity of a single issue found during a plugin scan. */
public enum Severity {
    /** Informational - no action needed, worth knowing. */
    INFO,
    /** Warning - the plugin works, but something is off or risky. */
    WARN,
    /** Error - the plugin is broken or a serious problem was detected. */
    ERROR;

    private NamedTextColor cachedColor;

    /** The color used to render issues of this severity in chat/console. */
    public NamedTextColor color() {
        if (cachedColor == null) {
            cachedColor = switch (this) {
                case INFO -> NamedTextColor.GREEN;
                case WARN -> NamedTextColor.YELLOW;
                case ERROR -> NamedTextColor.RED;
            };
        }
        return cachedColor;
    }

    /** True if this severity is at least as bad as the given one. */
    public boolean atLeast(Severity other) {
        return ordinal() >= other.ordinal();
    }
}
