package pl.sages.payment.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import pl.sages.payment.infrastructure.saga.SagaParticipant;
import pl.sages.payment.infrastructure.saga.SagaProtocol.Command;
import pl.sages.payment.infrastructure.saga.SagaProtocol.Reply;

@Path("/saga")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class SagaCommandResource {
    private final SagaParticipant participant;

    @POST
    @Path("/commands")
    public Response accept(Command command) {
        participant.accept(command);
        return Response.accepted(Map.of("commandId", command.commandId()))
                .location(URI.create("/saga/results/" + command.commandId()))
                .build();
    }

    @GET
    @Path("/results/{commandId}")
    public Reply result(@PathParam("commandId") UUID commandId) {
        return participant.result(commandId);
    }

    @POST
    @Path("/results/{commandId}/ack")
    public Response acknowledge(@PathParam("commandId") UUID commandId) {
        participant.acknowledge(commandId);
        return Response.noContent().build();
    }
}
