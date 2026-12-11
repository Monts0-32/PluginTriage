package com.plugintriage.update;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.plugintriage.PluginTriage;
import com.plugintriage.util.RateLimiter;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Looks up a plugin's latest release on GitHub Releases when the
 * plugin.yml `website` field points to github.com. Uses the public
 * REST API ({@code /repos/{owner}/{repo}/releases/latest}) - no token
 * required for low volume.
 */
public final class GitHubReleaseChecker {

    private static final String GITHUB = "https://api.github.com";

    private final PluginTriage plugin;
    private final HttpClient http;
    private final RateLimiter limiter;

    public GitHubReleaseChecker(PluginTriage plugin, RateLimiter limiter) {
        this.plugin = plugin;
        this.limiter = limiter;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(plugin.httpTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * Returns the latest release info for the repo, or {@code null} if
     * the website isn't a GitHub URL or the API call fails.
     */
    public UpdateInfo lookup(String website) {
        String repoPath = parseGitHubRepo(website);
        if (repoPath == null) return null;
        try {
            limiter.acquire();
            HttpRequest request = HttpRequest.newBuilder(URI.create(GITHUB + "/repos/" + repoPath + "/releases/latest"))
                    .timeout(Duration.ofSeconds(plugin.httpTimeoutSeconds()))
                    .header("User-Agent", userAgent())
                    .header("Accept", "application/vnd.github+json")
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) return null;
            JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
            String tag = str(obj, "tag_name");
            long published = publishedMillis(obj);
            return new UpdateInfo("github", website, repoPath, published, tag.isEmpty() ? null : tag);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Pulls "owner/repo" out of a github.com website URL. */
    static String parseGitHubRepo(String url) {
        if (url == null) return null;
        int idx = url.indexOf("github.com/");
        if (idx < 0) return null;
        String tail = url.substring(idx + "github.com/".length());
        // Only strip if there's a path beyond owner/repo (two or more slashes).
        int firstSlash = tail.indexOf('/');
        if (firstSlash > 0) {
            int secondSlash = tail.indexOf('/', firstSlash + 1);
            if (secondSlash > 0) {
                tail = tail.substring(0, secondSlash);
            }
        }
        String[] parts = tail.split("/");
        if (parts.length < 2 || parts[0].isBlank() || parts[1].isBlank()) return null;
        return parts[0] + "/" + parts[1];
    }

    private static long publishedMillis(JsonObject obj) {
        if (!obj.has("published_at") || !obj.get("published_at").isJsonPrimitive()) return 0L;
        try {
            return java.time.Instant.parse(obj.get("published_at").getAsString()).toEpochMilli();
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String str(JsonObject o, String member) {
        return o.has(member) && o.get(member).isJsonPrimitive() ? o.get(member).getAsString() : "";
    }

    private String userAgent() {
        return "PluginDoctor/" + plugin.getPluginMeta().getVersion()
                + " (plugin health auditor; +https://github.com/Monts0-32/PluginTriage)";
    }
}
