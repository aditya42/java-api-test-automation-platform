package sports;
import au.com.dius.pact.consumer.ConsumerPactBuilder;
import au.com.dius.pact.consumer.MockProviderConfig;
import au.com.dius.pact.consumer.ConsumerPactRunnerKt;
import au.com.dius.pact.consumer.PactVerificationResult;
import static org.testng.Assert.*;
import org.testng.annotations.Test;
import static io.restassured.RestAssured.given;
public class ContractTest {
 @Test public void consumerContract(){
 var pact=ConsumerPactBuilder.consumer("score-client").hasPactWith("score-provider")
 .uponReceiving("game lookup").path("/games/g1").method("GET")
 .willRespondWith().status(200).headers(java.util.Map.of("Content-Type","application/json"))
 .body(ApiTest.GAME).toPact();
 var config=MockProviderConfig.createDefault();
 var result=ConsumerPactRunnerKt.runConsumerTest(pact,config,(mock,context)->{
 given().baseUri(mock.getUrl()).get("/games/g1").then().statusCode(200).body("score",org.hamcrest.Matchers.equalTo(42));
 return null;
 });
 assertTrue(result instanceof PactVerificationResult.Ok,String.valueOf(result));
 }
}