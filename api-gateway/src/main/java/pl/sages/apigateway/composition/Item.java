package pl.sages.apigateway.composition;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Item(Long productId, Quantity quantity, Money price) {}
