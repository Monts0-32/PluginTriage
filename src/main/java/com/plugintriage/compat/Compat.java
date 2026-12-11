package com.plugintriage.compat;

/**
 * Version-specific Paper internals, accessed through reflection so the
 * shared source compiles against both Paper 1.21.x and Paper 26.x.
 *
 * <p>If the requested information isn't available in the running version,
 * methods return {@code null} (and the calling code logs a warning rather
 * than crashing).
 */
public interface Compat {

    /** Estimated bytes consumed by this plugin's loaded classes. */
    Long memoryBytes(org.bukkit.plugin.Plugin plugin);

    /** Number of scheduled tasks registered by this plugin. */
    Integer scheduledTaskCount(org.bukkit.plugin.Plugin plugin);

    /** Number of registered {@code EventListener}s for this plugin. */
    Integer listenerCount(org.bukkit.plugin.Plugin plugin);

    /** Last logged error message from this plugin (via the logger hook), or null. */
    String lastLoggedError(org.bukkit.plugin.Plugin plugin);
}
