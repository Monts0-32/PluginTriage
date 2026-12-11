package com.plugintriage.scan;

import com.google.gson.JsonObject;
import com.plugintriage.PluginTriage;
import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginMetadata;
import com.plugintriage.model.PluginScanResult;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Scans every JAR in the {@code plugins/} directory, parses its descriptor
 * (plugin.yml or fabric.mod.json), and cross-references it with the plugins
 * Bukkit actually loaded.
 *
 * <p>Descriptor parsing is done off the main thread; Bukkit runtime state is
 * snapshotted on the main thread before the async work starts. The scan
 * methods below must therefore be called from the main thread (command
 * handlers and ServerLoadEvent qualify).
 */
public final class PluginScanner {

    private final PluginTriage plugin;
    private final Executor executor;

    public PluginScanner(PluginTriage plugin, Executor executor) {
        this.plugin = plugin;
        this.executor = executor;
    }

    /**
     * Runs a full scan asynchronously.
     *
     * @return a future completing with one result per scanned plugin
     */
    public CompletableFuture<List<PluginScanResult>> scanAsync() {
        // Snapshot Bukkit state on the calling (main) thread.
        Map<String, PluginMetadata> loadedByName = snapshotLoadedPlugins();
        Path pluginsDir = plugin.getDataFolder().toPath().getParent();

        return CompletableFuture.supplyAsync(() -> scanDirectory(pluginsDir, loadedByName), executor);
    }

    // ---------------------------------------------------------------------
    // Main-thread snapshot
    // ---------------------------------------------------------------------

    /** Extracts everything we need to know about loaded plugins, on the main thread. */
    @SuppressWarnings("deprecation") // PluginDescriptionFile is still the richest source; Paper's PluginMeta lacks loadbefore
    private Map<String, PluginMetadata> snapshotLoadedPlugins() {
        Map<String, PluginMetadata> map = new HashMap<>();
        for (Plugin p : plugin.getServer().getPluginManager().getPlugins()) {
            PluginDescriptionFile desc = p.getDescription();
            PluginMetadata meta = new PluginMetadata();
            meta.name(desc.getName());
            meta.version(desc.getVersion() == null ? "" : desc.getVersion());
            meta.mainClass(desc.getMain() == null ? "" : desc.getMain());
            meta.apiVersion(desc.getAPIVersion());
            if (desc.getAuthors() != null) {
                meta.authors().addAll(desc.getAuthors());
            }
            if (desc.getDepend() != null) {
                meta.depend().addAll(desc.getDepend());
            }
            if (desc.getSoftDepend() != null) {
                meta.softDepend().addAll(desc.getSoftDepend());
            }
            if (desc.getLoadBefore() != null) {
                meta.loadBefore().addAll(desc.getLoadBefore());
            }
            try {
                String website = desc.getWebsite();
                if (website != null && !website.isBlank()) {
                    meta.website(website);
                }
            } catch (Throwable ignored) {
                // older PluginDescriptionFile without getWebsite
            }
            meta.source(PluginMetadata.Source.PLUGIN_YML);
            meta.loaded(true);
            meta.enabled(p.isEnabled());
            map.put(key(desc.getName()), meta);
        }
        return map;
    }

    // ---------------------------------------------------------------------
    // Directory scan (async)
    // ---------------------------------------------------------------------

