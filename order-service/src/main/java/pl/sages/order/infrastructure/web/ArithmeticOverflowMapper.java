package pl.sages.order.infrastructure.web;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
public class ArithmeticOverflowMapper implements ExceptionMapper<ArithmeticException> {
    @Override
    public Response toResponse(ArithmeticException exception) {
        return Response.status(Response.Status.BAD_REQUEST)
                .entity(new DomainValidationMapper.Error("Amount exceeds supported range"))
                .build();
    }
}
