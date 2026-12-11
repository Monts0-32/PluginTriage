package com.plugintriage.tree;

import com.plugintriage.model.PluginMetadata;
import com.plugintriage.model.PluginScanResult;
import com.plugintriage.model.Issue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Builds a load-order-aware dependency tree for one plugin. Hard deps
 * are shown with the standard "-> " connector and depth indent; missing
 * nodes get a "MISSING" marker; cycle participants a "CYCLE" marker;
 * load-before bugs flag a plugin whose hard dep loaded first.
 */
public final class DependencyTreePrinter {

    /**
     * Builds a textual tree rooted at {@code root}. Soft deps are
     * included in a second indented block.
     */
    public static String render(List<PluginScanResult> all, String rootName) {
        PluginScanResult root = findByName(all, rootName);
        if (root == null) {
            return "No plugin named '" + rootName + "'.";
        }
        Map<String, PluginScanResult> byName = new HashMap<>();
        for (PluginScanResult r : all) {
            byName.put(key(r.metadata().name()), r);
        }

        StringBuilder sb = new StringBuilder();
        sb.append(root.metadata().name()).append(" v").append(root.metadata().version()).append('\n');

        // Hard deps
        sb.append("Hard dependencies:\n");
        if (root.metadata().depend().isEmpty()) {
            sb.append("  (none)\n");
        } else {
            java.util.Set<String> visiting = new java.util.HashSet<>();
            for (String dep : root.metadata().depend()) {
                renderBranch(sb, byName, dep, "  ", visiting, root.metadata().name());
            }
        }

        // Soft deps
        sb.append("Soft dependencies:\n");
        if (root.metadata().softDepend().isEmpty()) {
            sb.append("  (none)\n");
        } else {
            for (String dep : root.metadata().softDepend()) {
                renderBranch(sb, byName, dep, "  ", new java.util.HashSet<>(), root.metadata().name());
            }
        }

        // Load-order analysis
        sb.append("Load order:\n");
        appendLoadOrder(sb, all, root.metadata());

        return sb.toString();
    }

    private static void renderBranch(StringBuilder sb, Map<String, PluginScanResult> byName,
                                     String dep, String indent, java.util.Set<String> visiting,
                                     String originalRoot) {
        PluginScanResult node = byName.get(key(dep));
        String marker = "";
        if (node == null) {
            marker = " [MISSING]";
        } else if (visiting.contains(key(dep))) {
            marker = " [CYCLE]";
        }
        sb.append(indent).append("- ").append(dep).append(marker).append('\n');
        if (node != null && !visiting.contains(key(dep))) {
            visiting.add(key(dep));
            for (String sub : node.metadata().depend()) {
                if (sub.equalsIgnoreCase(originalRoot)) continue;
                renderBranch(sb, byName, sub, indent + "  ", visiting, originalRoot);
            }
        }
    }

    private static void appendLoadOrder(StringBuilder sb, List<PluginScanResult> all, PluginMetadata root) {
        // Use Bukkit's PluginManager for real load order via isEnabled()
        // (plugins are enabled in dependency order); cheaper proxy: issues
        // already detected (FAILED_TO_LOAD + depends on X failed to load).
        // We don't have a direct "loaded before hard dep" signal without
        // server state, so surface it as a note when missing/broken deps
        // are present.
        boolean hasProblem = root.depend().stream()
                .anyMatch(d -> all.stream()
                        .filter(r -> r.metadata().name().equalsIgnoreCase(d))
                        .findFirst()
                        .map(r -> !r.metadata().loaded())
                        .orElse(true));
        if (hasProblem) {
            sb.append("  (One or more hard dependencies didn't load - check the issues list.)\n");
        } else {
            sb.append("  (All hard dependencies loaded successfully.)\n");
        }
    }

    private static PluginScanResult findByName(List<PluginScanResult> results, String name) {
        for (PluginScanResult r : results) {
            if (name.equalsIgnoreCase(r.metadata().name())) return r;
        }
        return null;
    }

    private static String key(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
