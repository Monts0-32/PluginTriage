package com.plugintriage.model;

import com.plugintriage.metrics.PluginMetrics;
import com.plugintriage.risk.RiskScore;
import com.plugintriage.update.UpdateInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * The scan outcome for a single plugin: its metadata plus every issue
 * detected. The overall status is derived from the most severe issue.
 */
public final class PluginScanResult {

    public enum Status {
        /** No issues at all. */
        HEALTHY,
        /** Only informational notes. */
        INFO,
        /** At least one warning, no errors. */
        WARNING,
        /** At least one error. */
        ERROR
    }

    private final PluginMetadata metadata;
    private final List<Issue> issues = new ArrayList<>();
    private UpdateInfo updateInfo;
    private PluginMetrics metrics = PluginMetrics.empty();
    private RiskScore risk = new RiskScore(com.plugintriage.risk.RiskLevel.SAFE, 0, java.util.Map.of());

    public PluginScanResult(PluginMetadata metadata) {
        this.metadata = metadata;
    }

    public PluginMetadata metadata() {
        return metadata;
    }

    public List<Issue> issues() {
        return issues;
    }

    public PluginScanResult add(Issue issue) {
        issues.add(issue);
        return this;
    }

    /** Update-provider lookup result, or null if no lookup ran. */
    public UpdateInfo updateInfo() {
        return updateInfo;
    }

    public void updateInfo(UpdateInfo updateInfo) {
        this.updateInfo = updateInfo;
    }

    /** Runtime metrics (only populated by DEEP scans). */
    public PluginMetrics metrics() {
        return metrics;
    }

    public void metrics(PluginMetrics metrics) {
        if (metrics != null) {
            this.metrics = metrics;
        }
    }

    /** Computed risk score. */
    public RiskScore risk() {
        return risk;
    }

    public void risk(RiskScore risk) {
        if (risk != null) {
            this.risk = risk;
        }
    }

    /** Most severe issue, or null when there are none. */
    public Issue worstIssue() {
        // Highest severity ordinal == most severe; note BY_SEVERITY itself is
        // reversed (descending) and is meant for display sorting only.
        return issues.stream()
                .max(java.util.Comparator.comparingInt(i -> i.severity().ordinal()))
                .orElse(null);
    }

    /** Overall status derived from the collected issues. */
    public Status status() {
        Issue worst = worstIssue();
        if (worst == null) {
            return Status.HEALTHY;
        }
        return switch (worst.severity()) {
            case ERROR -> Status.ERROR;
            case WARN -> Status.WARNING;
            case INFO -> Status.INFO;
        };
    }
}
