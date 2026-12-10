package com.plugintriage.graph;

import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginMetadata;
import com.plugintriage.model.PluginScanResult;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Builds the plugin dependency graph (depend + softdepend) and flags:
 * <ul>
 *   <li>missing hard dependencies (plugin cannot work)</li>
 *   <li>hard dependencies that failed to load</li>
 *   <li>missing soft-dependencies (informational)</li>
 *   <li>cyclic hard-dependency chains (undefined load order)</li>
 *   <li>dependency edges whose two ends declare incompatible api-versions</li>
 * </ul>
 */
public final class DependencyAnalyzer {

    /** Runs the analysis over the scanned plugins, adding issues in place. */
    public static void apply(List<PluginScanResult> results) {
        Map<String, PluginScanResult> byName = new HashMap<>();
        for (PluginScanResult r : results) {
            if (!r.metadata().name().isBlank()) {
                byName.put(key(r.metadata().name()), r);
            }
        }

        for (PluginScanResult r : results) {
            // Fabric-style mods use loader semantics ("minecraft", "fabricloader"),
            // not Bukkit plugin dependencies - nothing to analyze for them.
            if (r.metadata().source() == PluginMetadata.Source.FABRIC_MOD_JSON) {
                continue;
            }
            checkMissingDependencies(r, byName);
            checkApiCompatibility(r, byName);
        }
        findCycles(results, byName);
    }

    // ---------------------------------------------------------------------
    // Missing dependencies
    // ---------------------------------------------------------------------

    private static void checkMissingDependencies(PluginScanResult r,
                                                Map<String, PluginScanResult> byName) {
        PluginMetadata meta = r.metadata();

        for (String dep : meta.depend()) {
            PluginScanResult target = byName.get(key(dep));
            if (target == null) {
                r.add(Issue.error("MISSING_DEPENDENCY",
                        "Missing hard dependency: '" + dep + "' is not installed.",
                        "missing dependency '" + dep + "'"));
            } else if (!target.metadata().loaded()) {
                r.add(Issue.error("BROKEN_DEPENDENCY",
                        "Hard dependency '" + dep + "' is present but failed to load.",
                        "dependency '" + dep + "' failed to load"));
            }
        }

        for (String soft : meta.softDepend()) {
            if (!byName.containsKey(key(soft))) {
                r.add(Issue.info("MISSING_SOFT_DEPENDENCY",
                        "Soft dependency '" + soft + "' is not present (optional, "
                                + "some features may be disabled).",
                        "soft dependency '" + soft + "' absent"));
            }
        }
    }

    // ---------------------------------------------------------------------
    // API-version compatibility across dependency edges
    // ---------------------------------------------------------------------

    private static void checkApiCompatibility(PluginScanResult r,
                                              Map<String, PluginScanResult> byName) {
        PluginMetadata meta = r.metadata();
        if (meta.apiVersion() == null) {
            return;
        }
        for (String dep : meta.depend()) {
            PluginScanResult target = byName.get(key(dep));
            if (target == null || target.metadata().apiVersion() == null) {
                continue;
            }
            int mine = major(meta.apiVersion());
            int theirs = major(target.metadata().apiVersion());
            if (mine != theirs) {
                r.add(Issue.warn("DEPENDENCY_API_MISMATCH",
                        "Declares api-version " + meta.apiVersion() + " but hard dependency '"
                                + dep + "' declares " + target.metadata().apiVersion()
                                + " - major API mismatch, behavior may break.",
                        "api-version mismatch with '" + dep + "'"));
            }
        }
    }

    // ---------------------------------------------------------------------
    // Cycle detection (hard depends)
    // ---------------------------------------------------------------------

    private static void findCycles(List<PluginScanResult> results,
                                   Map<String, PluginScanResult> byName) {
        // Build hard-dependency adjacency over known nodes.
        Map<String, Set<String>> edges = new HashMap<>();
        for (PluginScanResult r : results) {
            if (r.metadata().source() == PluginMetadata.Source.FABRIC_MOD_JSON) {
                continue; // loader deps, not Bukkit plugin dependencies
            }
            String from = key(r.metadata().name());
            if (from.isEmpty()) {
                continue;
            }
            for (String dep : r.metadata().depend()) {
                String to = key(dep);
                if (!to.isEmpty() && byName.containsKey(to)) {
                    edges.computeIfAbsent(from, k -> new HashSet<>()).add(to);
                }
            }
        }

        // Iterative DFS with white/grey/black coloring; report nodes on a cycle.
        Set<String> onCycle = new HashSet<>();
        Map<String, Integer> color = new HashMap<>(); // 1=grey, 2=black
        Deque<String> stack = new ArrayDeque<>();
        for (String start : edges.keySet()) {
            if (color.containsKey(start)) {
                continue;
            }
            stack.push(start);
            while (!stack.isEmpty()) {
                String node = stack.peek();
                if (!color.containsKey(node) || color.get(node) == 0) {
                    color.put(node, 1); // grey
                }
                String next = null;
                Set<String> outs = edges.getOrDefault(node, Set.of());
                for (String to : outs) {
                    Integer c = color.get(to);
                    if (c == null || c == 0) {
                        next = to;
                        break;
                    }
                    if (c == 1 && !to.equals(node)) {
                        onCycle.add(to);
                        onCycle.add(node);
                    }
                    if (c == 1 && to.equals(node)) {
                        onCycle.add(node); // self-dependency
                    }
                }
                if (next != null) {
                    stack.push(next);
                } else {
                    color.put(node, 2); // black
                    stack.pop();
                }
            }
        }

        for (String node : onCycle) {
            PluginScanResult r = byName.get(node);
            if (r != null) {
                r.add(Issue.error("CYCLIC_DEPENDENCY",
                        "Part of a dependency cycle: " + describeCycle(node, edges) + ".",
                        "dependency cycle"));
            }
        }
    }

    /** Builds a readable "A -> B -> C -> A" chain starting at node, or a short note. */
    private static String describeCycle(String start, Map<String, Set<String>> edges) {
        List<String> chain = new ArrayList<>();
        String current = start;
        int hops = 0;
        do {
            chain.add(current);
            hops++;
            if (hops > 8) {
                break;
            }
            Set<String> outs = edges.get(current);
            if (outs == null || outs.isEmpty()) {
                break;
            }
            current = outs.iterator().next();
        } while (!current.equals(start));
        chain.add(start);
        return String.join(" -> ", chain);
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private static String key(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    private static int major(String version) {
        try {
            String[] parts = version.split("\\.");
            return Integer.parseInt(parts[0]);
        } catch (Exception e) {
            return -1;
        }
    }
}
