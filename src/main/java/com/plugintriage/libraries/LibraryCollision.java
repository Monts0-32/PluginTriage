package com.plugintriage.libraries;

import java.util.Set;

/**
 * Two plugins shipping the same top-level package prefix (e.g. both
 * include {@code com/google/guava}). The {@code packages} set is the
 * shared prefixes - useful in the report.
 */
public record LibraryCollision(String prefix, Set<String> pluginNames, int pluginCount) {
}
