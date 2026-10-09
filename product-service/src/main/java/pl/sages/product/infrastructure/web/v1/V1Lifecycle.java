package pl.sages.product.infrastructure.web.v1;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class V1Lifecycle {
    private final Clock clock;
    private final Instant deprecatedAt;
    private final Instant sunsetAt;
    private final URI migrationGuide;

    @Inject
    public V1Lifecycle(
            Clock clock,
            @ConfigProperty(name = "product-api.v1.deprecated-at") Instant deprecatedAt,
            @ConfigProperty(name = "product-api.v1.sunset-at") Instant sunsetAt,
            @ConfigProperty(name = "product-api.v1.migration-guide") URI migrationGuide) {
        if (!deprecatedAt.isBefore(sunsetAt)) {
            throw new IllegalArgumentException("Deprecation must precede sunset");
        }
        this.clock = clock;
        this.deprecatedAt = deprecatedAt;
        this.sunsetAt = sunsetAt;
        this.migrationGuide = migrationGuide;
    }

    public boolean isDeprecated() {
        return !clock.instant().isBefore(deprecatedAt);
    }

    public boolean isGone() {
        return !clock.instant().isBefore(sunsetAt);
    }

    public Instant deprecatedAt() {
        return deprecatedAt;
    }

    public Instant sunsetAt() {
        return sunsetAt;
    }

    public URI migrationGuide() {
        return migrationGuide;
    }
}
