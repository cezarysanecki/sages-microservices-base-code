package pl.sages.product.infrastructure.web.v1;

import jakarta.inject.Inject;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

@Provider
@DeprecatedApi
public class DeprecationFilter implements ContainerRequestFilter, ContainerResponseFilter {
    private final V1Lifecycle lifecycle;

    @Inject
    public DeprecationFilter(V1Lifecycle lifecycle) {
        this.lifecycle = lifecycle;
    }

    @Override
    public void filter(ContainerRequestContext request) {
        if (lifecycle.isGone()) {
            request.abortWith(
                    Response.status(410)
                            .type("application/problem+json")
                            .entity(
                                    Map.of(
                                            "type",
                                            "https://training.local/problems/api-version-retired",
                                            "title",
                                            "Product API v1 is no longer available",
                                            "status",
                                            410,
                                            "successor",
                                            "/v2/products"))
                            .build());
        }
    }

    @Override
    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        if (!lifecycle.isDeprecated()) {
            return;
        }
        response.getHeaders()
                .putSingle("Deprecation", "@" + lifecycle.deprecatedAt().getEpochSecond());
        response.getHeaders()
                .putSingle(
                        "Sunset",
                        DateTimeFormatter.RFC_1123_DATE_TIME.format(
                                lifecycle.sunsetAt().atZone(ZoneOffset.UTC)));
        response.getHeaders()
                .add(
                        "Link",
                        "<"
                                + lifecycle.migrationGuide()
                                + ">; rel=\"deprecation\"; type=\"text/html\"");
        response.getHeaders().add("Link", "</v2/products>; rel=\"successor-version\"");
    }
}
