package pl.sages.apigateway;

import jakarta.enterprise.context.ApplicationScoped;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@ApplicationScoped
public class GatewayHttpAttempt {
    private final HttpClient client =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(400))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();

    public HttpResponse<byte[]> send(HttpRequest request, int maxBytes, long deadlineNanos)
            throws IOException, InterruptedException, TimeoutException {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            throw new TimeoutException("Upstream deadline exceeded");
        }
        CompletableFuture<HttpResponse<byte[]>> pending =
                client.sendAsync(request, ignored -> new LimitedBody(maxBytes));
        try {
            return pending.get(remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException | InterruptedException failure) {
            pending.cancel(true);
            throw failure;
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof GatewayHttpExecutor.BodyTooLarge large) {
                throw large;
            }
            if (cause instanceof IOException io) {
                throw io;
            }
            throw new IllegalStateException("Upstream failed", cause);
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        LimitedBody(int limit) {
            this.limit = limit;
        }

        public CompletionStage<byte[]> getBody() {
            return result;
        }

        public void onSubscribe(Flow.Subscription incoming) {
            subscription = incoming;
            incoming.request(1);
        }

        public void onNext(List<ByteBuffer> chunks) {
            for (ByteBuffer chunk : chunks) {
                if (chunk.remaining() > limit - buffer.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new GatewayHttpExecutor.BodyTooLarge());
                    return;
                }
                byte[] bytes = new byte[chunk.remaining()];
                chunk.get(bytes);
                buffer.writeBytes(bytes);
            }
            subscription.request(1);
        }

        public void onError(Throwable failure) {
            result.completeExceptionally(failure);
        }

        public void onComplete() {
            result.complete(buffer.toByteArray());
        }
    }
}
