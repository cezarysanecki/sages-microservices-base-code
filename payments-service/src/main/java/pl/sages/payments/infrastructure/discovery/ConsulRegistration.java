package pl.sages.payments.infrastructure.discovery;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.net.URI;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;

@ApplicationScoped
@Slf4j
public class ConsulRegistration {
    private final ConsulAgentClient consul;
    private final boolean enabled;
    private final String name;
    private final String host;
    private final String id;
    private final int port;
    private volatile boolean registered;

    @Inject
    public ConsulRegistration(
            @RestClient ConsulAgentClient consul,
            @ConfigProperty(name = "service.registration.enabled") boolean enabled,
            @ConfigProperty(name = "service.registration.name") String name,
            @ConfigProperty(name = "service.registration.host") String host,
            @ConfigProperty(name = "service.registration.port") int port) {
        this.enabled = enabled;
        this.name = name;
        this.host = host;
        this.port = port;
        this.consul = consul;
        this.id = name + "::" + host + "::" + port;
    }

    void start(@Observes StartupEvent event) {
        if (!enabled) {
            return;
        }
        try {
            String check =
                    URI.create("http://" + host + ":" + port + "/q/health/ready").toASCIIString();
            var registration =
                    new ConsulAgentClient.ServiceRegistration(
                            id,
                            name,
                            host,
                            port,
                            new ConsulAgentClient.HealthCheck(check, "1s", "1s", "1m"));
            try (var response = consul.register(registration)) {
                if (response.getStatus() != 200) {
                    throw new IllegalStateException("Consul HTTP " + response.getStatus());
                }
            }
            registered = true;
            log.info("Registered service={} instance={} readiness={}", name, id, check);
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot register service in Consul", failure);
        }
    }

    void stop(@Observes ShutdownEvent event) {
        if (!registered) {
            return;
        }
        try {
            try (var response = consul.deregister(id)) {
                if (response.getStatus() != 200) {
                    throw new IllegalStateException("Consul HTTP " + response.getStatus());
                }
            }
            registered = false;
            log.info("Deregistered instance={}", id);
        } catch (Exception failure) {
            log.warn(
                    "Cannot deregister instance={}; Consul health check will expire it: {}",
                    id,
                    failure);
        }
    }
}
