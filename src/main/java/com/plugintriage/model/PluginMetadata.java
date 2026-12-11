package com.plugintriage.model;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Metadata extracted from a plugin's descriptor - either a Bukkit
 * {@code plugin.yml} or a bundled {@code fabric.mod.json}.
 *
 * <p>Instances are filled in by the metadata parser and then enriched with
 * runtime state (whether Bukkit actually loaded the plugin).
 */
public final class PluginMetadata {

    /** Where the metadata came from. */
    public enum Source {
        /** A classic Bukkit/Paper plugin.yml. */
        PLUGIN_YML,
        /** A bundled mod shipping a fabric.mod.json. */
        FABRIC_MOD_JSON,
        /** Nothing could be parsed. */
        UNKNOWN
    }

    private String name = "";
    private String version = "";
    private String mainClass = "";
    private String apiVersion = null;
    private final List<String> authors = new ArrayList<>();
    private final List<String> depend = new ArrayList<>();
    private final List<String> softDepend = new ArrayList<>();
    private final List<String> loadBefore = new ArrayList<>();
    private String website;
    private Path jar = null;
    private Source source = Source.UNKNOWN;

    // Runtime state, filled in by the scanner.
    private boolean loaded;
    private boolean enabled;

    public String name() {
        return name;
    }

    public void name(String name) {
        this.name = name == null ? "" : name;
    }

    public String version() {
        return version;
    }

    public void version(String version) {
        this.version = version == null ? "" : version;
    }

    public String mainClass() {
        return mainClass;
    }

    public void mainClass(String mainClass) {
        this.mainClass = mainClass == null ? "" : mainClass;
    }

    /** Declared api-version, or null when the plugin does not declare one. */
    public String apiVersion() {
        return apiVersion;
    }

    public void apiVersion(String apiVersion) {
        this.apiVersion = apiVersion == null || apiVersion.isBlank() ? null : apiVersion;
    }

    public List<String> authors() {
        return authors;
    }

    public List<String> depend() {
        return depend;
    }

    public List<String> softDepend() {
        return softDepend;
    }

    public List<String> loadBefore() {
        return loadBefore;
    }

    /** Plugin's declared website URL (e.g. GitHub repo), or null. */
    public String website() {
        return website;
    }

    public void website(String website) {
        this.website = (website == null || website.isBlank()) ? null : website;
    }

    /** Path of the JAR this metadata was parsed from (null for runtime-only entries). */
    public Path jar() {
        return jar;
    }

    public void jar(Path jar) {
        this.jar = jar;
    }

    public Source source() {
        return source;
    }

    public void source(Source source) {
        this.source = source == null ? Source.UNKNOWN : source;
    }

    /** True when Bukkit successfully loaded this plugin. */
    public boolean loaded() {
        return loaded;
    }

    public void loaded(boolean loaded) {
        this.loaded = loaded;
    }

    /** True when the plugin is loaded and currently enabled. */
    public boolean enabled() {
        return enabled;
    }

    public void enabled(boolean enabled) {
        this.enabled = enabled;
    }
}
