package com.plugintriage.model;

import java.util.Comparator;

/**
 * A single issue found for a plugin.
 *
 * @param severity how serious the issue is
 * @param code     a short machine-readable identifier, e.g. {@code FAILED_TO_LOAD}
 * @param message  the full human-readable explanation, shown in the detail view
 * @param summary  a very short phrase for the one-line audit table,
 *                 e.g. {@code "failed to load"}
 */
public record Issue(Severity severity, String code, String message, String summary) {

    /** Orders issues by severity (most severe first). */
    public static final Comparator<Issue> BY_SEVERITY =
            Comparator.comparingInt((Issue i) -> i.severity().ordinal()).reversed();

    public static Issue info(String code, String message, String summary) {
        return new Issue(Severity.INFO, code, message, summary);
    }

    public static Issue warn(String code, String message, String summary) {
        return new Issue(Severity.WARN, code, message, summary);
    }

    public static Issue error(String code, String message, String summary) {
        return new Issue(Severity.ERROR, code, message, summary);
    }
}
