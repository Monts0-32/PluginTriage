package com.plugintriage.conflicts;

/** Two plugins both declare the same permission node. */
public record PermissionConflict(String permission, java.util.List<String> pluginNames) {
}
