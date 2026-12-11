package com.plugintriage.update;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Unit tests for the GitHub URL parser used by {@link GitHubReleaseChecker}. */
class GitHubReleaseCheckerTest {

    @Test
    void parsesCanonicalRepoUrl() {
        assertEquals("acme/widget",
                GitHubReleaseChecker.parseGitHubRepo("https://github.com/acme/widget"));
    }

    @Test
    void parsesRepoUrlWithTrailingPath() {
        assertEquals("acme/widget",
                GitHubReleaseChecker.parseGitHubRepo("https://github.com/acme/widget/wiki"));
    }

    @Test
    void ignoresNonGithubUrls() {
        assertNull(GitHubReleaseChecker.parseGitHubRepo("https://gitlab.com/acme/widget"));
        assertNull(GitHubReleaseChecker.parseGitHubRepo("https://example.com"));
    }

    @Test
    void rejectsEmptyRepoPath() {
        assertNull(GitHubReleaseChecker.parseGitHubRepo("https://github.com/"));
        assertNull(GitHubReleaseChecker.parseGitHubRepo(null));
    }
}
