package com.plugintriage.risk;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.HashMap;
import java.util.Map;

/**
 * Holds the per-contributor weights used by {@link RiskAnalyzer}.
 * Defaults match the spec; configurable under
 * {@code plugintriage.risk.weights.*} in config.yml.
 */
public final class RiskConfig {

    public int apiVersionGap;       // +weight per "major gap" if api-version is too low
    public int apiVersionTooNew;    // +weight if api-version exceeds server
    public int stalePerDay;         // +weight per day over the staleness threshold
    public int deprecatedApiPerHit; // +weight per deprecated-API hit
    public int missingHardDep;      // +weight per missing hard dependency
    public int brokenHardDep;       // +weight per hard dep that failed to load
    public int cyclicDep;           // +weight for participation in a cycle
    public int apiMismatchDep;     // +weight per api-version mismatch across dep edge
    public int missingSoftDep;      // +weight per missing soft dep
    public int failedToLoad;        // +weight for FAILED_TO_LOAD
    public int duplicatePlugin;     // +weight for duplicate name
    public int shadingCollision;    // +weight per shared top-level package collision
    public int commandCollision;    // +weight per command-name collision
    public int permCollision;       // +weight per permission-node collision
    public int listenerOverlap;     // +weight per listener-overlap pair

    public static RiskConfig defaults() {
        RiskConfig c = new RiskConfig();
        c.apiVersionGap = 6;
        c.apiVersionTooNew = 100;   // essentially disqualifying
        c.stalePerDay = 1;          // capped below
        c.deprecatedApiPerHit = 8;
        c.missingHardDep = 35;
        c.brokenHardDep = 40;
        c.cyclicDep = 30;
        c.apiMismatchDep = 12;
        c.missingSoftDep = 3;
        c.failedToLoad = 100;
        c.duplicatePlugin = 30;
        c.shadingCollision = 12;
        c.commandCollision = 15;
        c.permCollision = 8;
        c.listenerOverlap = 10;
        return c;
    }

    /** Loads weights from a config section, falling back to defaults for missing keys. */
    public static RiskConfig from(FileConfiguration cfg, String prefix) {
        RiskConfig c = defaults();
        if (cfg == null) return c;
        Map<String, Integer> map = read(cfg, prefix + ".weights");
        for (var e : map.entrySet()) {
            try {
                java.lang.reflect.Field f = RiskConfig.class.getField(e.getKey());
                f.setInt(c, e.getValue());
            } catch (Exception ignored) {
                // unknown key - ignore
            }
        }
        return c;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Integer> read(FileConfiguration cfg, String path) {
        if (!cfg.isConfigurationSection(path)) {
            return Map.of();
        }
        Map<String, Object> raw = cfg.getConfigurationSection(path).getValues(false);
        Map<String, Integer> out = new HashMap<>();
        for (var e : raw.entrySet()) {
            try {
                out.put(e.getKey(), Integer.parseInt(String.valueOf(e.getValue())));
            } catch (NumberFormatException ignored) {
                // skip non-int values
            }
        }
        return out;
    }
}
