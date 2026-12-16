package sports;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(PactConsumerTestExt.class)
class ContractTest {
  @Pact(provider = "score-provider", consumer = "score-client")
  public V4Pact scoreContract(PactBuilder builder) {
    return builder
        .usingLegacyDsl()
        .uponReceiving("game lookup")
        .path("/games/g1")
        .method("GET")
        .willRespondWith()
        .status(200)
        .headers(java.util.Map.of("Content-Type", "application/json"))
        .body(
            new au.com.dius.pact.consumer.dsl.PactDslJsonBody()
                .stringValue("id", "g1")
                .integerType("score", 42)
                .stringValue("status", "LIVE"))
        .toPact(V4Pact.class);
  }

  @Test
  @PactTestFor(pactMethod = "scoreContract")
  void consumerContract(MockServer mockServer) {
    given()
        .baseUri(mockServer.getUrl())
        .when()
        .get("/games/g1")
        .then()
        .statusCode(200)
        .body("score", equalTo(42));
  }
}
