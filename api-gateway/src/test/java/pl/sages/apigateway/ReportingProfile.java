package pl.sages.apigateway;

import io.quarkus.test.junit.QuarkusTestProfile;
import java.util.Map;

public class ReportingProfile implements QuarkusTestProfile {
    public Map<String, String> getConfigOverrides() {
        return Map.of("reporting.enabled", "true", "reporting.spark-ui", "false");
    }
}
