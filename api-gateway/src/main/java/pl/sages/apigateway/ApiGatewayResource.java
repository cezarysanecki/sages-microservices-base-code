package pl.sages.apigateway;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HEAD;
import jakarta.ws.rs.OPTIONS;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import pl.sages.apigateway.logging.CorrelationContext;

@Path("/gateway/{service}/{path:.*}")
@RunOnVirtualThread
@Slf4j
public class ApiGatewayResource {
    @Inject CorrelationContext correlation;
    private static final Set<String> ALLOWED =
            Set.of("order-service", "product-service", "payments-service");
    private static final Set<String> HOP =
            Set.of(
                    "connection",
                    "keep-alive",
                    "proxy-authenticate",
                    "proxy-authorization",
                    "te",
                    "trailer",
                    "transfer-encoding",
                    "upgrade",
                    "host",
                    "content-length",
                    "expect");
    private final ServiceDiscoveryClient discovery;
    private final GatewayHttpExecutor executor;
    private final int maxBytes;
    private final long deadlineMillis;

    public ApiGatewayResource(
            @RestClient ServiceDiscoveryClient discovery,
            GatewayHttpExecutor executor,
            @ConfigProperty(name = "gateway.max-bytes") int maxBytes,
            @ConfigProperty(name = "gateway.deadline-ms") long deadlineMillis) {
        this.discovery = discovery;
        this.executor = executor;
        this.maxBytes = maxBytes;
        this.deadlineMillis = deadlineMillis;
    }

    @GET
    public Response get(
            @PathParam("service") String service, @Context HttpHeaders h, @Context UriInfo u) {
        return route("GET", service, h, u, null);
    }

    @HEAD
    public Response head(
            @PathParam("service") String service, @Context HttpHeaders h, @Context UriInfo u) {
        return route("HEAD", service, h, u, null);
    }

    @POST
    public Response post(
            @PathParam("service") String service,
            @Context HttpHeaders h,
            @Context UriInfo u,
            InputStream b) {
        return route("POST", service, h, u, b);
    }

    @PUT
    public Response put(
            @PathParam("service") String service,
            @Context HttpHeaders h,
            @Context UriInfo u,
            InputStream b) {
        return route("PUT", service, h, u, b);
    }

    @PATCH
    public Response patch(
            @PathParam("service") String service,
            @Context HttpHeaders h,
            @Context UriInfo u,
            InputStream b) {
        return route("PATCH", service, h, u, b);
    }

    @DELETE
    public Response delete(
            @PathParam("service") String service,
            @Context HttpHeaders h,
            @Context UriInfo u,
            InputStream b) {
        return route("DELETE", service, h, u, b);
    }

    @OPTIONS
    public Response options(
            @PathParam("service") String service, @Context HttpHeaders h, @Context UriInfo u) {
        return route("OPTIONS", service, h, u, null);
    }

    private Response route(
            String method, String service, HttpHeaders headers, UriInfo uri, InputStream body) {
        String supplied = headers.getHeaderString("X-Request-ID");
        String requestId =
                supplied != null && supplied.matches("[A-Za-z0-9._-]{1,64}")
                        ? supplied
                        : UUID.randomUUID().toString();
        long started = System.nanoTime();
        Response response;
        try {
            response =
                    forward(
                            method,
                            service,
                            headers,
                            uri,
                            body,
                            requestId,
                            started + deadlineMillis * 1_000_000L);
        } catch (TimeoutException failure) {
            response = problem(504, "Upstream deadline exceeded");
        } catch (GatewayHttpExecutor.BodyTooLarge failure) {
            response = problem(502, "Upstream response too large");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            response = problem(503, "Request interrupted");
        } catch (IOException | URISyntaxException | RuntimeException failure) {
            response = problem(503, "Upstream unavailable");
        }
        log.info(
                "gateway requestId={} method={} service={} status={} elapsedMs={}",
                requestId,
                method,
                service,
                response.getStatus(),
                (System.nanoTime() - started) / 1_000_000);
        return Response.fromResponse(response).header("X-Request-ID", requestId).build();
    }

