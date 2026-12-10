package com.plugintriage.util;

/**
 * Minimum-gap rate limiter for outbound HTTP. All PluginTriage requests go
 * through one shared instance on the worker thread, so the server stays
 * within one request per configured interval across all providers.
 */
public final class RateLimiter {

    private final long minGapMs;
    private long lastAt = 0L;

    public RateLimiter(long minGapMs) {
        this.minGapMs = Math.max(0, minGapMs);
    }

    /** Blocks until the next request may be issued. */
    public void acquire() {
        long now = System.currentTimeMillis();
        long wait = lastAt + minGapMs - now;
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastAt = System.currentTimeMillis();
    }
}
