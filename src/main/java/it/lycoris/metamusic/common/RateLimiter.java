package it.lycoris.metamusic.common;

import java.time.Duration;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A lightweight, thread-safe, Virtual-Thread-friendly interval rate limiter.
 * <p>
 * Each call to {@link #acquire()} reserves the next available time slot while holding a
 * {@link ReentrantLock} only for timestamp arithmetic, and sleeps outside the lock so carrier
 * threads are never pinned and concurrent callers do not contend during waiting.
 */
public final class RateLimiter {
    private final long minIntervalNanos;
    private final ReentrantLock lock = new ReentrantLock(true);
    private long nextAllowedNanoTime;
    private boolean initialized;

    /**
     * Creates a new {@code RateLimiter} enforcing the given minimum interval between permits.
     *
     * @param minInterval The minimum time between consecutive acquisitions. Must be strictly positive.
     * @throws IllegalArgumentException if {@code minInterval} is null, zero, or negative.
     */
    public RateLimiter(Duration minInterval) {
        if (minInterval == null || minInterval.isZero() || minInterval.isNegative()) throw new IllegalArgumentException("Minimum interval must be strictly positive");
        this.minIntervalNanos = minInterval.toNanos();
    }

    /**
     * Creates a {@code RateLimiter} allowing at most the specified number of requests per second.
     *
     * @param requestsPerSecond Maximum requests per second. Must be strictly positive.
     * @return A configured {@code RateLimiter} instance.
     * @throws IllegalArgumentException if {@code requestsPerSecond} is not positive.
     */
    public static RateLimiter perSecond(double requestsPerSecond) {
        if (requestsPerSecond <= 0.0 || !Double.isFinite(requestsPerSecond)) throw new IllegalArgumentException("Requests per second must be a positive finite number");
        long intervalNanos = Math.max(1L, Math.round(1_000_000_000.0 / requestsPerSecond));
        return new RateLimiter(Duration.ofNanos(intervalNanos));
    }

    /**
     * Acquires a single permit, blocking if necessary until the next allowed time slot.
     *
     * @throws InterruptedException if the current thread is interrupted while waiting for a permit.
     */
    public void acquire() throws InterruptedException {
        long waitNanos;
        lock.lockInterruptibly();
        try {
            long now = System.nanoTime();
            if (!initialized || now >= nextAllowedNanoTime) {
                initialized = true;
                nextAllowedNanoTime = now + minIntervalNanos;
                waitNanos = 0L;
            } else {
                waitNanos = nextAllowedNanoTime - now;
                nextAllowedNanoTime += minIntervalNanos;
            }
        } finally {
            lock.unlock();
        }

        if (waitNanos > 0L) {
            Thread.sleep(Duration.ofNanos(waitNanos));
        }
    }

    /**
     * Returns the configured minimum interval between consecutive permits.
     *
     * @return The minimum interval {@link Duration}.
     */
    public Duration getMinInterval() {
        return Duration.ofNanos(minIntervalNanos);
    }
}
