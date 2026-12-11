package com.plugintriage.compat;

import org.bukkit.Bukkit;

/**
 * Selects the right {@link Compat} implementation at runtime based on the
 * running Minecraft version. Tries v26 first, then v121, then falls back
 * to a no-op that returns {@code null} for everything (callers log a
 * warning and skip the metric).
 */
public final class CompatSelector {

    private static final Compat INSTANCE = pick();

    private CompatSelector() {}

    public static Compat get() {
        return INSTANCE;
    }

    private static Compat pick() {
        String v = safeVersion();
        boolean yearScheme = false;
        try {
            int first = Integer.parseInt(v.replaceAll("[^0-9].*$", "").replaceAll("\\..*$", ""));
            yearScheme = first >= 20;
        } catch (Exception ignored) {
            // unknown - assume legacy and try v121
        }
        if (yearScheme) {
            try {
                return (Compat) Class.forName("com.plugintriage.compat.v26.CompatImpl26")
                        .getDeclaredConstructor().newInstance();
            } catch (Exception ignored) {
                // fall through
            }
        } else {
            try {
                return (Compat) Class.forName("com.plugintriage.compat.v121.CompatImpl121")
                        .getDeclaredConstructor().newInstance();
            } catch (Exception ignored) {
                // fall through
            }
        }
        return new NoopCompat();
    }

    private static String safeVersion() {
        try {
            return Bukkit.getMinecraftVersion();
        } catch (Exception e) {
            return "1.21";
        }
    }

    /** Safe fallback: every accessor returns null. */
    private static final class NoopCompat implements Compat {
        @Override public Long memoryBytes(org.bukkit.plugin.Plugin p) { return null; }
        @Override public Integer scheduledTaskCount(org.bukkit.plugin.Plugin p) { return null; }
        @Override public Integer listenerCount(org.bukkit.plugin.Plugin p) { return null; }
        @Override public String lastLoggedError(org.bukkit.plugin.Plugin p) { return null; }
    }
}
