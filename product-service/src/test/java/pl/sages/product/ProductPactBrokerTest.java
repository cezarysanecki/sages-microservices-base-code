package pl.sages.product;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactBroker;
import au.com.dius.pact.provider.junitsupport.loader.VersionSelector;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;

@EnabledIfSystemProperty(named = "pactbroker.url", matches = ".+")
@QuarkusTest
@Provider("products")
@TestProfile(PactProviderProfile.class)
@PactBroker(url = "${pactbroker.url}", consumerVersionSelectors = @VersionSelector(latest = "true"))
class ProductPactBrokerTest extends PactProductStates {
    @TestHTTPResource URI base;

    @BeforeEach
    void target(PactVerificationContext context) {
        context.setTarget(
                new HttpTestTarget(
                        "localhost", Integer.getInteger("pact.provider.port", base.getPort())));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }
}