    private List<PluginScanResult> scanDirectory(Path pluginsDir, Map<String, PluginMetadata> loadedByName) {
        List<PluginScanResult> results = new ArrayList<>();
        if (pluginsDir == null || !Files.isDirectory(pluginsDir)) {
            plugin.getLogger().warning("plugins directory not found: " + pluginsDir);
            return results;
        }

        Set<String> seenNames = new HashSet<>();
        try (var stream = Files.newDirectoryStream(pluginsDir, "*.jar")) {
            List<Path> jars = new ArrayList<>();
            stream.forEach(jars::add);
            for (Path jar : jars) {
                PluginScanResult result = scanJar(jar, loadedByName);
                if (result != null) {
                    results.add(result);
                }
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not list plugins directory: " + e.getMessage());
        }

        // Detect duplicate declarations of the same plugin name.
        Map<String, List<PluginScanResult>> byName = new HashMap<>();
        for (PluginScanResult r : results) {
            byName.computeIfAbsent(key(r.metadata().name()), k -> new ArrayList<>()).add(r);
        }
        for (List<PluginScanResult> group : byName.values()) {
            if (group.size() > 1) {
                for (PluginScanResult r : group) {
                    r.add(Issue.error("DUPLICATE_PLUGIN",
                            "Another JAR in plugins/ declares the same name: " + r.metadata().name(),
                            "duplicate plugin name"));
                }
            }
        }

        results.sort(Comparator
                .comparingInt((PluginScanResult r) -> r.status().ordinal())
                .thenComparing(r -> r.metadata().name().toLowerCase(Locale.ROOT)));
        return results;
    }

    /** Scans a single JAR. Returns null if the file cannot be opened at all. */
    private PluginScanResult scanJar(Path jar, Map<String, PluginMetadata> loadedByName) {
        PluginMetadata meta = parseDescriptor(jar);

        PluginMetadata runtime = loadedByName.get(key(meta.name()));
        if (runtime != null) {
            // Prefer runtime data for anything the plugin declared.
            meta.loaded(true);
            meta.enabled(runtime.enabled());
            if (runtime.jar() != null) {
                meta.jar(runtime.jar());
            }
        } else if (meta.source() == PluginMetadata.Source.FABRIC_MOD_JSON) {
            meta.loaded(false);
            // A bundled mod without a Bukkit plugin.yml can't be loaded by
            // Paper on its own - informational unless we know better.
            meta.name(meta.name().isEmpty() ? jar.getFileName().toString() : meta.name());
            PluginScanResult result = new PluginScanResult(meta);
            result.add(Issue.info("BUNDLED_MOD",
                    "Ships a fabric.mod.json (bundled mod); not managed as a Bukkit plugin.",
                    "bundled mod, not a Bukkit plugin"));
            return result;
        }

        PluginScanResult result = new PluginScanResult(meta);
        if (meta.source() == PluginMetadata.Source.UNKNOWN) {
            result.add(Issue.error("NO_DESCRIPTOR",
                    "No plugin.yml or fabric.mod.json found - Bukkit cannot load this JAR.",
                    "no plugin.yml found"));
        } else if (!meta.loaded()) {
            result.add(Issue.error("FAILED_TO_LOAD",
                    "Present in plugins/ but not loaded by the server "
                            + "(broken plugin.yml, main class threw, or incompatible api-version).",
                    "failed to load"));
        } else if (!meta.enabled()) {
            result.add(Issue.warn("NOT_ENABLED",
                    "Loaded but currently disabled.",
                    "loaded but disabled"));
        }
        return result;
    }

    // ---------------------------------------------------------------------
    // Descriptor parsing
    // ---------------------------------------------------------------------

    /** Reads plugin.yml / fabric.mod.json from the given JAR. */
    private PluginMetadata parseDescriptor(Path jar) {
        PluginMetadata meta = new PluginMetadata();
        meta.jar(jar);
        try (JarFile jf = new JarFile(jar.toFile())) {
            JarEntry pluginYml = jf.getJarEntry("plugin.yml");
            if (pluginYml != null) {
                try (InputStream in = jf.getInputStream(pluginYml)) {
                    parsePluginYml(meta, in);
                    meta.source(PluginMetadata.Source.PLUGIN_YML);
                }
                return meta;
            }
            JarEntry fabricMod = jf.getJarEntry("fabric.mod.json");
            if (fabricMod != null) {
                try (InputStream in = jf.getInputStream(fabricMod)) {
                    parseFabricModJson(meta, in);
                    meta.source(PluginMetadata.Source.FABRIC_MOD_JSON);
                }
                return meta;
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Could not read " + jar.getFileName() + ": " + e.getMessage());
        }
        return meta;
    }

    private void parsePluginYml(PluginMetadata meta, InputStream in) {
        YamlConfiguration yaml =
                YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        meta.name(yaml.getString("name", ""));
        meta.version(yaml.getString("version", ""));
        meta.mainClass(yaml.getString("main", ""));
        meta.apiVersion(yaml.getString("api-version"));
        meta.authors().addAll(yaml.getStringList("authors"));
        String singleAuthor = yaml.getString("author", "");
        if (!singleAuthor.isBlank()) {
            meta.authors().add(singleAuthor);
        }
        meta.depend().addAll(yaml.getStringList("depend"));
        meta.softDepend().addAll(yaml.getStringList("softdepend"));
        meta.loadBefore().addAll(yaml.getStringList("loadbefore"));
        meta.website(yaml.getString("website"));
    }

    private void parseFabricModJson(PluginMetadata meta, InputStream in) {
        JsonObject json = com.google.gson.JsonParser
                .parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                .getAsJsonObject();
        meta.name(orEmpty(json, "id"));
        meta.version(orEmpty(json, "version"));
        // fabric.mod.json has no single main class; use the first "main" entrypoint if present.
        if (json.has("entrypoints") && json.get("entrypoints").isJsonObject()) {
            JsonObject eps = json.getAsJsonObject("entrypoints");
            if (eps.has("main") && eps.get("main").isJsonArray() && !eps.getAsJsonArray("main").isEmpty()) {
                meta.mainClass(eps.getAsJsonArray("main").get(0).getAsString());
            }
        }
        if (json.has("authors") && json.get("authors").isJsonArray()) {
            for (var el : json.getAsJsonArray("authors")) {
                if (el.isJsonObject() && el.getAsJsonObject().has("name")) {
                    meta.authors().add(el.getAsJsonObject().get("name").getAsString());
                } else if (el.isJsonPrimitive()) {
                    meta.authors().add(el.getAsString());
                }
            }
        }
        if (json.has("depends") && json.get("depends").isJsonObject()) {
            JsonObject depends = json.getAsJsonObject("depends");
            for (var entry : depends.entrySet()) {
                meta.depend().add(entry.getKey());
            }
        }
    }

    private static String orEmpty(JsonObject json, String member) {
        return json.has(member) && json.get(member).isJsonPrimitive()
                ? json.get(member).getAsString() : "";
    }

    private static String key(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }
}
