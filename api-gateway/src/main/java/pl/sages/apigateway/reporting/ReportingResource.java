package pl.sages.apigateway.reporting;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.util.Map;
import lombok.RequiredArgsConstructor;

@Path("/reports")
@Produces(MediaType.APPLICATION_JSON)
@RunOnVirtualThread
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class ReportingResource {
    private final ReportingSnapshot snapshots;

    @GET
    @Path("/product-order-payment")
    public ReportingSnapshot.Report report() {
        return snapshots.report();
    }

    @POST
    @Path("/snapshot")
    public Response refresh() {
        try {
            snapshots.refresh();
            return Response.noContent().build();
        } catch (RuntimeException failure) {
            return Response.status(503)
                    .entity(
                            Map.of(
                                    "message",
                                    "Snapshot refresh failed; previous snapshot retained"))
                    .build();
        }
    }

    @POST
    @Path("/parquet/compare")
    public ParquetComparison.Result compare() throws IOException {
        return snapshots.compare();
    }
}
