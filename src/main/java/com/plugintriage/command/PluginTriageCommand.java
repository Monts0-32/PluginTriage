package com.plugintriage.command;

import com.plugintriage.PluginTriage;
import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginScanResult;
import com.plugintriage.report.ReportExporter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Implements {@code /plugintriage}:
 * <ul>
 *   <li>no args - colored health table for every plugin</li>
 *   <li>{@code <name>} - detailed view for one plugin</li>
 *   <li>{@code export} - dump the report to plugins/PluginTriage/report.json</li>
 * </ul>
 */
public final class PluginTriageCommand implements CommandExecutor, TabCompleter {

    private final PluginTriage plugin;

    public PluginTriageCommand(PluginTriage plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("plugintriage.use")) {
            sender.sendMessage(Component.text("You do not have permission to use this command.",
                    NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            runScan(sender, results -> sender.sendMessage(renderTable(results)));
            return true;
        }

        if (args[0].equalsIgnoreCase("export")) {
            runScan(sender, results -> export(sender, results));
            return true;
        }

        // Detailed view: "<name>" (name may contain spaces, so join).
        String name = String.join(" ", args);
        runScan(sender, results -> {
            PluginScanResult match = findByName(results, name);
            if (match == null) {
                sender.sendMessage(Component.text("No scanned plugin named '" + name + "'.",
                        NamedTextColor.RED));
            } else {
                sender.sendMessage(renderDetail(match));
            }
        });
        return true;
    }

    // ---------------------------------------------------------------------
    // Scan plumbing
    // ---------------------------------------------------------------------

    /** Runs an async scan, caches the results, then shows {@code after} on the main thread. */
    private void runScan(CommandSender sender, Consumer<List<PluginScanResult>> after) {
        sender.sendMessage(Component.text("[PluginTriage] Scanning plugins...",
                NamedTextColor.GRAY));
        plugin.runFullScan().whenComplete((results, error) -> {
            Runnable task;
            if (error != null) {
                plugin.getLogger().warning("Scan failed: " + error);
                task = () -> sender.sendMessage(Component.text(
                        "[PluginTriage] Scan failed - check the server log.", NamedTextColor.RED));
            } else {
                plugin.setLastResults(results);
                task = () -> after.accept(results);
            }
            plugin.getServer().getScheduler().runTask(plugin, task);
        });
    }

    private void export(CommandSender sender, List<PluginScanResult> results) {
        try {
            ReportExporter exporter = new ReportExporter(plugin);
            java.nio.file.Path out = exporter.export(results);
            sender.sendMessage(Component.text("[PluginTriage] Report written to "
                    + out + " (" + results.size() + " plugins scanned).", NamedTextColor.GREEN));
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write report.json: " + e.getMessage());
            sender.sendMessage(Component.text("[PluginTriage] Failed to write report.json - "
                    + "check the server log.", NamedTextColor.RED));
        }
    }

    private PluginScanResult findByName(List<PluginScanResult> results, String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return results.stream()
                .filter(r -> r.metadata().name().toLowerCase(Locale.ROOT).equals(key))
                .findFirst()
                .orElse(null);
    }

    // ---------------------------------------------------------------------
    // Rendering: table
    // ---------------------------------------------------------------------

    private Component renderTable(List<PluginScanResult> results) {
        long errors = results.stream().filter(r -> r.status() == PluginScanResult.Status.ERROR).count();
        long warnings = results.stream().filter(r -> r.status() == PluginScanResult.Status.WARNING).count();
        long healthy = results.stream().filter(r -> r.issues().isEmpty()).count();

        // Worst problems first: errors, then warnings, info, healthy last.
        List<PluginScanResult> ordered = results.stream()
                .sorted(Comparator
                        .comparingInt((PluginScanResult r) -> switch (r.status()) {
                            case ERROR -> 0;
                            case WARNING -> 1;
                            case INFO -> 2;
                            case HEALTHY -> 3;
                        })
                        .thenComparing(r -> r.metadata().name().toLowerCase(Locale.ROOT)))
                .toList();

        TextComponent.Builder out = Component.text();
        out.append(Component.text("========== Plugin Triage ==========", NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.newline());

        for (PluginScanResult r : ordered) {
            out.append(row(r)).append(Component.newline());
        }

        out.append(Component.text("------------------------------------", NamedTextColor.GRAY))
                .append(Component.newline())
                .append(Component.text(results.size() + " plugins: ", NamedTextColor.GRAY))
                .append(Component.text(errors + " errors", NamedTextColor.RED))
                .append(Component.text(" · ", NamedTextColor.GRAY))
                .append(Component.text(warnings + " warnings", NamedTextColor.YELLOW))
                .append(Component.text(" · ", NamedTextColor.GRAY))
                .append(Component.text(healthy + " healthy", NamedTextColor.GREEN));
        if (errors + warnings > 0) {
            out.append(Component.newline())
                    .append(Component.text("Details: /plugintriage <name> · full report: /plugintriage export",
                            NamedTextColor.GRAY));
        }
        return out.build();
    }

    /** One scannable line per plugin: icon, bold name, version, then short issue summaries. */
    private Component row(PluginScanResult r) {
        var meta = r.metadata();
        NamedTextColor color = switch (r.status()) {
            case HEALTHY, INFO -> NamedTextColor.GREEN;
            case WARNING -> NamedTextColor.YELLOW;
            case ERROR -> NamedTextColor.RED;
        };
        String icon = switch (r.status()) {
            case HEALTHY -> "[+]";
            case INFO -> "[i]";
            case WARNING -> "[!]";
            case ERROR -> "[X]";
        };

        String name = meta.name().isEmpty() && meta.jar() != null
                ? meta.jar().getFileName().toString() : meta.name();
        String version = meta.version().isEmpty() ? "?" : meta.version();

        TextComponent.Builder line = Component.text()
                .append(Component.text(icon + " ", color))
                .append(Component.text(name, color, TextDecoration.BOLD))
                .append(Component.text(" " + version, NamedTextColor.GRAY));

        if (!r.issues().isEmpty()) {
            String summaries = r.issues().stream()
                    .map(Issue::summary)
                    .distinct()
                    .collect(Collectors.joining(" · "));
            line.append(Component.text(" — " + summaries, color));
        }
        return line.build();
    }

    // ---------------------------------------------------------------------
    // Rendering: detail view
    // ---------------------------------------------------------------------

    private Component renderDetail(PluginScanResult r) {
        var meta = r.metadata();
        TextComponent.Builder out = Component.text();
        out.append(Component.text("===== " + meta.name() + " =====", NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.newline());
        detail(out, "Version", meta.version());
        detail(out, "Status", r.status().name());
        detail(out, "Main class", meta.mainClass().isEmpty() ? "-" : meta.mainClass());
        detail(out, "API version", meta.apiVersion() == null ? "(not declared)" : meta.apiVersion());
        detail(out, "Author(s)", meta.authors().isEmpty() ? "-" : String.join(", ", meta.authors()));
        detail(out, "Loaded", meta.loaded() ? (meta.enabled() ? "yes (enabled)" : "yes (disabled)") : "no");
        detail(out, "JAR", meta.jar() == null ? "-" : meta.jar().toString());
        detail(out, "Depends", meta.depend().isEmpty() ? "-" : String.join(", ", meta.depend()));
        detail(out, "Soft depends", meta.softDepend().isEmpty() ? "-" : String.join(", ", meta.softDepend()));
        detail(out, "Last update", lastUpdateText(r));

        if (r.issues().isEmpty()) {
            out.append(Component.text("No known issues.", NamedTextColor.GREEN));
        } else {
            out.append(Component.text("Known issues:", NamedTextColor.GRAY)).append(Component.newline());
            for (var issue : r.issues().stream().sorted(com.plugintriage.model.Issue.BY_SEVERITY).toList()) {
                out.append(Component.text("  [" + issue.severity() + "/" + issue.code() + "] ",
                                issue.severity().color()))
                        .append(Component.text(issue.message(), NamedTextColor.WHITE))
                        .append(Component.newline());
            }
        }
        return out.build();
    }

    private void detail(TextComponent.Builder out, String label, String value) {
        out.append(Component.text(pad(label + ":", 14), NamedTextColor.GRAY))
                .append(Component.text(value, NamedTextColor.WHITE))
                .append(Component.newline());
    }

    /** Human text for the update-lookup result ("unknown", provider + date). */
    private String lastUpdateText(PluginScanResult r) {
        var info = r.updateInfo();
        if (info == null || "none".equals(info.provider())) {
            return "unknown (no project found)";
        }
        StringBuilder sb = new StringBuilder();
        if (info.lastUpdatedMs() != null) {
            sb.append(java.time.Instant.ofEpochMilli(info.lastUpdatedMs())
                    .atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd")));
        } else {
            sb.append("date unknown");
        }
        sb.append(" (").append(info.provider());
        if (info.matchedName() != null && !info.matchedName().equalsIgnoreCase(r.metadata().name())) {
            sb.append(": ").append(info.matchedName());
        }
        sb.append(")");
        if (info.latestVersion() != null) {
            sb.append(" latest: ").append(info.latestVersion());
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private static String pad(String s, int width) {
        if (s.length() >= width) {
            return s + "  ";
        }
        return s + " ".repeat(width - s.length()) + "  ";
    }

    // ---------------------------------------------------------------------
    // Tab completion
    // ---------------------------------------------------------------------

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, @NotNull String[] args) {
        if (!sender.hasPermission("plugintriage.use")) {
            return List.of();
        }
        if (args.length == 1) {
            List<String> options = new ArrayList<>();
            options.add("export");
            var last = plugin.lastResults();
            if (last != null) {
                for (var r : last) {
                    options.add(r.metadata().name());
                }
            } else {
                for (var p : plugin.getServer().getPluginManager().getPlugins()) {
                    options.add(p.getName());
                }
            }
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }
        return List.of();
    }
}
