package pl.sages.apigateway;

import jakarta.enterprise.context.ApplicationScoped;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.TimeoutException;
import org.eclipse.microprofile.faulttolerance.Retry;

@ApplicationScoped
public class GatewayRetry {
    private final GatewayHttpAttempt attempt;

    public GatewayRetry(GatewayHttpAttempt attempt) {
        this.attempt = attempt;
    }

    @Retry(
            maxRetries = 2,
            delay = 0,
            jitter = 0,
            retryOn = IOException.class,
            abortOn = GatewayHttpExecutor.BodyTooLarge.class)
    public HttpResponse<byte[]> safe(HttpRequest request, int maxBytes, long deadlineNanos)
            throws IOException, InterruptedException, TimeoutException {
        return attempt.send(request, maxBytes, deadlineNanos);
    }
}
