package com.plugindoctor.staging;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.plugindoctor.PluginDoctor;
import com.plugindoctor.model.PluginScanResult;
import com.plugindoctor.update.UpdateInfo;
import com.plugindoctor.util.RateLimiter;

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
import java.util.List;

/**
 * Optional update staging: downloads the latest release of a plugin from
 * Modrinth or Spiget into {@code plugins/PluginDoctor/staged/} so the
 * server owner can review and apply it manually.
 *
 * <p>Safety rules:
 * <ul>
 *   <li>Only runs when {@code auto-stage: true} in config.yml.</li>
 *   <li>The running plugin JAR is NEVER touched, replaced, or deleted -
 *       files land only in the staged/ subfolder.</li>
 *   <li>Files already staged are not downloaded again.</li>
 * </ul>
 */
public final class UpdateStager {

    private static final String MODRINTH = "https://api.modrinth.com/v2";
    private static final String SPIGET = "https://api.spiget.org/v2";

    private final PluginDoctor plugin;
    private final HttpClient http;
    private final RateLimiter limiter;

    public UpdateStager(PluginDoctor plugin, RateLimiter limiter) {
        this.plugin = plugin;
        this.limiter = limiter;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(plugin.httpTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * Stages updates for every plugin whose lookup found a newer release.
     * Runs on the worker thread; failures are logged and skipped, never fatal.
     */
    public void apply(List<PluginScanResult> results) {
        if (!plugin.autoStage()) {
            return;
        }
        for (PluginScanResult r : results) {
            UpdateInfo info = r.updateInfo();
            if (info == null || "none".equals(info.provider())) {
                continue;
            }
            try {
                switch (info.provider()) {
                    case "modrinth" -> stageModrinth(r, info);
                    case "spiget" -> stageSpiget(r, info);
                    default -> { /* unknown provider */ }
                }
            } catch (Exception e) {
                plugin.getLogger().fine("Staging failed for " + r.metadata().name()
                        + ": " + e.getMessage());
            }
        }
    }

    // ---------------------------------------------------------------------
    // Modrinth
    // ---------------------------------------------------------------------

    private void stageModrinth(PluginScanResult r, UpdateInfo info) throws Exception {
        String id = info.externalId();
        if (id == null || id.isBlank()) {
            return;
        }
        // Latest version compatible with the running server + Paper/Spigot loader.
        String gameVersions = URLEncoder.encode(
                "[\"" + plugin.getServer().getMinecraftVersion() + "\"]", StandardCharsets.UTF_8);
        String loaders = URLEncoder.encode("[\"paper\",\"spigot\",\"bukkit\"]", StandardCharsets.UTF_8);
        String url = MODRINTH + "/project/" + id + "/version?game_versions=" + gameVersions
                + "&loaders=" + loaders;

        JsonArray versions = getJsonArray(url);
        if (versions == null || versions.isEmpty()) {
            return;
        }
        JsonObject latest = versions.get(0).getAsJsonObject();
        String versionNumber = str(latest, "version_number");
        if (versionNumber.isEmpty() || sameVersion(versionNumber, r.metadata().version())) {
            return; // already up to date
        }

        JsonObject file = pickFile(latest);
        if (file == null) {
            return;
        }
        String downloadUrl = str(file, "url");
        String fileName = str(file, "filename");
        if (downloadUrl.isEmpty() || fileName.isEmpty()) {
            return;
        }
        Path target = stagedDir().resolve(fileName);
        if (Files.exists(target)) {
            return; // already staged previously
        }
        download(downloadUrl, target);
        logStaged(r, versionNumber, fileName);
    }

    private static JsonObject pickFile(JsonObject version) {
        if (!version.has("files") || !version.get("files").isJsonArray()) {
            return null;
        }
        JsonObject primary = null;
        JsonObject first = null;
        for (JsonElement el : version.getAsJsonArray("files")) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject f = el.getAsJsonObject();
            if (first == null) {
                first = f;
            }
            if (f.has("primary") && f.get("primary").getAsBoolean()) {
                primary = f;
            }
        }
        return primary != null ? primary : first;
    }

    // ---------------------------------------------------------------------
    // Spiget
    // ---------------------------------------------------------------------

    private void stageSpiget(PluginScanResult r, UpdateInfo info) throws Exception {
        String id = info.externalId();
        if (id == null || id.isBlank()) {
            return;
        }
        String latest = info.latestVersion();
        if (latest == null) {
            JsonObject detail = getJson(SPIGET + "/resources/" + id + "?fields=id,name,version");
            if (detail != null && detail.has("version") && detail.get("version").isJsonPrimitive()) {
                latest = detail.get("version").getAsString();
            }
        }
        if (latest == null || sameVersion(latest, r.metadata().version())) {
            return; // already up to date
        }

        String fileName = sanitize(r.metadata().name()) + "-" + sanitize(latest) + ".jar";
        Path target = stagedDir().resolve(fileName);
        if (Files.exists(target)) {
            return;
        }
        // Spiget proxies the download and redirects to the real file.
        download(SPIGET + "/resources/" + id + "/download", target);
        logStaged(r, latest, fileName);
    }

    // ---------------------------------------------------------------------
    // Download plumbing
    // ---------------------------------------------------------------------

    private void download(String url, Path target) throws Exception {
        limiter.acquire();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", userAgent())
                .GET()
                .build();
        Files.createDirectories(target.getParent());
        HttpResponse<Path> response =
                http.send(request, HttpResponse.BodyHandlers.ofFile(target));
        if (response.statusCode() / 100 != 2) {
            Files.deleteIfExists(target);
            throw new IOException("HTTP " + response.statusCode());
        }
        if (!Files.exists(target) || Files.size(target) < 1024) {
            Files.deleteIfExists(target);
            throw new IOException("downloaded file is empty or missing");
        }
    }

    private void logStaged(PluginScanResult r, String version, String fileName) {
        plugin.getLogger().info("Updated version of " + r.metadata().name() + " (v" + version
                + ") available in staged/ - restart to apply (" + fileName + ").");
    }

    private Path stagedDir() {
        return plugin.getDataFolder().toPath().resolve("staged");
    }

    private String userAgent() {
        return "PluginDoctor/" + plugin.getPluginMeta().getVersion()
                + " (plugin health auditor; +https://github.com/Monts0-32/PluginTriage)";
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private JsonObject getJson(String url) throws Exception {
        limiter.acquire();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(plugin.httpTimeoutSeconds()))
                .header("User-Agent", userAgent())
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            return null;
        }
        JsonElement el = JsonParser.parseString(response.body());
        return el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    private JsonArray getJsonArray(String url) throws Exception {
        limiter.acquire();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(plugin.httpTimeoutSeconds()))
                .header("User-Agent", userAgent())
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            return null;
        }
        JsonElement el = JsonParser.parseString(response.body());
        return el.isJsonArray() ? el.getAsJsonArray() : null;
    }

    /** Loose version equality ("1.2" == "v1.2" == "1.2.0"). */
    private static boolean sameVersion(String a, String b) {
        return normalizeVersion(a).equals(normalizeVersion(b)) && !normalizeVersion(a).isEmpty();
    }

    private static String normalizeVersion(String v) {
        if (v == null) {
            return "";
        }
        String s = v.trim().toLowerCase();
        if (s.startsWith("v")) {
            s = s.substring(1);
        }
        while (s.endsWith(".0")) {
            s = s.substring(0, s.length() - 2);
        }
        return s;
    }

    private static String sanitize(String s) {
        return s == null ? "" : s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String str(JsonObject o, String member) {
        return o.has(member) && o.get(member).isJsonPrimitive() ? o.get(member).getAsString() : "";
    }
}