    private Response forward(
            String method,
            String service,
            HttpHeaders headers,
            UriInfo uri,
            InputStream body,
            String requestId,
            long deadline)
            throws IOException, InterruptedException, TimeoutException, URISyntaxException {
        if (!ALLOWED.contains(service)) {
            return problem(404, "Unknown route");
        }
        byte[] bytes = body == null ? new byte[0] : body.readNBytes(maxBytes + 1);
        if (bytes.length > maxBytes) {
            return problem(413, "Request body too large");
        }
        List<ConsulHealthEntry> instances = discovery.healthy(service, true);
        if (instances.isEmpty()) {
            return problem(503, "No healthy service instance");
        }
        ConsulHealthEntry instance =
                instances.get(ThreadLocalRandom.current().nextInt(instances.size()));
        URI authority =
                new URI("http", null, instance.host(), instance.service().port(), null, null, null);
        String prefix = "/gateway/" + service;
        String rawPath = uri.getRequestUri().getRawPath().substring(prefix.length());
        String query = uri.getRequestUri().getRawQuery();
        // Concatenation preserves encoding. URI.resolve would allow //host paths to replace the
        // authority.
        URI target =
                URI.create(
                        authority.toASCIIString() + rawPath + (query == null ? "" : "?" + query));
        HttpRequest.Builder builder =
                HttpRequest.newBuilder(target)
                        .method(
                                method,
                                bytes.length == 0
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofByteArray(bytes));
        Set<String> removed = excluded(headers.getRequestHeaders());
        headers.getRequestHeaders()
                .forEach(
                        (name, values) -> {
                            if (!removed.contains(name.toLowerCase(Locale.ROOT))
                                    && !name.equalsIgnoreCase("X-Request-ID")
                                    && !name.equalsIgnoreCase("X-Correlation-ID")) {
                                values.forEach(value -> builder.header(name, value));
                            }
                        });
        builder.header("X-Request-ID", requestId);
        builder.setHeader("X-Correlation-ID", correlation.id());
        HttpResponse<byte[]> upstream =
                executor.execute(
                        builder.build(),
                        maxBytes,
                        deadline,
                        Set.of("GET", "HEAD").contains(method));
        Response.ResponseBuilder result = Response.status(upstream.statusCode());
        if (!method.equals("HEAD")
                && upstream.statusCode() != 204
                && upstream.statusCode() != 304) {
            result.entity(upstream.body());
        }
        Set<String> responseRemoved = excluded(upstream.headers().map());
        upstream.headers()
                .map()
                .forEach(
                        (name, values) -> {
                            if (!responseRemoved.contains(name.toLowerCase(Locale.ROOT))
                                    && !name.equalsIgnoreCase("X-Request-ID")) {
                                values.forEach(
                                        value ->
                                                result.header(
                                                        name,
                                                        name.equalsIgnoreCase("Location")
                                                                ? location(value, target, prefix)
                                                                : value));
                            }
                        });
        return result.build();
    }

    static Set<String> excluded(Map<String, List<String>> headers) {
        Set<String> removed = new HashSet<>(HOP);
        headers.forEach(
                (name, values) -> {
                    // HTTP/2 pseudo headers belong to the transport, never to forwarded HTTP
                    // fields.
                    if (name.startsWith(":")) {
                        removed.add(name);
                    }
                    if (name.equalsIgnoreCase("Connection")) {
                        values.forEach(
                                value -> {
                                    for (String token : value.split(",")) {
                                        removed.add(token.trim().toLowerCase(Locale.ROOT));
                                    }
                                });
                    }
                });
        return removed;
    }

    private static String location(String value, URI target, String prefix) {
        URI resolved = target.resolve(value);
        if (resolved.getAuthority() != null
                && resolved.getAuthority().equals(target.getAuthority())) {
            return prefix
                    + resolved.getRawPath()
                    + (resolved.getRawQuery() == null ? "" : "?" + resolved.getRawQuery());
        }
        return value;
    }

    private static Response problem(int status, String title) {
        return Response.status(status)
                .type("application/problem+json")
                .entity(Map.of("status", status, "title", title))
                .build();
    }
}
