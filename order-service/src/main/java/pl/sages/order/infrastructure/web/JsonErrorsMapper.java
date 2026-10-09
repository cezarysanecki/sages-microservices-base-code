package pl.sages.order.infrastructure.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
public class JsonErrorsMapper implements ExceptionMapper<JsonProcessingException> {
    public Response toResponse(JsonProcessingException failure) {
        return Response.status(400)
                .entity(new DomainValidationMapper.Error("Invalid JSON request"))
                .build();
    }
}
