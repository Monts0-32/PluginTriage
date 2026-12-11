package com.plugintriage.scan;

import com.plugintriage.PluginTriage;
import com.plugintriage.conflicts.ConflictScanner;
import com.plugintriage.deprecation.DeprecatedApiScanner;
import com.plugintriage.graph.DependencyAnalyzer;
import com.plugintriage.libraries.LibraryScanner;
import com.plugintriage.metrics.MetricsCollector;
import com.plugintriage.model.PluginScanResult;
import com.plugintriage.risk.RiskAnalyzer;
import com.plugintriage.update.UpdateChecker;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Depth-aware orchestration for the scan pipeline. Wraps the existing
 * one-pass flow and gates the new STANDARD/DEEP-only stages.
 */
public final class ScanPipeline {

    private final PluginTriage plugin;
    private final Executor worker;
    private final UpdateChecker updateChecker;
    private final DeprecatedApiScanner deprecatedApiScanner;
    private final ConflictScanner conflictScanner;
    private final LibraryScanner libraryScanner;
    private final MetricsCollector metricsCollector;
    private final RiskAnalyzer riskAnalyzer;

    public ScanPipeline(PluginTriage plugin, Executor worker,
                        UpdateChecker updateChecker,
                        DeprecatedApiScanner deprecatedApiScanner,
                        ConflictScanner conflictScanner,
                        LibraryScanner libraryScanner,
                        MetricsCollector metricsCollector,
                        RiskAnalyzer riskAnalyzer) {
        this.plugin = plugin;
        this.worker = worker;
        this.updateChecker = updateChecker;
        this.deprecatedApiScanner = deprecatedApiScanner;
        this.conflictScanner = conflictScanner;
        this.libraryScanner = libraryScanner;
        this.metricsCollector = metricsCollector;
        this.riskAnalyzer = riskAnalyzer;
    }

    public CompletableFuture<List<PluginScanResult>> run(ScanDepth depth) {
        return plugin.scanner().scanAsync().thenApplyAsync(results -> {
            new ApiVersionCheck(plugin.getServer().getMinecraftVersion()).apply(results);
            DependencyAnalyzer.apply(results);
            riskAnalyzer.apply(results);
            if (depth.atLeast(ScanDepth.STANDARD)) {
                libraryScanner.apply(results);
                conflictScanner.apply(results);
            }
            List<PluginScanResult> updated = updateChecker.apply(results);
            if (depth == ScanDepth.DEEP) {
                deprecatedApiScanner.applyDeep(results);
                metricsCollector.apply(updated);
            } else {
                deprecatedApiScanner.apply(updated);
            }
            riskAnalyzer.apply(updated); // re-score with all evidence
            return updated;
        }, worker);
    }
}
