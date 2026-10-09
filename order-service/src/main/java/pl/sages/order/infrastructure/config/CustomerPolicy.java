package pl.sages.order.infrastructure.config;

import io.quarkus.runtime.Startup;
import io.smallrye.config.SmallRyeConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.ForbiddenException;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Startup
@ApplicationScoped
public class CustomerPolicy {
    private final long disallowed;
    private final Config config;

    public CustomerPolicy(
            @ConfigProperty(name = "disallowedCustomerId", defaultValue = "0") long disallowed,
            Config config) {
        if (disallowed < 0) {
            throw new IllegalArgumentException("disallowedCustomerId must be nonnegative");
        }
        this.disallowed = disallowed;
        this.config = config;
    }

    public void check(long customer) {
        if (disallowed > 0 && customer == disallowed) {
            throw new ForbiddenException("Customer is disabled");
        }
    }

    public record View(
            long appliedValue,
            String currentSourceValue,
            String source,
            Integer ordinal,
            boolean requiresRestart) {}

    public View view() {
        var value = config.unwrap(SmallRyeConfig.class).getConfigValue("disallowedCustomerId");
        return new View(
                disallowed,
                value.getValue(),
                value.getConfigSourceName() == null ? "default" : value.getConfigSourceName(),
                value.getConfigSourceName() == null ? null : value.getConfigSourceOrdinal(),
                true);
    }
}
