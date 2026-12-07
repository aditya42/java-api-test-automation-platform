package sports;

import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.core.model.RequestResponsePact;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.core.model.annotations.Pact;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

@ExtendWith(PactConsumerTestExt.class)
class ContractTest {
 @Pact(provider = "score-provider", consumer = "score-client")
 RequestResponsePact scoreContract(PactDslWithProvider builder) {
  return builder.uponReceiving("game lookup")
    .path("/games/g1").method("GET")
    .willRespondWith().status(200)
    .headers(java.util.Map.of("Content-Type","application/json"))
    .body(new PactDslJsonBody().stringValue("id","g1").integerType("score",42).stringValue("status","LIVE"))
    .toPact();
 }
 @Test @PactTestFor(pactMethod = "scoreContract")
 void consumerContract(MockServer mockServer) {
  given().baseUri(mockServer.getUrl()).when().get("/games/g1")
    .then().statusCode(200).body("score",equalTo(42));
 }
}
