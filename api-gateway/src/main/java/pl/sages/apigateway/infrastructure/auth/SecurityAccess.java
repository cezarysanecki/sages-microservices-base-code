package pl.sages.apigateway.infrastructure.auth;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonNumber;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotAuthorizedException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.jwt.JsonWebToken;

@ApplicationScoped
public class SecurityAccess {
    private final SecurityIdentity identity;
    private final boolean enabled;

    public SecurityAccess(
            SecurityIdentity identity,
            @ConfigProperty(name = "training.auth.enabled") boolean enabled) {
        this.identity = identity;
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    public void role(String required) {
        if (!enabled) {
            return;
        }
        if (identity.isAnonymous()) {
            throw new NotAuthorizedException("Bearer");
        }
        if (!identity.hasRole(required) && !identity.hasRole("ADMIN")) {
            throw new ForbiddenException("Required role missing");
        }
    }

    public long customer() {
        role("USER");
        if (!(identity.getPrincipal() instanceof JsonWebToken token)) {
            throw new ForbiddenException("JWT identity required");
        }
        Object claim = token.getClaim("customer_id");
        long value;
        try {
            if (claim instanceof JsonNumber number) {
                value = number.longValueExact();
            } else if (claim instanceof Long number) {
                value = number;
            } else if (claim instanceof Integer number) {
                value = number.longValue();
            } else {
                throw new ArithmeticException();
            }
        } catch (ArithmeticException invalid) {
            throw new ForbiddenException("Invalid customer identity");
        }
        if (value <= 0) {
            throw new ForbiddenException("Invalid customer identity");
        }
        return value;
    }

    public void ownsCustomer(long requested) {
        if (enabled && requested != customer()) {
            throw new ForbiddenException("Different customer");
        }
    }

    public long createCustomer(long requested) {
        if (!enabled) {
            return requested;
        }
        ownsCustomer(requested);
        return customer();
    }

    public String subject() {
        role("USER");
        return identity.getPrincipal().getName();
    }
}
