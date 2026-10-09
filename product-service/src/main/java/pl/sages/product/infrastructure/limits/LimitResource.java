package pl.sages.product.infrastructure.limits;

import io.smallrye.common.annotation.RunOnVirtualThread;
import io.smallrye.faulttolerance.api.RateLimitException;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import pl.sages.product.infrastructure.auth.SecurityAccess;

@Path("/limits")
@Produces(MediaType.APPLICATION_JSON)
@RunOnVirtualThread
@Slf4j
public class LimitResource {
    private final LocalLimit local;
    private final SharedLimit shared;
    private final BulkheadWork work;
    private final SecurityAccess access;
    private final String instance;

    public LimitResource(
            LocalLimit local,
            SharedLimit shared,
            BulkheadWork work,
            SecurityAccess access,
            @ConfigProperty(name = "lab.instance") String instance) {
        this.local = local;
        this.shared = shared;
        this.work = work;
        this.access = access;
        this.instance = instance;
    }

    @GET
    @Path("/local")
    public Response local(@HeaderParam("X-Lab-Client") String client) {
        client(client);
        try {
            local.check();
            return success();
        } catch (RateLimitException rejected) {
            return rejected(rejected.getRetryAfterMillis());
        }
    }

    @GET
    @Path("/shared")
    public Response shared(@HeaderParam("X-Lab-Client") String client) {
        String identity = client(client);
        try {
            var decision = shared.check(identity);
            return decision.allowed() ? success() : rejected(decision.retryAfterMillis());
        } catch (RuntimeException unavailable) {
            log.warn("Limiter unavailable", unavailable);
            return unavailable("limiter_unavailable");
        }
    }

    @GET
    @Path("/bulkhead")
    public Response bulkhead(@QueryParam("fail") boolean fail) {
        try {
            work.work(fail);
            return success();
        } catch (BulkheadException busy) {
            return unavailable("bulkhead_busy");
        } catch (IllegalStateException failure) {
            return unavailable("work_failed");
        }
    }

    @GET
    @Path("/bulkhead/stats")
    public Response stats() {
        return Response.ok(Map.of("active", work.active(), "maximum", work.maximum()))
                .header("X-Instance", instance)
                .build();
    }

    private String client(String supplied) {
        if (access.enabled()) {
            return access.subject();
        }
        if (!"A".equals(supplied) && !"B".equals(supplied)) {
            throw new BadRequestException("X-Lab-Client must be A or B in the unsecured lab");
        }
        return supplied;
    }

    private Response success() {
        return Response.ok(Map.of("instance", instance)).header("X-Instance", instance).build();
    }

    private Response rejected(long millis) {
        return Response.status(429)
                .header("Retry-After", Long.toString(Math.max(1, (millis + 999) / 1000)))
                .header("X-Instance", instance)
                .entity(Map.of("error", "rate_limit_exceeded"))
                .build();
    }

    private Response unavailable(String error) {
        return Response.status(503)
                .header("Retry-After", "1")
                .header("X-Instance", instance)
                .entity(Map.of("error", error))
                .build();
    }
}
