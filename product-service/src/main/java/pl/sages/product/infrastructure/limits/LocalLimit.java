package pl.sages.product.infrastructure.limits;

import io.smallrye.faulttolerance.api.RateLimit;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.temporal.ChronoUnit;

@ApplicationScoped
public class LocalLimit {
    @RateLimit(value = 5, window = 60, windowUnit = ChronoUnit.SECONDS)
    public void check() {}
}
