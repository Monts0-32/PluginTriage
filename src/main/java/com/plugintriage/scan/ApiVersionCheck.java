package com.plugintriage.scan;

import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginMetadata;
import com.plugintriage.model.PluginScanResult;

import java.util.Comparator;
import java.util.List;

/**
 * Compares each plugin's declared {@code api-version} with the Minecraft
 * version the server is actually running and flags mismatches.
 */
public final class ApiVersionCheck {

    private final String minecraftVersion;

    public ApiVersionCheck(String minecraftVersion) {
        this.minecraftVersion = minecraftVersion;
    }

    /** Runs the check over every scanned plugin, adding issues in place. */
    public void apply(List<PluginScanResult> results) {
        for (PluginScanResult r : results) {
            check(r);
        }
    }

    private void check(PluginScanResult r) {
        PluginMetadata meta = r.metadata();
        if (meta.source() == PluginMetadata.Source.FABRIC_MOD_JSON) {
            return; // mods do not declare Bukkit api-versions
        }
        String declared = meta.apiVersion();
        if (declared == null) {
            if (meta.loaded()) {
                r.add(Issue.warn("NO_API_VERSION",
                        "No api-version declared (legacy plugin, may rely on removed behavior).",
                        "no api-version (legacy)"));
            }
            return;
        }

        int cmp = compareApiVersion(declared, minecraftVersion);
        if (cmp > 0) {
            r.add(Issue.error("API_VERSION_TOO_NEW",
                    "Declares api-version " + declared + " but this server runs "
                            + minecraftVersion + " - it cannot load here.",
                    "requires MC " + declared + "+"));
        } else if (cmp < 0) {
            r.add(Issue.warn("API_VERSION_OUTDATED",
                    "Possibly outdated: declares api-version " + declared
                            + " (server runs " + minecraftVersion + ").",
                    "api-version " + declared + " outdated"));
        }
    }

    /**
     * Compares declared api-version against the running version.
     *
     * <p>Two schemes are in play:
     * <ul>
     *   <li>Legacy "1.21.x" - api-versions are major.minor ("1.21"); a
     *       patch difference is fully supported, so only major.minor is
     *       compared.</li>
     *   <li>Year-based "26.1", "26.2", ... - the year is the compatibility
     *       generation; a plugin declaring 26.1 runs on any later 26.x, so
     *       only the year is compared.</li>
     * </ul>
     */
    static int compareApiVersion(String declared, String running) {
        int[] a = parse(declared);
        int[] b = parse(running);
        boolean yearScheme = a[0] >= 20 || b[0] >= 20;
        if (yearScheme) {
            // Compare the year/generation only.
            return Integer.compare(a[0], b[0]);
        }
        for (int i = 0; i < 2; i++) {
            int cmp = Integer.compare(a[i], b[i]);
            if (cmp != 0) {
                return cmp;
            }
        }
        return 0;
    }

    /**
     * Full dotted-version comparison ("1.21.4" vs "1.21.5"), including the
     * patch component. Returns negative/zero/positive.
     */
    static int compareVersions(String a, String b) {
        int[] pa = parse(a);
        int[] pb = parse(b);
        for (int i = 0; i < 3; i++) {
            int cmp = Integer.compare(pa[i], pb[i]);
            if (cmp != 0) {
                return cmp;
            }
        }
        return 0;
    }

    private static int[] parse(String v) {
        int[] out = new int[3];
        if (v == null) {
            return out;
        }
        String[] parts = v.split("[^0-9]+");
        int i = 0;
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (i >= 3) {
                break;
            }
            out[i++] = Integer.parseInt(part);
        }
        return out;
    }

    /** Orders version strings from lowest to highest; useful for tests and sorting. */
    static Comparator<String> VERSION_ORDER = ApiVersionCheck::compareVersions;
}
