package com.plugintriage.scan;

/**
 * Controls how much work a scan does. The startup scan always runs at
 * BASIC; /plugintriage runs at the configured depth (default STANDARD);
 * --deep overrides for one-off deep scans.
 */
public enum ScanDepth {
    BASIC,     // load health + api-version + staleness
    STANDARD,  // + dependency graph + conflicts + duplicate libs
    DEEP;      // + runtime metrics + bytecode scan (incl. removed APIs)

    public boolean atLeast(ScanDepth other) {
        return ordinal() >= other.ordinal();
    }
}
