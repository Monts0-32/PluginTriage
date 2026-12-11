package com.plugintriage.libraries;

import com.plugintriage.PluginTriage;
import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginMetadata;
import com.plugintriage.model.PluginScanResult;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarFile;

/**
 * Scans each loaded plugin's JAR for top-level package prefixes and
 * flags shared prefixes as MEDIUM-risk shading collisions.
 *
 * <p>An ignore-list ({@code plugintriage.libraries.ignore-prefixes} in
 * config.yml) suppresses prefixes known to be safe (e.g. common MC
 * utilities everyone shades).
 */
public final class LibraryScanner {

    private final PluginTriage plugin;
    private final Set<String> ignorePrefixes;

    public LibraryScanner(PluginTriage plugin) {
        this.plugin = plugin;
        this.ignorePrefixes = new HashSet<>();
        List<String> cfg = plugin.getConfig().getStringList("plugintriage.libraries.ignore-prefixes");
        for (String s : cfg) {
            if (s != null && !s.isBlank()) {
                ignorePrefixes.add(s.replace('.', '/'));
            }
        }
    }

    /** Scans every loaded plugin's JAR for package prefixes. Adds issues in place. */
    public void apply(List<PluginScanResult> results) {
        // prefix -> set of plugin names
        Map<String, Set<String>> prefixOwners = new HashMap<>();
        // Also stash the prefix map on the result for the report.
        Map<String, Set<String>> prefixesByPlugin = new HashMap<>();

        for (PluginScanResult r : results) {
            PluginMetadata meta = r.metadata();
            if (!meta.loaded() || meta.jar() == null) {
                continue;
            }
            Set<String> prefixes = collectPrefixes(meta);
            prefixesByPlugin.put(meta.name(), prefixes);
            for (String p : prefixes) {
                prefixOwners.computeIfAbsent(p, k -> new TreeSet<>()).add(meta.name());
            }
        }

        // Flag MEDIUM for any prefix present in 2+ plugins that isn't ignored.
        for (var e : prefixOwners.entrySet()) {
            if (e.getValue().size() < 2) continue;
            if (ignorePrefixes.contains(e.getKey())) continue;
            for (String pluginName : e.getValue()) {
                PluginScanResult r = findByName(results, pluginName);
                if (r != null) {
                    String note = "Top-level package '" + e.getKey().replace('/', '.') + "' shipped by "
                            + e.getValue().size() + " plugins - classloader shading risk.";
                    r.add(Issue.warn("SHADING_COLLISION", note,
                            "shares library: " + e.getKey().replace('/', '.')));
                }
            }
        }
    }

    /** Top-level package prefixes in this plugin's JAR. Excludes plugin internals + Bukkit. */
    private Set<String> collectPrefixes(PluginMetadata meta) {
        Set<String> prefixes = new TreeSet<>();
        try (JarFile jar = new JarFile(meta.jar().toFile())) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (!name.endsWith(".class")) continue;
                int slash = name.indexOf('/');
                if (slash < 0) continue;
                String prefix = name.substring(0, slash);
                if (isBoring(prefix)) continue;
                prefixes.add(prefix);
            }
        } catch (IOException e) {
            plugin.getLogger().fine("Could not enumerate packages for " + meta.name());
        }
        return prefixes;
    }

    /** Skip prefixes every plugin has (Bukkit, our own, common Java SE). */
    private static boolean isBoring(String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        return p.equals("org") || p.equals("com") || p.equals("java")
                || p.equals("javax") || p.equals("jdk")
                || p.startsWith("org/bukkit") || p.startsWith("org/spigotmc")
                || p.startsWith("com/plugintriage");
    }

    private static PluginScanResult findByName(List<PluginScanResult> results, String name) {
        for (PluginScanResult r : results) {
            if (name.equalsIgnoreCase(r.metadata().name())) {
                return r;
            }
        }
        return null;
    }
}
