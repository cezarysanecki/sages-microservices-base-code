package pl.sages.apigateway.composition;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ProductTransport(Long id, String name, String price, String currency) {}
