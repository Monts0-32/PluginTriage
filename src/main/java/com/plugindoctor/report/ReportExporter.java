package com.plugindoctor.report;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.plugindoctor.PluginDoctor;
import com.plugindoctor.model.PluginScanResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Dumps scan results to {@code plugins/PluginDoctor/report.json} as a
 * human- and machine-readable snapshot of the audit.
 */
public final class ReportExporter {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final PluginDoctor plugin;

    public ReportExporter(PluginDoctor plugin) {
        this.plugin = plugin;
    }

    /**
     * Writes the report file.
     *
     * @return the path the report was written to
     */
    public Path export(List<PluginScanResult> results) throws IOException {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("generatedAt", Instant.now().toString());
        report.put("generatedBy", "PluginDoctor " + plugin.getPluginMeta().getVersion());

        Map<String, Object> server = new LinkedHashMap<>();
        server.put("minecraftVersion", plugin.getServer().getMinecraftVersion());
        server.put("serverVersion", plugin.getServer().getVersion());
        report.put("server", server);

        List<Map<String, Object>> plugins = new ArrayList<>();
        for (PluginScanResult r : results) {
            plugins.add(pluginJson(r));
        }
        report.put("plugins", plugins);

        long errors = results.stream().filter(r -> r.status() == PluginScanResult.Status.ERROR).count();
        long warnings = results.stream().filter(r -> r.status() == PluginScanResult.Status.WARNING).count();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("scanned", results.size());
        summary.put("errors", errors);
        summary.put("warnings", warnings);
        report.put("summary", summary);

        Path out = plugin.getDataFolder().toPath().resolve("report.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, GSON.toJson(report), StandardCharsets.UTF_8);
        return out;
    }

    private Map<String, Object> pluginJson(PluginScanResult r) {
        var meta = r.metadata();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("name", meta.name());
        p.put("version", meta.version());
        p.put("status", r.status().name());
        p.put("loaded", meta.loaded());
        p.put("enabled", meta.enabled());
        p.put("apiVersion", meta.apiVersion());
        p.put("mainClass", meta.mainClass());
        p.put("authors", meta.authors());
        p.put("depend", meta.depend());
        p.put("softDepend", meta.softDepend());
        p.put("jar", meta.jar() == null ? null : meta.jar().toString());
        var update = r.updateInfo();
        if (update != null && !"none".equals(update.provider())) {
            Map<String, Object> u = new LinkedHashMap<>();
            u.put("provider", update.provider());
            u.put("matchedName", update.matchedName());
            u.put("lastUpdatedMs", update.lastUpdatedMs());
            u.put("latestVersion", update.latestVersion());
            p.put("update", u);
        }
        p.put("issues", r.issues().stream().map(i -> {
            Map<String, Object> issue = new LinkedHashMap<>();
            issue.put("severity", i.severity().name());
            issue.put("code", i.code());
            issue.put("message", i.message());
            return issue;
        }).toList());
        return p;
    }
}
