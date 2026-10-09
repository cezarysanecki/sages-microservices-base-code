package pl.sages.product.infrastructure.web.v1;

import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import java.time.Clock;

public class ClockProvider {
    @Produces
    @Singleton
    public Clock clock() {
        return Clock.systemUTC();
    }
}
