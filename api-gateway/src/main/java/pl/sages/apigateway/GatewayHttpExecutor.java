package pl.sages.apigateway;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.TimeoutException;

@ApplicationScoped
public class GatewayHttpExecutor {
    @Inject GatewayHttpAttempt attempt;
    @Inject GatewayRetry retry;

    public HttpResponse<byte[]> execute(
            HttpRequest request, int maxBytes, long deadlineNanos, boolean safe)
            throws IOException, InterruptedException, TimeoutException {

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
