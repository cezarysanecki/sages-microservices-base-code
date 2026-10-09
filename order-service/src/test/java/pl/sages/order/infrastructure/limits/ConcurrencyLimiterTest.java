package pl.sages.order.infrastructure.limits;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ConcurrencyLimiterTest {
    @Test
    void rejectionDoesNotAddPermitsAndFailureReleasesTheAcquiredPermit() {
        var limiter = new ConcurrencyLimiter(1);
        limiter.limit(
                () -> {
                    for (int i = 0; i < 3; i++) {
                        assertThrows(IllegalStateException.class, () -> limiter.limit(() -> 42));
                    }
                    return 0;
                });
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        limiter.limit(
                                () -> {
                                    throw new IllegalArgumentException("work failed");
                                }));
        assertEquals(42, limiter.limit(() -> 42));
        limiter.limit(
                () -> {
                    assertThrows(IllegalStateException.class, () -> limiter.limit(() -> 42));
                    return 0;
                });
    }
}
