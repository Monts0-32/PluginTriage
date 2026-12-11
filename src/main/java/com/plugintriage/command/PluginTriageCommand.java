package com.plugintriage.command;

import com.plugintriage.PluginTriage;
import com.plugintriage.metrics.PluginMetrics;
import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginScanResult;
import com.plugintriage.report.HtmlExporter;
import com.plugintriage.report.ReportExporter;
import com.plugintriage.report.TxtExporter;
import com.plugintriage.risk.RiskLevel;
import com.plugintriage.risk.RiskScore;
import com.plugintriage.scan.ScanDepth;
import com.plugintriage.tree.DependencyTreePrinter;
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
 * Implements {@code /plugintriage} and its subcommands.
 *
 * <ul>
 *   <li>no args / {@code --deep} - health table (optionally deep)</li>
 *   <li>{@code <name>} - detail view for one plugin</li>
 *   <li>{@code <name> tree} - dependency tree for one plugin</li>
 *   <li>{@code <name> runtime} - runtime metrics for one plugin (DEEP)</li>
 *   <li>{@code conflicts} - command/permission/listener overlap report</li>
 *   <li>{@code export} - dump report (json by default; supports
 *       {@code --format json|txt|html})</li>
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

        // Strip flags.
        boolean deep = false;
        List<String> positional = new ArrayList<>();
        for (String a : args) {
            if (a.equalsIgnoreCase("--deep")) deep = true;
            else if (a.startsWith("--")) {
                // unknown flag - ignore silently (could be --format etc handled inline)
            } else {
                positional.add(a);
            }
        }
        ScanDepth depth = deep ? ScanDepth.DEEP : plugin.configuredDepth();

        if (positional.isEmpty()) {
            runScan(sender, depth, results -> sender.sendMessage(renderTable(results)));
            return true;
        }

        String head = positional.get(0).toLowerCase(Locale.ROOT);
        if (head.equals("export")) {
            String format = extractFormat(args);
            runScan(sender, depth, results -> export(sender, results, format));
            return true;
        }
        if (head.equals("conflicts")) {
            runScan(sender, depth, results -> sender.sendMessage(renderConflicts(results)));
            return true;
        }
        if (positional.size() == 1) {
            String name = positional.get(0);
            runScan(sender, depth, results -> {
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
        if (positional.size() >= 2) {
            String name = positional.get(0);
            String sub = positional.get(1).toLowerCase(Locale.ROOT);
            runScan(sender, depth, results -> {
                PluginScanResult match = findByName(results, name);
                if (match == null) {
                    sender.sendMessage(Component.text("No scanned plugin named '" + name + "'.",
                            NamedTextColor.RED));
                    return;
                }
                if (sub.equals("tree")) {
                    sender.sendMessage(Component.text(
                            DependencyTreePrinter.render(results, name), NamedTextColor.WHITE));
                } else if (sub.equals("runtime")) {
                    sender.sendMessage(renderRuntime(match));
                } else {
                    sender.sendMessage(Component.text("Unknown subcommand '" + sub + "'.",
                            NamedTextColor.RED));
                }
            });
            return true;
        }
        return true;
    }

    /** Pulls "--format X" out of the original args array. */
    private static String extractFormat(String[] args) {
        for (int i = 0; i < args.length - 1; i++) {
            if (args[i].equalsIgnoreCase("--format")) return args[i + 1].toLowerCase(Locale.ROOT);
        }
        return null;
    }

    // ---------------------------------------------------------------------
    // Scan plumbing
    // ---------------------------------------------------------------------

    /** Runs an async scan at the requested depth, caches the results, then shows {@code after} on the main thread. */
    private void runScan(CommandSender sender, ScanDepth depth, Consumer<List<PluginScanResult>> after) {
        sender.sendMessage(Component.text("[PluginTriage] Scanning plugins ("
                + (depth == ScanDepth.DEEP ? "deep" : depth.name().toLowerCase(Locale.ROOT)) + ")...",
                NamedTextColor.GRAY));
        plugin.runScan(depth).whenComplete((results, error) -> {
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

    private void export(CommandSender sender, List<PluginScanResult> results, String formatArg) {
        String fmt = formatArg != null ? formatArg
                : plugin.getConfig().getString("plugintriage.export.default-format", "json");
        try {
            java.nio.file.Path out = switch (fmt) {
                case "txt" -> new TxtExporter(plugin).export(results);
                case "html" -> new HtmlExporter(plugin).export(results);
                default -> new ReportExporter(plugin).export(results);
            };
            sender.sendMessage(Component.text("[PluginTriage] Report written to "
                    + out + " (format " + fmt + ", " + results.size() + " plugins).",
                    NamedTextColor.GREEN));
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write report: " + e.getMessage());
            sender.sendMessage(Component.text("[PluginTriage] Failed to write report - "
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
                .append(Component.text(" " + version, NamedTextColor.GRAY))
                .append(Component.text(" " + riskBadge(r.risk()), r.risk().level().color()));

        if (!r.issues().isEmpty()) {
            String summaries = r.issues().stream()
                    .map(Issue::summary)
                    .distinct()
                    .collect(Collectors.joining(" · "));
            line.append(Component.text(" — " + summaries, color));
        }
        return line.build();
    }

    /** Bracket-style risk badge, e.g. "[MEDIUM]". */
    private static String riskBadge(RiskScore score) {
        return switch (score.level()) {
            case SAFE -> "[safe]";
            case LOW -> "[low]";
            case MEDIUM -> "[medium]";
            case HIGH -> "[high]";
            case CRITICAL -> "[critical]";
        };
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
        detail(out, "Risk", r.risk().level().name() + " (score " + r.risk().total() + ")");
        detail(out, "Main class", meta.mainClass().isEmpty() ? "-" : meta.mainClass());
        detail(out, "API version", meta.apiVersion() == null ? "(not declared)" : meta.apiVersion());
        detail(out, "Author(s)", meta.authors().isEmpty() ? "-" : String.join(", ", meta.authors()));
        detail(out, "Loaded", meta.loaded() ? (meta.enabled() ? "yes (enabled)" : "yes (disabled)") : "no");
        detail(out, "JAR", meta.jar() == null ? "-" : meta.jar().toString());
        detail(out, "Depends", meta.depend().isEmpty() ? "-" : String.join(", ", meta.depend()));
        detail(out, "Soft depends", meta.softDepend().isEmpty() ? "-" : String.join(", ", meta.softDepend()));
        detail(out, "Last update", lastUpdateText(r));
        if (!r.risk().breakdown().isEmpty()) {
            detail(out, "Risk breakdown", String.join(", ",
                    r.risk().breakdown().entrySet().stream()
                            .map(e -> e.getKey() + "=" + e.getValue())
                            .toList()));
        }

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

    /** Runtime-metrics sub-view (Feature 2). */
    private Component renderRuntime(PluginScanResult r) {
        PluginMetrics m = r.metrics();
        TextComponent.Builder out = Component.text();
        out.append(Component.text("===== Runtime: " + r.metadata().name() + " =====",
                        NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.newline());
        out.append(Component.text("Memory:       ", NamedTextColor.GRAY))
                .append(Component.text(m.estimatedBytes() == null ? "(unknown)"
                                : formatBytes(m.estimatedBytes()), NamedTextColor.WHITE))
                .append(Component.newline());
        out.append(Component.text("Scheduled:    ", NamedTextColor.GRAY))
                .append(Component.text(m.scheduledTasks() == null ? "(unknown)" : m.scheduledTasks().toString(),
                        NamedTextColor.WHITE))
                .append(Component.newline());
        out.append(Component.text("Listeners:    ", NamedTextColor.GRAY))
                .append(Component.text(m.listenerCount() == null ? "(unknown)" : m.listenerCount().toString(),
                        NamedTextColor.WHITE))
                .append(Component.newline());
        out.append(Component.text("Last error:   ", NamedTextColor.GRAY))
                .append(Component.text(m.lastError() == null ? "(none captured)" : m.lastError(),
                        NamedTextColor.WHITE))
                .append(Component.newline());
        return out.build();
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }

    /** Sub-command render: lists every conflict-type issue across all plugins. */
    private Component renderConflicts(List<PluginScanResult> results) {
        TextComponent.Builder out = Component.text();
        out.append(Component.text("===== Plugin Triage conflicts =====",
                NamedTextColor.AQUA, TextDecoration.BOLD)).append(Component.newline());
        boolean any = false;
        for (String code : List.of("COMMAND_COLLISION", "PERMISSION_COLLISION",
                "LISTENER_OVERLAP", "SHADING_COLLISION")) {
            long count = results.stream().flatMap(r -> r.issues().stream())
                    .filter(i -> code.equals(i.code())).count();
            if (count == 0) continue;
            any = true;
            out.append(Component.text(code + ": " + count + " occurrence(s)",
                    NamedTextColor.YELLOW)).append(Component.newline());
            for (PluginScanResult r : results) {
                for (Issue i : r.issues()) {
                    if (code.equals(i.code())) {
                        out.append(Component.text("  - " + r.metadata().name() + ": " + i.message(),
                                NamedTextColor.WHITE)).append(Component.newline());
                    }
                }
            }
        }
        if (!any) {
            out.append(Component.text("No conflicts found.", NamedTextColor.GREEN));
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
