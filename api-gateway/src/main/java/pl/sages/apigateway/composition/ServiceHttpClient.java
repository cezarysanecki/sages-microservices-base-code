package pl.sages.apigateway.composition;

import jakarta.enterprise.context.ApplicationScoped;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeoutException;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import pl.sages.apigateway.ConsulHealthEntry;
import pl.sages.apigateway.GatewayHttpExecutor;
import pl.sages.apigateway.ServiceDiscoveryClient;

@ApplicationScoped
public class ServiceHttpClient {
    private final ServiceDiscoveryClient discovery;
    private final GatewayHttpExecutor executor;

    public ServiceHttpClient(
            @RestClient ServiceDiscoveryClient discovery, GatewayHttpExecutor executor) {
        this.discovery = discovery;
        this.executor = executor;
    }

    public URI address(String service) throws IOException {
        List<ConsulHealthEntry> instances = discovery.healthy(service, true);
        if (instances.isEmpty()) {
            throw new IOException("No healthy " + service);
        }
        var instance = instances.get(ThreadLocalRandom.current().nextInt(instances.size()));
        try {
            return new URI(
                    "http", null, instance.host(), instance.service().port(), null, null, null);
        } catch (URISyntaxException failure) {
            throw new IOException(failure);
        }
    }

    public HttpResponse<byte[]> get(URI address, String path, long deadline)
            throws IOException, InterruptedException, TimeoutException {
        return get(address, path, deadline, null);
    }

    public HttpResponse<byte[]> get(URI address, String path, long deadline, String authorization)
            throws IOException, InterruptedException, TimeoutException {
        var builder = HttpRequest.newBuilder(URI.create(address.toASCIIString() + path)).GET();
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return executor.execute(builder.build(), 1048576, deadline, true);
    }
}
