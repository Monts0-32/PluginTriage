package com.plugintriage.report;

import com.plugintriage.PluginTriage;
import com.plugintriage.model.PluginScanResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * Grep-friendly flat text export. Each plugin gets a block delimited by
 * a row of '=' for easy visual scanning, and a single-line summary
 * header per row.
 */
public final class TxtExporter {

    private final PluginTriage plugin;

    public TxtExporter(PluginTriage plugin) {
        this.plugin = plugin;
    }

    public Path export(List<PluginScanResult> results) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("# PluginTriage ").append(plugin.getPluginMeta().getVersion())
                .append(" - ").append(Instant.now()).append('\n')
                .append("# Server: ").append(plugin.getServer().getMinecraftVersion())
                .append('\n')
                .append("# Plugins: ").append(results.size()).append('\n')
                .append('\n');

        for (PluginScanResult r : results) {
            var meta = r.metadata();
            sb.append("==== ").append(meta.name()).append(" v").append(meta.version())
                    .append(" (").append(r.status()).append(", risk ")
                    .append(r.risk().level().name()).append(") ====\n");
            sb.append("Loaded: ").append(meta.loaded()).append(", enabled: ").append(meta.enabled()).append('\n');
            if (meta.apiVersion() != null) {
                sb.append("api-version: ").append(meta.apiVersion()).append('\n');
            }
            if (!meta.depend().isEmpty()) {
                sb.append("depends: ").append(String.join(", ", meta.depend())).append('\n');
            }
            if (!meta.softDepend().isEmpty()) {
                sb.append("soft depends: ").append(String.join(", ", meta.softDepend())).append('\n');
            }
            if (r.updateInfo() != null && !"none".equals(r.updateInfo().provider())) {
                sb.append("update source: ").append(r.updateInfo().provider())
                        .append(" latest: ").append(r.updateInfo().latestVersion() == null ? "?" : r.updateInfo().latestVersion()).append('\n');
            }
            for (var issue : r.issues()) {
                sb.append("  [").append(issue.severity()).append('/')
                        .append(issue.code()).append("] ")
                        .append(issue.message()).append('\n');
            }
            if (!r.risk().breakdown().isEmpty()) {
                sb.append("  risk breakdown: ").append(r.risk().breakdown()).append('\n');
            }
            sb.append('\n');
        }
        Path out = plugin.getDataFolder().toPath().resolve("report.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
        return out;
    }
}
