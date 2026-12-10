package com.plugintriage.deprecation;

import com.plugintriage.PluginTriage;
import com.plugintriage.model.Issue;
import com.plugintriage.model.PluginMetadata;
import com.plugintriage.model.PluginScanResult;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Lightweight deprecated-API scanner.
 *
 * <p>Class names a plugin references appear literally in the constant pool
 * of its compiled classes (e.g. {@code org/bukkit/material/MaterialData}).
 * Instead of a full class-file parser, we scan each {@code .class} entry's
 * bytes for those known strings - cheap, dependency-free, and good enough
 * to flag obviously outdated plugins. Only loaded plugin JARs are scanned.
 */
public final class DeprecatedApiScanner {

    /** A known deprecated or removed API surface. */
    private record DeprecatedApi(String match, boolean prefix, String label, String note) {
    }

    /** Class-level and method-level entries we look for. */
    private record MethodRef(String className, String methodName, String label, String note) {
    }

    private static final List<DeprecatedApi> CLASS_LEVEL = List.of(
            new DeprecatedApi("org/bukkit/material/", true, "bukkit material data",
                    "org.bukkit.material.* (legacy material data; removed from the API in 1.13)"),
            new DeprecatedApi("org/bukkit/achievement/", true, "bukkit achievements",
                    "org.bukkit.achievement.* (replaced by advancements in 1.12)"),
            new DeprecatedApi("org/bukkit/util/Consumer", false, "bukkit Consumer",
                    "org.bukkit.util.Consumer (replaced by java.util.function.Consumer, removed in 1.20.4)"),
            new DeprecatedApi("net/minecraft/server/v1_", true, "versioned NMS",
                    "version-specific NMS internals (net.minecraft.server.v1_*) - breaks on every MC update"),
            new DeprecatedApi("org/bukkit/craftbukkit/", true, "CraftBukkit internals",
                    "CraftBukkit internals (org.bukkit.craftbukkit.*) - not part of the API, breaks across builds")
    );

    private static final List<MethodRef> METHOD_LEVEL = List.of(
            new MethodRef("org/bukkit/inventory/ItemStack", "setDurability", "ItemStack#setDurability",
                    "ItemStack#setDurability (removed in 1.13, use ItemMeta damage)"),
            new MethodRef("org/bukkit/inventory/ItemStack", "getDurability", "ItemStack#getDurability",
                    "ItemStack#getDurability (removed in 1.13, use ItemMeta damage)")
    );

    private static final int MAX_CLASS_BYTES = 8 * 1024 * 1024;

    private final PluginTriage plugin;

    public DeprecatedApiScanner(PluginTriage plugin) {
        this.plugin = plugin;
    }

    /** Scans every loaded plugin's JAR, adding issues in place. Runs on the worker thread. */
    public void apply(List<PluginScanResult> results) {
        String selfName = plugin.getName().toLowerCase(java.util.Locale.ROOT);
        for (PluginScanResult r : results) {
            PluginMetadata meta = r.metadata();
            if (!meta.loaded() || meta.jar() == null) {
                continue;
            }
            // Our own jar contains the detection patterns themselves; scanning
            // it would be a self-referential false positive. Match by name, not
            // path - Paper may load a remapped copy at a different location.
            if (selfName.equals(meta.name().toLowerCase(java.util.Locale.ROOT))) {
                continue;
            }
            try (JarFile jar = new JarFile(meta.jar().toFile())) {
                scanJar(r, jar);
            } catch (IOException e) {
                plugin.getLogger().fine("Deprecated-API scan skipped for "
                        + meta.name() + ": " + e.getMessage());
            }
        }
    }

    private void scanJar(PluginScanResult result, JarFile jar) throws IOException {
        // Matched API label -> (note, classes that reference it).
        Map<String, Hit> hits = new LinkedHashMap<>();

        var entries = jar.entries();
        while (entries.hasMoreElements()) {
            JarEntry entry = entries.nextElement();
            String name = entry.getName();
            if (!name.endsWith(".class") || entry.getSize() > MAX_CLASS_BYTES) {
                continue;
            }
            byte[] data = readEntry(jar, entry);
            if (data == null || data.length == 0) {
                continue;
            }
            String cls = classFileName(name);

            for (DeprecatedApi api : CLASS_LEVEL) {
                byte[] pattern = api.match().getBytes(StandardCharsets.UTF_8);
                if (indexOf(data, pattern) >= 0) {
                    hit(hits, api.label(), api.note()).classes().add(cls);
                }
            }
            for (MethodRef ref : METHOD_LEVEL) {
                byte[] classPattern = ref.className().getBytes(StandardCharsets.UTF_8);
                byte[] methodPattern = ref.methodName().getBytes(StandardCharsets.UTF_8);
                if (indexOf(data, classPattern) >= 0 && indexOf(data, methodPattern) >= 0) {
                    hit(hits, ref.label(), ref.note()).classes().add(cls);
                }
            }
        }

        for (var e : hits.entrySet()) {
            String label = e.getKey();
            List<String> classes = e.getValue().classes();
            String where = classes.size() == 1
                    ? classes.get(0)
                    : classes.size() + " classes, e.g. " + classes.get(0);
            result.add(Issue.warn("DEPRECATED_API",
                    "Uses deprecated/removed API: " + e.getValue().note() + " [" + where + "]",
                    "removed API: " + label));
        }
    }

    /** A matched deprecated API: the full note and the classes referencing it. */
    private record Hit(String note, List<String> classes) {
    }

    private static Hit hit(Map<String, Hit> hits, String label, String note) {
        return hits.computeIfAbsent(label, k -> new Hit(note, new ArrayList<>()));
    }

    private static byte[] readEntry(JarFile jar, JarEntry entry) throws IOException {
        long size = entry.getSize();
        if (size < 0) {
            size = MAX_CLASS_BYTES;
        }
        byte[] buffer = new byte[(int) Math.min(size, MAX_CLASS_BYTES)];
        try (InputStream in = jar.getInputStream(entry)) {
            int read = in.readNBytes(buffer, 0, buffer.length);
            if (read <= 0) {
                return null;
            }
            if (read < buffer.length) {
                byte[] exact = new byte[read];
                System.arraycopy(buffer, 0, exact, 0, read);
                return exact;
            }
        }
        return buffer;
    }

    /** "dev/foo/Bar.class" -> "dev.foo.Bar". */
    private static String classFileName(String entryName) {
        return entryName.substring(0, entryName.length() - ".class".length())
                .replace('/', '.');
    }

    /** Naive byte-pattern search; data is small and patterns are short. */
    private static int indexOf(byte[] data, byte[] pattern) {
        if (pattern.length == 0 || data.length < pattern.length) {
            return -1;
        }
        outer:
        for (int i = 0; i <= data.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
