package com.plugintriage.risk;

import java.util.Map;

/**
 * The risk score for a plugin: total weighted score (0-100+), the
 * derived bucket, and a per-contributor breakdown for the detail view.
 */
public record RiskScore(RiskLevel level, int total, Map<String, Integer> breakdown) {
}
