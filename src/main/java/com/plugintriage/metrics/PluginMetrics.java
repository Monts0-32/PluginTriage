package com.plugintriage.metrics;

/**
 * Per-plugin runtime metrics. {@code null} fields mean the value couldn't
 * be read on this server (no NMS/CB handle or feature gated off).
 */
public record PluginMetrics(
        Long estimatedBytes,
        Integer scheduledTasks,
        Integer listenerCount,
        String lastError
) {
    public static PluginMetrics empty() {
        return new PluginMetrics(null, null, null, null);
    }
}
