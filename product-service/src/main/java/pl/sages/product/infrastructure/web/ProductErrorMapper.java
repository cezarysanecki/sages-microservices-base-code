package pl.sages.product.infrastructure.web;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
public class ProductErrorMapper implements ExceptionMapper<WebApplicationException> {
    public Response toResponse(WebApplicationException failure) {
        return Response.fromResponse(failure.getResponse())
                .type(MediaType.APPLICATION_JSON)
                .entity(new ApiError(failure.getMessage()))
                .build();
    }

    public record ApiError(String message) {}
}
