package com.plugintriage.conflicts;

import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;

/**
 * Two plugins register listeners for the same event class with the
 * same priority - if either is not a {@code MONITOR} listener, they
 * race silently for that event.
 */
public record ListenerOverlap(
        Class<? extends Event> eventClass,
        EventPriority priority,
        java.util.List<String> pluginNames
) {
}
