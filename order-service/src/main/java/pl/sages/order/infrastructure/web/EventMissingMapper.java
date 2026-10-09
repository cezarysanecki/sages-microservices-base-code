package pl.sages.order.infrastructure.web;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import java.util.Map;
import pl.sages.order.domain.eventorder.OrderEventStore;

@Provider
public class EventMissingMapper implements ExceptionMapper<OrderEventStore.Missing> {
    public Response toResponse(OrderEventStore.Missing failure) {
        return Response.status(404).entity(Map.of("error", "event_order_not_found")).build();
    }
}
