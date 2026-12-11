package com.plugintriage;

import com.plugintriage.command.PluginTriageCommand;
import com.plugintriage.conflicts.ConflictScanner;
import com.plugintriage.deprecation.DeprecatedApiScanner;
import com.plugintriage.graph.DependencyAnalyzer;
import com.plugintriage.libraries.LibraryScanner;
import com.plugintriage.metrics.MetricsCollector;
import com.plugintriage.model.PluginScanResult;
import com.plugintriage.risk.RiskAnalyzer;
import com.plugintriage.scan.ApiVersionCheck;
import com.plugintriage.scan.PluginScanner;
import com.plugintriage.scan.ScanDepth;
import com.plugintriage.scan.ScanPipeline;
import com.plugintriage.staging.UpdateStager;
import com.plugintriage.update.GitHubReleaseChecker;
import com.plugintriage.update.UpdateChecker;
import com.plugintriage.util.RateLimiter;
import com.plugintriage.webhook.DiscordWebhook;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * PluginTriage - audits installed plugins and flags outdated, broken,
 * or risky ones.
 *
 * <p>The plugin works in two modes:
 * <ul>
 *   <li>Startup scan - runs automatically after the server has loaded all
 *       plugins (see {@code scan-on-startup} in config.yml).</li>
 *   <li>On demand - via the {@code /plugintriage} command.</li>
 * </ul>
 *
 * <p>All state is stored under {@code plugins/PluginTriage/} - no database.
 */
public final class PluginTriage extends JavaPlugin implements Listener {

    /** Single-thread executor for scans and (later) HTTP work; keeps scans off the main thread. */
    private ExecutorService worker;
    private PluginScanner scanner;
    private UpdateChecker updateChecker;
    private DeprecatedApiScanner deprecatedApiScanner;
    private UpdateStager updateStager;
    private DiscordWebhook webhook;
    private RiskAnalyzer riskAnalyzer;
    private ConflictScanner conflictScanner;
    private LibraryScanner libraryScanner;
    private MetricsCollector metricsCollector;
    private GitHubReleaseChecker githubChecker;
    private ScanPipeline pipeline;
    private volatile List<PluginScanResult> lastResults;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        createDataLayout();

        worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "PluginTriage-Worker");
            t.setDaemon(true);
            return t;
        });
        RateLimiter limiter = new RateLimiter(httpRateLimitMs());
        scanner = new PluginScanner(this, worker);
        githubChecker = new GitHubReleaseChecker(this, limiter);
        updateChecker = new UpdateChecker(this, limiter, githubChecker);
        deprecatedApiScanner = new DeprecatedApiScanner(this);
        updateStager = new UpdateStager(this, limiter);
        webhook = new DiscordWebhook(this);
        riskAnalyzer = new RiskAnalyzer(this);
        conflictScanner = new ConflictScanner(this);
        libraryScanner = new LibraryScanner(this);
        metricsCollector = new MetricsCollector(this);
        pipeline = new ScanPipeline(this, worker, updateChecker,
                deprecatedApiScanner, conflictScanner, libraryScanner,
                metricsCollector, riskAnalyzer);

        var cmd = getCommand("plugintriage");
        if (cmd != null) {
            PluginTriageCommand executor = new PluginTriageCommand(this);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        } else {
            getLogger().severe("Command 'plugintriage' missing from plugin.yml!");
        }

        if (scanOnStartup()) {
            getServer().getPluginManager().registerEvents(this, this);
        }

        getLogger().info("PluginTriage enabled. Use /plugintriage to run a plugin audit.");
    }

    @Override
    public void onDisable() {
        if (worker != null) {
            worker.shutdownNow();
            try {
                worker.awaitTermination(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        getLogger().info("PluginTriage disabled.");
    }

    /**
     * Full scan pipeline, all off the main thread:
     * jar scan -> API version check -> dependency graph -> deprecated-API
     * scan -> update/stale check -> (optional) stage newer releases.
     */
    public CompletableFuture<List<PluginScanResult>> runFullScan() {
        return scanner.scanAsync().thenApply(results -> {
            new ApiVersionCheck(getServer().getMinecraftVersion()).apply(results);
            DependencyAnalyzer.apply(results);
            deprecatedApiScanner.apply(results);
            List<PluginScanResult> updated = updateChecker.apply(results);
            if (autoStage()) {
                updateStager.apply(updated);
            }
            return updated;
        });
    }

    /**
     * Depth-aware scan (BASIC/STANDARD/DEEP). Goes through the new
     * {@link ScanPipeline}, which also runs risk scoring, conflicts, and
     * (for DEEP) the heavy bytecode + runtime checks.
     */
    public CompletableFuture<List<PluginScanResult>> runScan(ScanDepth depth) {
        return pipeline.run(depth);
    }

    /** Resolves the configured default scan depth from {@code plugintriage.scan.depth}. */
    public ScanDepth configuredDepth() {
        String s = getConfig().getString("plugintriage.scan.depth", "standard");
        return switch (s.toLowerCase(java.util.Locale.ROOT)) {
            case "basic" -> ScanDepth.BASIC;
            case "deep" -> ScanDepth.DEEP;
            default -> ScanDepth.STANDARD;
        };
    }

    /**
     * Once every plugin has been loaded and enabled, run the automatic
     * startup scan and log a summary.
     */
    @EventHandler
    public void onServerLoad(ServerLoadEvent event) {
        runFullScan().whenComplete((results, error) -> {
            if (error != null) {
                getLogger().warning("Startup scan failed: " + error);
                return;
            }
            lastResults = results;
            long errors = results.stream()
                    .filter(r -> r.status() == PluginScanResult.Status.ERROR).count();
            long warnings = results.stream()
                    .filter(r -> r.status() == PluginScanResult.Status.WARNING).count();
            if (errors == 0 && warnings == 0) {
                getLogger().info("Startup scan: all " + results.size() + " plugins look healthy.");
            } else {
                getLogger().warning("Startup scan: " + errors + " error(s), " + warnings
                        + " warning(s) across " + results.size() + " plugins. Run /plugintriage for details.");
            }
            // Optional: notify Discord about the findings.
            webhook.sendStartupSummary(results);
        });
    }

    /** The scanner used by commands and the startup hook. */
    public PluginScanner scanner() {
        return scanner;
    }

    /** Results of the most recent scan, or null if none has run yet. */
    public List<PluginScanResult> lastResults() {
        return lastResults;
    }

    /** Called by the command after each successful scan. */
    public void setLastResults(List<PluginScanResult> results) {
        this.lastResults = results;
    }

    /** Creates the plugin's data layout under plugins/PluginTriage/. */
    private void createDataLayout() {
        Path data = getDataFolder().toPath();
        try {
            Files.createDirectories(data);
            Files.createDirectories(data.resolve("cache"));
            Files.createDirectories(data.resolve("staged"));
        } catch (Exception e) {
            getLogger().warning("Could not create data folders: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------------
    // Config accessors
    // ---------------------------------------------------------------------

    private FileConfiguration cfg() {
        return getConfig();
    }

    /** Discord webhook URL, or empty string if disabled. */
    public String webhookUrl() {
        return cfg().getString("webhook-url", "").trim();
    }

    /** Whether update staging (auto-download to staged/) is enabled. */
    public boolean autoStage() {
        return cfg().getBoolean("auto-stage", false);
    }

    /** Days after which a plugin with no updates is considered stale. */
    public int staleThresholdDays() {
        return Math.max(1, cfg().getInt("stale-threshold-days", 90));
    }

    /** Hours that API lookup results stay cached. */
    public int apiCacheTtlHours() {
        return Math.max(1, cfg().getInt("api-cache-ttl-hours", 24));
    }

    /** Minimum gap between outgoing HTTP requests, in milliseconds. */
    public long httpRateLimitMs() {
        return Math.max(0, cfg().getLong("http-rate-limit-ms", 1000L));
    }

    /** HTTP timeout for update API requests, in seconds. */
    public int httpTimeoutSeconds() {
        return Math.max(1, cfg().getInt("http-timeout-seconds", 10));
    }

    /** Whether the automatic startup scan is enabled. */
    public boolean scanOnStartup() {
        return cfg().getBoolean("scan-on-startup", true);
    }
}
