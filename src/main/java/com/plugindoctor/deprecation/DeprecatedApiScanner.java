package com.plugindoctor.deprecation;

import com.plugindoctor.PluginDoctor;
import com.plugindoctor.model.Issue;
import com.plugindoctor.model.PluginMetadata;
import com.plugindoctor.model.PluginScanResult;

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
    private record DeprecatedApi(String match, boolean prefix, String note) {
    }

    /** Class-level and method-level entries we look for. */
    private record MethodRef(String className, String methodName, String note) {
    }

    private static final List<DeprecatedApi> CLASS_LEVEL = List.of(
            new DeprecatedApi("org/bukkit/material/", true,
                    "org.bukkit.material.* (legacy material data; removed from the API in 1.13)"),
            new DeprecatedApi("org/bukkit/achievement/", true,
                    "org.bukkit.achievement.* (replaced by advancements in 1.12)"),
            new DeprecatedApi("org/bukkit/util/Consumer", false,
                    "org.bukkit.util.Consumer (replaced by java.util.function.Consumer, removed in 1.20.4)"),
            new DeprecatedApi("net/minecraft/server/v1_", true,
                    "version-specific NMS internals (net.minecraft.server.v1_*) - breaks on every MC update"),
            new DeprecatedApi("org/bukkit/craftbukkit/", true,
                    "CraftBukkit internals (org.bukkit.craftbukkit.*) - not part of the API, breaks across builds")
    );

    private static final List<MethodRef> METHOD_LEVEL = List.of(
            new MethodRef("org/bukkit/inventory/ItemStack", "setDurability",
                    "ItemStack#setDurability (removed in 1.13, use ItemMeta damage)"),
            new MethodRef("org/bukkit/inventory/ItemStack", "getDurability",
                    "ItemStack#getDurability (removed in 1.13, use ItemMeta damage)")
    );

    private static final int MAX_CLASS_BYTES = 8 * 1024 * 1024;

    private final PluginDoctor plugin;

    public DeprecatedApiScanner(PluginDoctor plugin) {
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
        // Matched API note -> which classes reference it.
        Map<String, List<String>> hits = new LinkedHashMap<>();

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
                    hits.computeIfAbsent(api.note(), k -> new ArrayList<>()).add(cls);
                }
            }
            for (MethodRef ref : METHOD_LEVEL) {
                byte[] classPattern = ref.className().getBytes(StandardCharsets.UTF_8);
                byte[] methodPattern = ref.methodName().getBytes(StandardCharsets.UTF_8);
                if (indexOf(data, classPattern) >= 0 && indexOf(data, methodPattern) >= 0) {
                    hits.computeIfAbsent(ref.note(), k -> new ArrayList<>()).add(cls);
                }
            }
        }

        for (var hit : hits.entrySet()) {
            String where = hit.getValue().size() == 1
                    ? hit.getValue().get(0)
                    : hit.getValue().size() + " classes, e.g. " + hit.getValue().get(0);
            result.add(Issue.warn("DEPRECATED_API",
                    "Uses deprecated/removed API: " + hit.getKey() + " [" + where + "]"));
        }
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
