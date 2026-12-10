package com.plugindoctor;

import com.plugindoctor.command.PluginHealthCommand;
import com.plugindoctor.deprecation.DeprecatedApiScanner;
import com.plugindoctor.graph.DependencyAnalyzer;
import com.plugindoctor.model.PluginScanResult;
import com.plugindoctor.scan.ApiVersionCheck;
import com.plugindoctor.scan.PluginScanner;
import com.plugindoctor.staging.UpdateStager;
import com.plugindoctor.update.UpdateChecker;
import com.plugindoctor.util.RateLimiter;
import com.plugindoctor.webhook.DiscordWebhook;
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
 * PluginDoctor - audits installed plugins and flags outdated, broken,
 * or risky ones.
 *
 * <p>The plugin works in two modes:
 * <ul>
 *   <li>Startup scan - runs automatically after the server has loaded all
 *       plugins (see {@code scan-on-startup} in config.yml).</li>
 *   <li>On demand - via the {@code /pluginhealth} command.</li>
 * </ul>
 *
 * <p>All state is stored under {@code plugins/PluginDoctor/} - no database.
 */
public final class PluginDoctor extends JavaPlugin implements Listener {

    /** Single-thread executor for scans and (later) HTTP work; keeps scans off the main thread. */
    private ExecutorService worker;
    private PluginScanner scanner;
    private UpdateChecker updateChecker;
    private DeprecatedApiScanner deprecatedApiScanner;
    private UpdateStager updateStager;
    private DiscordWebhook webhook;
    private volatile List<PluginScanResult> lastResults;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        createDataLayout();

        worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "PluginDoctor-Worker");
            t.setDaemon(true);
            return t;
        });
        RateLimiter limiter = new RateLimiter(httpRateLimitMs());
        scanner = new PluginScanner(this, worker);
        updateChecker = new UpdateChecker(this, limiter);
        deprecatedApiScanner = new DeprecatedApiScanner(this);
        updateStager = new UpdateStager(this, limiter);
        webhook = new DiscordWebhook(this);

        var cmd = getCommand("pluginhealth");
        if (cmd != null) {
            PluginHealthCommand executor = new PluginHealthCommand(this);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        } else {
            getLogger().severe("Command 'pluginhealth' missing from plugin.yml!");
        }

        if (scanOnStartup()) {
            getServer().getPluginManager().registerEvents(this, this);
        }

        getLogger().info("PluginDoctor enabled. Use /pluginhealth to run a plugin audit.");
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
        getLogger().info("PluginDoctor disabled.");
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
                        + " warning(s) across " + results.size() + " plugins. Run /pluginhealth for details.");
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

    /** Creates the plugin's data layout under plugins/PluginDoctor/. */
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
