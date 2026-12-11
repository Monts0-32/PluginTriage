package com.plugintriage.conflicts;

/** Two plugins claim the same command name. */
public record CommandConflict(String command, java.util.List<String> pluginNames) {
}
