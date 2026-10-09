package pl.sages.apigateway;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.TimeoutException;

@ApplicationScoped
public class GatewayHttpExecutor {
    @Inject OpenTelemetry telemetry;
    @Inject GatewayHttpAttempt attempt;
    @Inject GatewayRetry retry;

    @WithSpan(value = "gateway.forward", kind = SpanKind.CLIENT)
    public HttpResponse<byte[]> execute(
            HttpRequest request, int maxBytes, long deadlineNanos, boolean safe)
            throws IOException, InterruptedException, TimeoutException {

        var propagated =
                HttpRequest.newBuilder(request.uri())
                        .method(
                                request.method(),
                                request.bodyPublisher()
                                        .orElseGet(HttpRequest.BodyPublishers::noBody));
        request.headers()
                .map()
                .forEach(
                        (name, values) -> {
                            if (!name.equalsIgnoreCase("traceparent")
                                    && !name.equalsIgnoreCase("tracestate")) {
                                values.forEach(value -> propagated.header(name, value));
                            }
                        });
        request.timeout().ifPresent(propagated::timeout);
        telemetry
                .getPropagators()
                .getTextMapPropagator()
                .inject(
                        Context.current(),
                        propagated,
                        (carrier, key, value) -> carrier.setHeader(key, value));
        request = propagated.build();
        return safe
                ? retry.safe(request, maxBytes, deadlineNanos)
                : attempt.send(request, maxBytes, deadlineNanos);
    }

    public static class BodyTooLarge extends IOException {
        public BodyTooLarge() {
            super("Upstream body exceeds gateway limit");
        }
    }
}
