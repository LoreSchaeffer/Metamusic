package it.lycoris.metamusic.common;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class RateLimiterTest {

    @Test
    void rejectsNonPositiveInterval() {
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(null));
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(Duration.ofMillis(-10)));
        assertThrows(IllegalArgumentException.class, () -> RateLimiter.perSecond(0));
        assertThrows(IllegalArgumentException.class, () -> RateLimiter.perSecond(-1));
        assertThrows(IllegalArgumentException.class, () -> RateLimiter.perSecond(Double.NaN));
    }

    @Test
    void enforcesMinimumIntervalSequentially() throws InterruptedException {
        RateLimiter limiter = new RateLimiter(Duration.ofMillis(60));

        long startNanos = System.nanoTime();
        limiter.acquire();
        limiter.acquire();
        limiter.acquire();
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();

        // 3 acquisitions with 60ms interval require at least ~120ms (allow minor timer slack)
        assertTrue(elapsedMillis >= 100, "Expected at least 100ms elapsed, got " + elapsedMillis + "ms");
    }

    @Test
    void enforcesIntervalAcrossConcurrentVirtualThreads() throws Exception {
        RateLimiter limiter = new RateLimiter(Duration.ofMillis(50));
        List<Long> acquiredTimestamps = Collections.synchronizedList(new ArrayList<>());

        long startNanos = System.nanoTime();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 4; i++) {
                futures.add(executor.submit(() -> {
                    try {
                        limiter.acquire();
                        acquiredTimestamps.add(System.nanoTime());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                }));
            }
            for (var future : futures) {
                future.get();
            }
        }
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();

        assertEquals(4, acquiredTimestamps.size());
        // 4 concurrent acquisitions at 50ms spacing need at least ~150ms total
        assertTrue(elapsedMillis >= 120, "Expected at least 120ms elapsed, got " + elapsedMillis + "ms");
    }
}
