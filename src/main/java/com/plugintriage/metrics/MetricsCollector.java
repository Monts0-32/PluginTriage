package com.plugintriage.metrics;

import com.plugintriage.PluginTriage;
import com.plugintriage.compat.Compat;
import com.plugintriage.compat.CompatSelector;
import com.plugintriage.model.PluginScanResult;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.List;

/**
 * Collects runtime metrics for every loaded plugin by going through the
 * {@link Compat} abstraction. Runs on the worker thread.
 *
 * <p>DEEP scans only; the startup scan never calls this.
 */
public final class MetricsCollector {

    private final PluginTriage plugin;
    private final Compat compat = CompatSelector.get();

    public MetricsCollector(PluginTriage plugin) {
        this.plugin = plugin;
    }

    public void apply(List<PluginScanResult> results) {
        for (PluginScanResult r : results) {
            if (!r.metadata().loaded()) {
                continue;
            }
            Plugin p = plugin.getServer().getPluginManager().getPlugin(r.metadata().name());
            if (p == null) {
                continue;
            }
            PluginMetrics m = new PluginMetrics(
                    compat.memoryBytes(p),
                    compat.scheduledTaskCount(p),
                    compat.listenerCount(p),
                    compat.lastLoggedError(p));
            r.metrics(m);
        }
    }
}
