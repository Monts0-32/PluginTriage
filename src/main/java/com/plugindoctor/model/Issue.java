package com.plugindoctor.model;

import java.util.Comparator;

/**
 * A single issue found for a plugin.
 *
 * @param severity how serious the issue is
 * @param code     a short machine-readable identifier, e.g. {@code FAILED_TO_LOAD}
 * @param message  a human-readable explanation shown to the user
 */
public record Issue(Severity severity, String code, String message) {

    /** Orders issues by severity (most severe first). */
    public static final Comparator<Issue> BY_SEVERITY =
            Comparator.comparingInt((Issue i) -> i.severity().ordinal()).reversed();

    public static Issue info(String code, String message) {
        return new Issue(Severity.INFO, code, message);
    }

    public static Issue warn(String code, String message) {
        return new Issue(Severity.WARN, code, message);
    }

    public static Issue error(String code, String message) {
        return new Issue(Severity.ERROR, code, message);
    }
}
