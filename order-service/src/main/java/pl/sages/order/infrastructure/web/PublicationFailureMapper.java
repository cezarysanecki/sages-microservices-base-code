package pl.sages.order.infrastructure.web;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import java.util.Map;
import pl.sages.order.domain.order.OrderItemPublisher.PublicationFailure;

@Provider
public class PublicationFailureMapper implements ExceptionMapper<PublicationFailure> {
    public Response toResponse(PublicationFailure e) {
        return Response.status(503).entity(Map.of("error", e.getMessage())).build();
    }
}
