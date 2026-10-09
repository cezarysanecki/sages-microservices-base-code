package pl.sages.order.infrastructure.web;

import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import jakarta.annotation.Priority;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
@Priority(1)
public class JsonTypeErrorsMapper implements ExceptionMapper<MismatchedInputException> {
    public Response toResponse(MismatchedInputException failure) {
        return Response.status(400)
                .entity(new DomainValidationMapper.Error("Invalid JSON field type"))
                .build();
    }
}
