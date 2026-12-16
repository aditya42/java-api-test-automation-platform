package sports;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

@Provider("score-provider")
@PactFolder("target/pacts")
class ProviderIT {
  private static ScoreHttp provider;

  @BeforeAll
  static void start() throws Exception {
    provider = new ScoreHttp(new Scoreboard());
  }

  @AfterAll
  static void stop() {
    if (provider != null) provider.close();
  }

  @BeforeEach
  void target(PactVerificationContext context) {
    context.setTarget(new HttpTestTarget("127.0.0.1", provider.port()));
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void verifyProvider(PactVerificationContext context) {
    context.verifyInteraction();
  }
}
