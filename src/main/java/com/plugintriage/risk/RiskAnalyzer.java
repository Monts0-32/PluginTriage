package com.plugintriage.risk;

import com.plugintriage.PluginTriage;
import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginScanResult;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Computes a {@link RiskScore} from a {@link PluginScanResult} based on
 * the issues it carries and the staleness / api-version data on its
 * metadata. Pure computation, runs on the worker thread.
 */
public final class RiskAnalyzer {

    private final PluginTriage plugin;
    private final RiskConfig config;

    public RiskAnalyzer(PluginTriage plugin) {
        this.plugin = plugin;
        this.config = RiskConfig.from(plugin.getConfig(), "plugintriage.risk");
    }

    /** Computes scores for every result, attaching them via {@link PluginScanResult#risk}. */
    public void apply(List<PluginScanResult> results) {
        for (PluginScanResult r : results) {
            r.risk(compute(r));
        }
    }

    /** Single-plugin computation; exposed for tests. */
    public RiskScore compute(PluginScanResult r) {
        return scoreFor(r.issues(), config);
    }

    /**
     * Pure scoring function: turns an issue list into a {@link RiskScore}
     * using the given weights. No Bukkit references - unit-testable.
     */
    public static RiskScore scoreFor(List<Issue> issues, RiskConfig config) {
        Map<String, Integer> b = new LinkedHashMap<>();
        int load = bump(b, "load-failures", issueCount(issues, "FAILED_TO_LOAD", "NO_DESCRIPTOR"));
        load += bump(b, "duplicate-name", issueCount(issues, "DUPLICATE_PLUGIN"));

        int deps = 0;
        deps += bump(b, "missing-hard-dep", issueCount(issues, "MISSING_DEPENDENCY")) * config.missingHardDep;
        deps += bump(b, "broken-hard-dep", issueCount(issues, "BROKEN_DEPENDENCY")) * config.brokenHardDep;
        deps += bump(b, "cyclic-dep", issueCount(issues, "CYCLIC_DEPENDENCY")) * config.cyclicDep;
        deps += bump(b, "dep-api-mismatch", issueCount(issues, "DEPENDENCY_API_MISMATCH")) * config.apiMismatchDep;
        deps += bump(b, "missing-soft-dep", issueCount(issues, "MISSING_SOFT_DEPENDENCY")) * config.missingSoftDep;

        int deprecated = issueCount(issues, "DEPRECATED_API", "REMOVED_METHOD") * config.deprecatedApiPerHit;
        if (deprecated > 0) b.put("deprecated-api", deprecated);

        int api = 0;
        api += bump(b, "api-version-too-new", issueCount(issues, "API_VERSION_TOO_NEW")) * config.apiVersionTooNew;
        api += bump(b, "api-version-outdated", issueCount(issues, "API_VERSION_OUTDATED")) * config.apiVersionGap;
        api += bump(b, "no-api-version", issueCount(issues, "NO_API_VERSION")) * (config.apiVersionGap / 2);

        int stale = 0;
        for (Issue i : issues) {
            if ("STALE".equals(i.code())) {
                long days = parseDays(i.message());
                int add = (int) Math.min(days, 90) * config.stalePerDay;
                b.merge("stale", add, Integer::sum);
                stale += add;
                break;
            }
        }

        int conflicts = bump(b, "shading-collision", issueCount(issues, "SHADING_COLLISION")) * config.shadingCollision;
        conflicts += bump(b, "command-collision", issueCount(issues, "COMMAND_COLLISION")) * config.commandCollision;
        conflicts += bump(b, "permission-collision", issueCount(issues, "PERMISSION_COLLISION")) * config.permCollision;
        conflicts += bump(b, "listener-overlap", issueCount(issues, "LISTENER_OVERLAP")) * config.listenerOverlap;

        int total = load * config.failedToLoad + deps + deprecated + api + stale + conflicts;
        RiskLevel level = RiskLevel.forScore(total);
        return new RiskScore(level, total, b);
    }

    /** Back-compat static name used by unit tests. */
    public static int scoreOf(List<Issue> issues, RiskConfig config) {
        return scoreFor(issues, config).total();
    }

    private static int bump(Map<String, Integer> b, String key, int count) {
        if (count > 0) b.put(key, count);
        return count;
    }

    private static int issueCount(List<Issue> issues, String... codes) {
        int c = 0;
        for (Issue i : issues) {
            for (String code : codes) {
                if (code.equals(i.code())) {
                    c++;
                    break;
                }
            }
        }
        return c;
    }

    /** Pulls "last update N days ago" out of the STALE issue message. */
    private static long parseDays(String msg) {
        int i = msg.indexOf("Stale: last update ");
        if (i < 0) return 0;
        int j = i + "Stale: last update ".length();
        long days = 0;
        while (j < msg.length() && Character.isDigit(msg.charAt(j))) {
            days = days * 10 + (msg.charAt(j) - '0');
            j++;
        }
        return days;
    }
}
