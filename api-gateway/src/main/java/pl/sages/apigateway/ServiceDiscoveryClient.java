package pl.sages.apigateway;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import java.util.List;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

@RegisterRestClient(configKey = "consul-service-discovery")
public interface ServiceDiscoveryClient {
    @GET
    @Path("/v1/health/service/{name}")
    List<ConsulHealthEntry> healthy(
            @PathParam("name") String name, @QueryParam("passing") boolean passing);
}
