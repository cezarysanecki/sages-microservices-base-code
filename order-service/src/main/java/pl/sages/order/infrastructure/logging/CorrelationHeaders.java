package pl.sages.order.infrastructure.logging;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import org.eclipse.microprofile.rest.client.ext.ClientHeadersFactory;
import org.jboss.logging.MDC;

@ApplicationScoped
public class CorrelationHeaders implements ClientHeadersFactory {
    public MultivaluedMap<String, String> update(
            MultivaluedMap<String, String> incoming, MultivaluedMap<String, String> outgoing) {
        var headers = new MultivaluedHashMap<String, String>();
        Object active = MDC.get("correlationId");
        String id = active == null ? incoming.getFirst("X-Correlation-ID") : active.toString();
        if (id != null && id.matches("[A-Za-z0-9._-]{1,64}")) {
            headers.putSingle("X-Correlation-ID", id);
        }
        return headers;
    }
}
