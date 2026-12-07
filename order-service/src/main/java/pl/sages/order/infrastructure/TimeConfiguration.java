package pl.sages.order.infrastructure;

import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import java.time.Clock;

public class TimeConfiguration {

    @Produces
    @Singleton
    Clock clock() {
        return Clock.systemUTC();
    }
}
