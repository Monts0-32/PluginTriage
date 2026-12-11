package com.plugintriage.update;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.plugintriage.PluginTriage;
import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginScanResult;
import com.plugintriage.util.RateLimiter;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Looks up each plugin on Modrinth and (community API) Spiget to find its
 * last release date, then flags plugins that have not been updated in a
 * configurable number of days ("stale").
 *
 * <p>Details:
 * <ul>
 *   <li>All HTTP runs on PluginTriage's single worker thread; requests are
 *       spaced at least {@code http-rate-limit-ms} apart (default 1/sec).</li>
 *   <li>Results are cached in
 *       {@code plugins/PluginTriage/cache/update-checks.json} for
 *       {@code api-cache-ttl-hours} (default 24h), so restarts and repeated
 *       scans do not re-hit the APIs.</li>
 *   <li>"Not found" results are cached too; network errors are not, so a
 *       temporary outage does not stick for a day.</li>
 * </ul>
 */
public final class UpdateChecker {

    private static final String MODRINTH = "https://api.modrinth.com/v2";
    private static final String SPIGET = "https://api.spiget.org/v2";
    private static final Gson GSON = new Gson();

    private final PluginTriage plugin;
    private final HttpClient http;
    private final RateLimiter limiter;
    private final GitHubReleaseChecker github;
    private final Path cacheFile;

