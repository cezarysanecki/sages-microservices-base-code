package pl.sages.order.infrastructure.web;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import java.util.Map;
import pl.sages.order.domain.eventorder.OrderEventStore;

@Provider
public class EventConflictMapper implements ExceptionMapper<OrderEventStore.Conflict> {
    public Response toResponse(OrderEventStore.Conflict failure) {
        return Response.status(409).entity(Map.of("error", "version_conflict")).build();
    }
}
