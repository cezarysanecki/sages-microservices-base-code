package pl.sages.payment.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import pl.sages.payment.infrastructure.messaging.ConsumptionLog;

@Path("/diagnostics/kafka")
@Produces(MediaType.APPLICATION_JSON)
public class KafkaDiagnosticsResource {
    private final ConsumptionLog log;

    @Inject
    public KafkaDiagnosticsResource(ConsumptionLog log) {
        this.log = log;
    }

    @GET
    public List<ConsumptionLog.Record> recent() {
        return log.recent();
    }
}
