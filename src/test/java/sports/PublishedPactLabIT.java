package sports;

import static org.junit.jupiter.api.Assertions.assertTrue;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactBroker;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** An empty, isolated Broker receives only this run's consumer pact. */
@Provider("score-provider")
@PactBroker(url = "${pactbroker.url}")
class PublishedPactLabIT {
  static final Network network = Network.newNetwork();
  static final PostgreSQLContainer<?> db =
      new PostgreSQLContainer<>("postgres:16-alpine")
          .withNetwork(network)
          .withNetworkAliases("brokerdb");
  static final GenericContainer<?> broker =
      new GenericContainer<>("pactfoundation/pact-broker:2.143.0-pactbroker2.121.0")
          .withNetwork(network)
          .withExposedPorts(9292)
          .withEnv("PACT_BROKER_DATABASE_HOST", "brokerdb")
          .withEnv("PACT_BROKER_DATABASE_NAME", db.getDatabaseName())
          .withEnv("PACT_BROKER_DATABASE_USERNAME", db.getUsername())
          .withEnv("PACT_BROKER_DATABASE_PASSWORD", db.getPassword())
          .withEnv("PACT_BROKER_LOG_LEVEL", "WARN")
          .waitingFor(
              Wait.forHttp("/diagnostic/status/heartbeat")
                  .forStatusCode(200)
                  .withStartupTimeout(Duration.ofMinutes(2)));
  static ScoreHttp provider;

  @BeforeAll
  static void setup() throws Exception {
    db.start();
    broker.start();
    provider = new ScoreHttp(new Scoreboard());
    String root = "http://" + broker.getHost() + ":" + broker.getMappedPort(9292);
    String version = System.getenv().getOrDefault("GITHUB_SHA", "local-build");
    var path = Path.of("target/pacts/score-client-score-provider.json");
    try (var client = HttpClient.newHttpClient()) {
      var publish =
          HttpRequest.newBuilder(
                  URI.create(
                      root
                          + "/pacts/provider/score-provider/consumer/score-client/version/"
                          + version))
              .timeout(Duration.ofSeconds(20))
              .header("Content-Type", "application/json")
              .PUT(HttpRequest.BodyPublishers.ofFile(path))
              .build();
      int code = client.send(publish, HttpResponse.BodyHandlers.discarding()).statusCode();
      assertTrue(code == 200 || code == 201, "Pact publication returned " + code);
    }
    System.setProperty("pactbroker.url", root);
    System.setProperty("pact.provider.version", version);
    System.setProperty("pact.verifier.publishResults", "true");
  }

  @BeforeEach
  void target(PactVerificationContext context) {
    context.setTarget(new HttpTestTarget("127.0.0.1", provider.port()));
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void verifyFromBroker(PactVerificationContext context) {
    context.verifyInteraction();
  }

  @AfterAll
  static void stop() {
    for (String key :
        new String[] {"pactbroker.url", "pact.provider.version", "pact.verifier.publishResults"}) {
      System.clearProperty(key);
    }
    if (provider != null) provider.close();
    broker.stop();
    db.stop();
    network.close();
  }
}
