package pl.sages.apigateway;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ConsulHealthEntry(
        @JsonProperty("Node") Node node, @JsonProperty("Service") Service service) {
    public String host() {
        return service.address() == null || service.address().isBlank()
                ? node.address()
                : service.address();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Node(@JsonProperty("Address") String address) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Service(
            @JsonProperty("Address") String address, @JsonProperty("Port") int port) {}
}
