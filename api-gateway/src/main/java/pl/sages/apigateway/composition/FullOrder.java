package pl.sages.apigateway.composition;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record FullOrder(OrderSummary order, List<Item> items) {}
