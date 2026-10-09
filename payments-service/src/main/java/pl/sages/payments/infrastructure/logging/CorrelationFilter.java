package pl.sages.payments.infrastructure.logging;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.ext.Provider;
import lombok.extern.slf4j.Slf4j;
import org.jboss.logging.MDC;

@Provider
@Slf4j
public class CorrelationFilter implements ContainerRequestFilter, ContainerResponseFilter {
    private final CorrelationContext correlation;

    public CorrelationFilter(CorrelationContext correlation) {
        this.correlation = correlation;
    }

    public void filter(ContainerRequestContext request) {
        correlation.accept(request.getHeaderString("X-Correlation-ID"));
        MDC.put("correlationId", correlation.id());
    }

    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        response.getHeaders().putSingle("X-Correlation-ID", correlation.id());
        try {
            log.info(
                    "HTTP operation completed method={} status={}",
                    request.getMethod(),
                    response.getStatus());
        } finally {
            MDC.remove("correlationId");
        }
    }
}
