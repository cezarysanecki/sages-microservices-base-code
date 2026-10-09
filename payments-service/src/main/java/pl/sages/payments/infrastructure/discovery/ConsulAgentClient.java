package pl.sages.payments.infrastructure.discovery;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

@Path("/v1/agent/service")
@RegisterRestClient(configKey = "consul-registration")
public interface ConsulAgentClient {
    @PUT
    @Path("/register")
    @Consumes(MediaType.APPLICATION_JSON)
    Response register(ServiceRegistration registration);

    @PUT
    @Path("/deregister/{id}")
    Response deregister(@PathParam("id") String id);

    record ServiceRegistration(
            @JsonProperty("ID") String id,
            @JsonProperty("Name") String name,
            @JsonProperty("Address") String address,
            @JsonProperty("Port") int port,
            @JsonProperty("Check") HealthCheck check) {}

    record HealthCheck(
            @JsonProperty("HTTP") String http,
            @JsonProperty("Interval") String interval,
            @JsonProperty("Timeout") String timeout,
            @JsonProperty("DeregisterCriticalServiceAfter")
                    String deregisterCriticalServiceAfter) {}
}
