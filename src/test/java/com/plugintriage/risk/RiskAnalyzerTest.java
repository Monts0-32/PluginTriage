package com.plugintriage.risk;

import com.plugintriage.model.Issue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Unit tests for the pure scoring math in {@link RiskAnalyzer}. */
class RiskAnalyzerTest {

    @Test
    void emptyIssueListIsSafe() {
        RiskConfig cfg = RiskConfig.defaults();
        int total = RiskAnalyzer.scoreOf(java.util.List.of(), cfg);
        assertEquals(0, total);
    }

    @Test
    void failedToLoadIsDisqualifying() {
        RiskConfig cfg = RiskConfig.defaults();
        int total = RiskAnalyzer.scoreOf(java.util.List.of(
                Issue.error("FAILED_TO_LOAD", "x", "x")), cfg);
        // load-failure gets the failedToLoad weight
        assertEquals(cfg.failedToLoad, total);
    }

    @Test
    void scoreBucketsWork() {
        RiskConfig cfg = RiskConfig.defaults();
        // Eight deprecated-API hits * default weight 8 = 64 >= MEDIUM threshold 50.
        int total = RiskAnalyzer.scoreOf(java.util.List.of(
                Issue.warn("DEPRECATED_API", "a", "a"),
                Issue.warn("DEPRECATED_API", "b", "b"),
                Issue.warn("DEPRECATED_API", "c", "c"),
                Issue.warn("DEPRECATED_API", "d", "d"),
                Issue.warn("DEPRECATED_API", "e", "e"),
                Issue.warn("DEPRECATED_API", "f", "f"),
                Issue.warn("DEPRECATED_API", "g", "g"),
                Issue.warn("DEPRECATED_API", "h", "h")), cfg);
        assertTrue(total >= 50,
                "Score " + total + " should be >= MEDIUM threshold 50");
    }

    @Test
    void staleDaysContributeLinearly() {
        RiskConfig cfg = RiskConfig.defaults();
        int s1 = RiskAnalyzer.scoreOf(java.util.List.of(
                Issue.warn("STALE", "Stale: last update 10 days ago (modrinth).", "x")), cfg);
        int s2 = RiskAnalyzer.scoreOf(java.util.List.of(
                Issue.warn("STALE", "Stale: last update 20 days ago (modrinth).", "x")), cfg);
        assertEquals(s1 * 2, s2);
    }

    @Test
    void riskLevelBuckets() {
        assertEquals(RiskLevel.SAFE, RiskLevel.forScore(0));
        assertEquals(RiskLevel.MEDIUM, RiskLevel.forScore(60));
        assertEquals(RiskLevel.CRITICAL, RiskLevel.forScore(120));
    }
}
