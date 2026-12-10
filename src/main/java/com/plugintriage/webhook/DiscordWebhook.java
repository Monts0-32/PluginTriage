package com.plugintriage.webhook;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.plugintriage.PluginTriage;
import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginScanResult;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Posts a startup summary to a Discord webhook when the scan finds
 * warnings or errors. Configured via {@code webhook-url} in config.yml.
 *
 * <p>The summary is a single embed whose color reflects the worst
 * severity found (red for errors, yellow for warnings) and whose
 * description lists each flagged plugin with its most serious issue.
 */
public final class DiscordWebhook {

    /** Discord embed description limit. */
    private static final int DESCRIPTION_LIMIT = 4096;
    private static final int COLOR_ERROR = 0xE74C3C;   // red
    private static final int COLOR_WARNING = 0xF1C40F; // yellow

    private static final Gson GSON = new Gson();

    private final PluginTriage plugin;
    private final HttpClient http;

    public DiscordWebhook(PluginTriage plugin) {
        this.plugin = plugin;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(plugin.httpTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * Sends the summary for a finished scan. Must run on the worker
     * thread. Does nothing when the webhook is not configured, the scan
     * is clean, or Discord is unreachable (logged, never fatal).
     */
    public void sendStartupSummary(List<PluginScanResult> results) {
        String url = plugin.webhookUrl();
        if (url.isEmpty()) {
            return;
        }
        List<PluginScanResult> flagged = results.stream()
                .filter(r -> r.status() == PluginScanResult.Status.ERROR
                        || r.status() == PluginScanResult.Status.WARNING)
                .toList();
        if (flagged.isEmpty()) {
            return; // nothing worth paging anyone about
        }

        long errors = results.stream().filter(r -> r.status() == PluginScanResult.Status.ERROR).count();
        long warnings = results.stream().filter(r -> r.status() == PluginScanResult.Status.WARNING).count();
        boolean hasErrors = errors > 0;

        JsonObject payload = new JsonObject();
        JsonArray embeds = new JsonArray();
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "PluginTriage: " + errors + " error(s), " + warnings
                + " warning(s) on " + plugin.getServer().getName());
        embed.addProperty("color", hasErrors ? COLOR_ERROR : COLOR_WARNING);
        embed.addProperty("description", buildDescription(flagged));
        embed.addProperty("timestamp", Instant.now().toString());
        JsonObject footer = new JsonObject();
        footer.addProperty("text", results.size() + " plugins scanned");
        embed.add("footer", footer);
        embeds.add(embed);
        payload.add("embeds", embeds);

        post(url, GSON.toJson(payload));
    }

    /** Builds "- **Name** v1.2 - [WARN] message" lines, truncated to Discord's limit. */
    private String buildDescription(List<PluginScanResult> flagged) {
        StringBuilder sb = new StringBuilder();
        int omitted = 0;
        for (PluginScanResult r : flagged) {
            Issue worst = r.worstIssue();
            String line = "- **" + r.metadata().name() + "** v" + r.metadata().version()
                    + " - [" + worst.severity() + "] " + worst.message() + "\n";
            if (sb.length() + line.length() > DESCRIPTION_LIMIT - 32) {
                omitted++;
                continue;
            }
            sb.append(line);
        }
        if (omitted > 0) {
            sb.append("+ ").append(omitted).append(" more (see /plugintriage export)");
        }
        return sb.toString();
    }

    private void post(String url, String json) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(plugin.httpTimeoutSeconds()))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "PluginTriage")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                plugin.getLogger().warning("Discord webhook returned HTTP "
                        + response.statusCode() + " - check webhook-url.");
            } else {
                plugin.getLogger().info("Discord webhook summary delivered.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            plugin.getLogger().warning("Could not reach Discord webhook: " + e.getMessage());
        }
    }
}