    public UpdateChecker(PluginTriage plugin, RateLimiter limiter, GitHubReleaseChecker github) {
        this.plugin = plugin;
        this.limiter = limiter;
        this.github = github;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(plugin.httpTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.cacheFile = plugin.getDataFolder().toPath()
                .resolve("cache").resolve("update-checks.json");
    }

    /**
     * Runs update lookups for all scanned plugins. Must be called on the
     * worker thread (single-threaded, keeps the rate limiter honest).
     * Mutates and returns {@code results}.
     */
    public List<PluginScanResult> apply(List<PluginScanResult> results) {
        Map<String, JsonObject> cache = loadCache();
        Map<String, JsonObject> dirty = new LinkedHashMap<>();

        for (PluginScanResult r : results) {
            String name = r.metadata().name();
            if (name.isBlank()) {
                continue;
            }
            String key = normalize(name);
            try {
                JsonObject entry = freshEntry(cache, key, dirty);
                UpdateInfo info = infoFrom(entry);
                // GitHub fallback: if Modrinth/Spiget didn't find the plugin
                // and the plugin.yml declares a github.com website, look up
                // GitHub Releases directly.
                if ("none".equals(info.provider())) {
                    String website = r.metadata().website();
                    if (website != null && website.contains("github.com/")) {
                        UpdateInfo gh = github.lookup(website);
                        if (gh != null) {
                            info = gh;
                            dirty.put(key, entry(gh, true));
                        }
                    }
                }
                r.updateInfo(info);
                flag(r, info);
            } catch (Exception e) {
                // Never cache transient failures; just skip this plugin.
                plugin.getLogger().fine("Update lookup failed for " + name + ": " + e.getMessage());
                r.updateInfo(UpdateInfo.none());
            }
        }

        if (!dirty.isEmpty()) {
            cache.putAll(dirty);
            saveCache(cache);
        }
        return results;
    }

    // ---------------------------------------------------------------------
    // Cache handling
    // ---------------------------------------------------------------------

    /** Returns a fresh cache entry for the key, hitting the APIs if needed. */
    private JsonObject freshEntry(Map<String, JsonObject> cache, String key, Map<String, JsonObject> dirty) {
        JsonObject cached = cache.get(key);
        if (cached != null && isFresh(cached)) {
            return cached;
        }
        JsonObject entry = lookup(key);
        dirty.put(key, entry);
        return entry;
    }

    private boolean isFresh(JsonObject entry) {
        long checkedAt = entry.has("checkedAtMs") ? entry.get("checkedAtMs").getAsLong() : 0L;
        long ttlMs = TimeUnit.HOURS.toMillis(plugin.apiCacheTtlHours());
        return System.currentTimeMillis() - checkedAt < ttlMs;
    }

    private Map<String, JsonObject> loadCache() {
        Map<String, JsonObject> map = new HashMap<>();
        if (!Files.exists(cacheFile)) {
            return map;
        }
        try {
            JsonObject root = JsonParser
                    .parseString(Files.readString(cacheFile, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (var e : root.entrySet()) {
                if (e.getValue().isJsonObject()) {
                    map.put(e.getKey(), e.getValue().getAsJsonObject());
                }
            }
        } catch (Exception e) {
            plugin.getLogger().fine("Could not read update cache: " + e.getMessage());
        }
        return map;
    }

    private void saveCache(Map<String, JsonObject> cache) {
        try {
            Files.createDirectories(cacheFile.getParent());
            JsonObject root = new JsonObject();
            for (var e : cache.entrySet()) {
                root.add(e.getKey(), e.getValue());
            }
            Files.writeString(cacheFile, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write update cache: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------------
    // Lookups: Modrinth first, then Spiget
    // ---------------------------------------------------------------------

    /** Looks the name up on Modrinth, then Spiget. Returns a cache entry (never null). */
    private JsonObject lookup(String key) {
        UpdateInfo info = null;
        try {
            info = lookupModrinth(key);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                return entry(UpdateInfo.none(), false);
            }
        }
        if (info == null) {
            try {
                info = lookupSpiget(key);
            } catch (IOException | InterruptedException e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    return entry(UpdateInfo.none(), false);
                }
            }
        }
        boolean found = info != null && !"none".equals(info.provider());
        return entry(found ? info : UpdateInfo.none(), found);
    }

    /** Modrinth search; returns null when no project matches. */
    private UpdateInfo lookupModrinth(String key) throws IOException, InterruptedException {
        // facets=[["project_type:plugin","project_type:mod"]] - plugins and hybrid mods
        String facets = URLEncoder.encode("[[\"project_type:plugin\",\"project_type:mod\"]]", StandardCharsets.UTF_8);
        String query = URLEncoder.encode(key, StandardCharsets.UTF_8);
        String url = MODRINTH + "/search?limit=5&facets=" + facets + "&query=" + query;
        JsonObject json = getJson(url);
        if (json == null || !json.has("hits") || !json.get("hits").isJsonArray()) {
            return null;
        }
        for (JsonElement el : json.getAsJsonArray("hits")) {
            JsonObject hit = el.getAsJsonObject();
            String title = str(hit, "title");
            String slug = str(hit, "slug");
            String id = str(hit, "project_id");
            String modified = str(hit, "date_modified");
            if (id.isEmpty() || !nameMatches(key, title)) {
                continue;
            }
            Long lastUpdated = null;
            try {
                if (!modified.isEmpty()) {
                    lastUpdated = Instant.parse(modified).toEpochMilli();
                }
            } catch (Exception ignored) {
                // leave null
            }
            return new UpdateInfo("modrinth", title, id, lastUpdated, null);
        }
        return null;
    }

    /** Spiget (community Spigot API) search; returns null when no resource matches. */
    private UpdateInfo lookupSpiget(String key) throws IOException, InterruptedException {
        String search = URLEncoder.encode(key, StandardCharsets.UTF_8);
        JsonArray hits = getJsonArray(SPIGET + "/search/resources/" + search + "?size=5");
        if (hits == null) {
            return null;
        }
        for (JsonElement el : hits) {
            JsonObject hit = el.getAsJsonObject();
            String title = str(hit, "name");
            String id = hit.has("id") ? String.valueOf(hit.get("id").getAsLong()) : "";
            if (id.isEmpty() || !nameMatches(key, title)) {
                continue;
            }
            Long lastUpdated = null;
            String latest = null;
            JsonObject detail = getJson(SPIGET + "/resources/" + id + "?fields=id,name,lastUpdate,version");
            if (detail != null) {
                if (detail.has("lastUpdate") && detail.get("lastUpdate").isJsonPrimitive()) {
                    lastUpdated = detail.get("lastUpdate").getAsLong();
                }
                if (detail.has("version")) {
                    JsonElement v = detail.get("version");
                    latest = v.isJsonPrimitive() ? v.getAsString() : null;
                }
            }
            return new UpdateInfo("spiget", title, id, lastUpdated, latest);
        }
        return null;
    }

    // ---------------------------------------------------------------------
    // Flagging
    // ---------------------------------------------------------------------

    private void flag(PluginScanResult r, UpdateInfo info) {
        if ("none".equals(info.provider())) {
            return; // no data - say nothing in the table, detail view shows "unknown"
        }
        if (info.latestVersion() != null && !info.latestVersion().isBlank()
                && !info.latestVersion().equalsIgnoreCase(r.metadata().version())) {
            r.add(Issue.info("UPDATE_AVAILABLE",
                    "Newer version available: " + info.latestVersion()
                            + " (installed: " + r.metadata().version() + ").",
                    "update available: " + info.latestVersion()));
        }
        if (info.lastUpdatedMs() == null) {
            return;
        }
        long days = (System.currentTimeMillis() - info.lastUpdatedMs()) / TimeUnit.DAYS.toMillis(1);
        int threshold = plugin.staleThresholdDays();
        if (days >= threshold) {
            r.add(Issue.warn("STALE",
                    "Stale: last update " + days + " days ago (" + info.provider() + ").",
                    "stale (" + days + " days without update)"));
        }
    }

    // ---------------------------------------------------------------------
    // HTTP plumbing
    // ---------------------------------------------------------------------

    /** GET returning a parsed JsonObject, or null on any non-200/body problem. */
    private JsonObject getJson(String url) throws IOException, InterruptedException {
        JsonElement el = getJsonElement(url);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    private JsonArray getJsonArray(String url) throws IOException, InterruptedException {
        JsonElement el = getJsonElement(url);
        return el != null && el.isJsonArray() ? el.getAsJsonArray() : null;
    }

    /** Rate-limited GET. Returns the parsed body element or null on non-200. */
    private JsonElement getJsonElement(String url) throws IOException, InterruptedException {
        limiter.acquire();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(plugin.httpTimeoutSeconds()))
                .header("User-Agent", userAgent())
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            plugin.getLogger().fine("HTTP " + response.statusCode() + " from " + shorten(url));
            return null;
        }
        return JsonParser.parseString(response.body());
    }

    private String userAgent() {
        return "PluginTriage/" + plugin.getPluginMeta().getVersion()
                + " (plugin health auditor; +https://github.com/Monts0-32/PluginTriage)";
    }

    private static String shorten(String url) {
        return url.length() > 60 ? url.substring(0, 57) + "..." : url;
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private JsonObject entry(UpdateInfo info, boolean found) {
        JsonObject o = new JsonObject();
        o.addProperty("provider", info.provider());
        if (info.matchedName() != null) {
            o.addProperty("matchedName", info.matchedName());
        }
        if (info.externalId() != null) {
            o.addProperty("externalId", info.externalId());
        }
        if (info.lastUpdatedMs() != null) {
            o.addProperty("lastUpdatedMs", info.lastUpdatedMs());
        }
        if (info.latestVersion() != null) {
            o.addProperty("latestVersion", info.latestVersion());
        }
        o.addProperty("found", found);
        o.addProperty("checkedAtMs", System.currentTimeMillis());
        return o;
    }

    private UpdateInfo infoFrom(JsonObject entry) {
        if (!entry.has("found") || !entry.get("found").getAsBoolean()) {
            return UpdateInfo.none();
        }
        return new UpdateInfo(
                str(entry, "provider"),
                str(entry, "matchedName"),
                str(entry, "externalId"),
                entry.has("lastUpdatedMs") ? entry.get("lastUpdatedMs").getAsLong() : null,
                str(entry, "latestVersion").isEmpty() ? null : str(entry, "latestVersion"));
    }

    private static String str(JsonObject o, String member) {
        return o.has(member) && o.get(member).isJsonPrimitive() ? o.get(member).getAsString() : "";
    }

    /** Normalized form used for matching and cache keys. */
    private static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** True only when the project title is the same name as the plugin (normalized). */
    private static boolean nameMatches(String pluginKey, String title) {
        return pluginKey.equals(normalize(title));
    }
}
