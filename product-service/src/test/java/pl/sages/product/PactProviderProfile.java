package pl.sages.product;

import io.quarkus.test.junit.QuarkusTestProfile;
import java.util.Map;

public class PactProviderProfile implements QuarkusTestProfile {
    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of("products.seed.count", "0");
    }
}
