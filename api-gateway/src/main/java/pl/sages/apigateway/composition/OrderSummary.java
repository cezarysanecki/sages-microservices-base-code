package pl.sages.apigateway.composition;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.LocalDate;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderSummary(
        Long id,
        LocalDate orderDate,
        Long customerId,
        String discount,
        String subtotalPrice,
        String totalPrice,
        boolean placed) {}
