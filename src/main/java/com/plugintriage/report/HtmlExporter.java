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
 * Single self-contained HTML report with inline CSS. Each plugin is a
 * collapsible {@code <details>} block colored by risk level.
 */
public final class HtmlExporter {

    private final PluginTriage plugin;

    public HtmlExporter(PluginTriage plugin) {
        this.plugin = plugin;
    }

    public Path export(List<PluginScanResult> results) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
                .append("<title>PluginTriage report</title>")
                .append("<style>")
                .append("body{font-family:system-ui,Segoe UI,sans-serif;max-width:960px;margin:24px auto;color:#222}")
                .append("h1{margin:0 0 8px}header{color:#555;margin-bottom:24px}")
                .append(".summary{margin-bottom:16px}.summary span{margin-right:18px}")
                .append(".p0{color:#2a9d3f}.p1{color:#2a9d3f}.p2{color:#d68000}.p3{color:#cc5500}.p4{color:#b22}")
                .append("details{border:1px solid #ddd;border-radius:6px;padding:8px 12px;margin:8px 0;background:#fafafa}")
                .append("details.warn{border-color:#d68000}details.err{border-color:#b22;background:#fff5f5}")
                .append("summary{cursor:pointer;font-weight:600}")
                .append("ul.issues{margin:8px 0 0;padding-left:18px}")
                .append("li.info{color:#2a9d3f}li.warn{color:#d68000}li.err{color:#b22}")
                .append("code,small{font-family:Consolas,Menlo,monospace;color:#555}")
                .append(".risk{display:inline-block;padding:2px 8px;border-radius:10px;font-size:0.85em;color:#fff;margin-left:8px}")
                .append(".rSAFE{background:#2a9d3f}.rLOW{background:#5aad52}.rMED{background:#d68000}.rHIGH{background:#cc5500}.rCRITICAL{background:#b22}")
                .append("</style></head><body>");

        long errors = results.stream().filter(r -> r.status() == PluginScanResult.Status.ERROR).count();
        long warnings = results.stream().filter(r -> r.status() == PluginScanResult.Status.WARNING).count();
        long healthy = results.stream().filter(r -> r.issues().isEmpty()).count();

        sb.append("<h1>PluginTriage report</h1>")
                .append("<header>")
                .append("PluginDoctor ").append(plugin.getPluginMeta().getVersion())
                .append(" - server ").append(plugin.getServer().getMinecraftVersion())
                .append(" - ").append(Instant.now())
                .append("</header>")
                .append("<div class=\"summary\">")
                .append("<span><b>").append(results.size()).append("</b> plugins</span>")
                .append("<span class=\"p4\"><b>").append(errors).append("</b> errors</span>")
                .append("<span class=\"p3\"><b>").append(warnings).append("</b> warnings</span>")
                .append("<span class=\"p0\"><b>").append(healthy).append("</b> healthy</span>")
                .append("</div>");

        // Sort: errors first, then warnings, info, healthy.
        List<PluginScanResult> ordered = results.stream()
                .sorted((a, b) -> Integer.compare(
                        switch (a.status()) {
                            case ERROR -> 0; case WARNING -> 1; case INFO -> 2; case HEALTHY -> 3;
                        },
                        switch (b.status()) {
                            case ERROR -> 0; case WARNING -> 1; case INFO -> 2; case HEALTHY -> 3;
                        }))
                .toList();

        for (PluginScanResult r : ordered) {
            String risk = r.risk().level().name();
            String open = (r.status() == PluginScanResult.Status.ERROR) ? " err" : (r.status() == PluginScanResult.Status.WARNING) ? " warn" : "";
            sb.append("<details class=\"").append("plugin").append(open).append("\">");
            sb.append("<summary>")
                    .append(escape(r.metadata().name()))
                    .append(" v").append(escape(r.metadata().version()))
                    .append(" <span class=\"risk r").append(risk).append("\">")
                    .append(risk).append("</span>")
                    .append("</summary>");
            sb.append("<p>Status: <b>").append(r.status()).append("</b> · Loaded: ").append(r.metadata().loaded())
                    .append(" · Enabled: ").append(r.metadata().enabled()).append("</p>");
            if (r.metadata().apiVersion() != null) {
                sb.append("<p>api-version: <code>").append(escape(r.metadata().apiVersion())).append("</code></p>");
            }
            if (!r.issues().isEmpty()) {
                sb.append("<ul class=\"issues\">");
                for (var i : r.issues()) {
                    String cls = i.severity().name().toLowerCase();
                    sb.append("<li class=\"").append(cls).append("\">")
                            .append("<b>[").append(i.code()).append("]</b> ")
                            .append(escape(i.message())).append("</li>");
                }
                sb.append("</ul>");
            } else {
                sb.append("<p><i>No issues found.</i></p>");
            }
            sb.append("</details>");
        }

        sb.append("</body></html>");
        Path out = plugin.getDataFolder().toPath().resolve("report.html");
        Files.createDirectories(out.getParent());
        Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
        return out;
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
