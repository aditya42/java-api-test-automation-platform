package sports;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.*;
import static org.testng.Assert.*;

import com.github.tomakehurst.wiremock.WireMockServer;
import graphql.ExecutionInput;
import graphql.GraphQL;
import graphql.schema.idl.*;
import io.swagger.v3.parser.OpenAPIV3Parser;
import java.time.Duration;
import java.util.Map;
import org.testng.annotations.*;

public class ApiTest {
  WireMockServer server;
  static final String GAME = "{\"id\":\"g1\",\"score\":42,\"status\":\"LIVE\"}";

  @BeforeMethod
  public void start() {
    server = new WireMockServer(0);
    server.start();
  }

  @AfterMethod(alwaysRun = true)
  public void stop() {
    if (server != null) server.stop();
  }

  @Test
  public void restSchema() {
    server.stubFor(get(urlEqualTo("/games/g1")).willReturn(okJson(GAME)));
    given()
        .baseUri(server.baseUrl())
        .when()
        .get("/games/g1")
        .then()
        .statusCode(200)
        .body(matchesJsonSchemaInClasspath("game-schema.json"))
        .body("score", equalTo(42));
    server.verify(getRequestedFor(urlEqualTo("/games/g1")));
  }

  @Test
  public void openApiContract() {
    var result = new OpenAPIV3Parser().readLocation("src/test/resources/openapi.yaml", null, null);
    assertNotNull(result.getOpenAPI());
    assertTrue(
        result.getMessages() == null || result.getMessages().isEmpty(),
        String.valueOf(result.getMessages()));
    assertNotNull(
        result.getOpenAPI().getPaths().get("/games/{id}").getGet().getResponses().get("200"));
    var paths = result.getOpenAPI().getPaths();
    var write = paths.get("/games/{id}/score").getPost();
    assertEquals(write.getSecurity().getFirst().get("oauth"), java.util.List.of("write"));
    assertTrue(
        write.getParameters().stream()
            .anyMatch(p -> "Idempotency-Key".equals(p.getName()) && p.getRequired()));
    assertTrue(
        write
            .getResponses()
            .keySet()
            .containsAll(java.util.Set.of("200", "400", "401", "403", "404", "409", "415", "503")));
    assertEquals(
        paths.get("/games").getGet().getSecurity().getFirst().get("oauth"),
        java.util.List.of("read"));
    var properties = result.getOpenAPI().getComponents().getSchemas().get("Game").getProperties();
    assertEquals(properties.keySet(), java.util.Set.of("id", "score", "status"));
    assertEquals(
        result
            .getOpenAPI()
            .getComponents()
            .getSecuritySchemes()
            .get("oauth")
            .getFlows()
            .getClientCredentials()
            .getTokenUrl(),
        "/oauth/token");
  }

  @Test
  public void missingGame() {
    given().baseUri(server.baseUrl()).get("/games/missing").then().statusCode(404);
  }

  @Test
  public void upstreamUnavailable() {
    server.stubFor(get(urlEqualTo("/feed")).willReturn(aResponse().withStatus(503)));
    given().baseUri(server.baseUrl()).get("/feed").then().statusCode(503);
  }

  GraphQL graph() {
    var registry =
        new SchemaParser()
            .parse(
                "type Query { game(id: ID!): Game } type Game { id: ID!, score: Int!, status:"
                    + " String! }");
    var wiring =
        RuntimeWiring.newRuntimeWiring()
            .type(
                "Query",
                t ->
                    t.dataFetcher(
                        "game",
                        env -> {
                          var response =
                              given()
                                  .baseUri(server.baseUrl())
                                  .get("/games/" + env.getArgument("id"));
                          if (response.statusCode() != 200)
                            throw new IllegalStateException("Upstream failure");
                          return response.jsonPath().getMap("");
                        }))
            .build();
    return GraphQL.newGraphQL(new SchemaGenerator().makeExecutableSchema(registry, wiring)).build();
  }

  @Test
  public void graphCrossService() {
    server.stubFor(get(urlEqualTo("/games/g1")).willReturn(okJson(GAME)));
    var result =
        graph()
            .execute(
                ExecutionInput.newExecutionInput()
                    .query("query($id:ID!){game(id:$id){id score status}}")
                    .variables(Map.of("id", "g1"))
                    .build());
    assertTrue(result.getErrors().isEmpty());
    Map<String, Object> data = result.getData();
    assertEquals(((Map<?, ?>) data.get("game")).get("score"), 42);
    server.verify(1, getRequestedFor(urlEqualTo("/games/g1")));
  }

  @Test
  public void graphInvalidField() {
    assertFalse(graph().execute("{game(id:\"g1\"){unknown}}").getErrors().isEmpty());
    server.verify(0, getRequestedFor(urlMatching(".*")));
  }

  @Test
  public void graphUpstreamFailure() {
    server.stubFor(get(urlEqualTo("/games/g1")).willReturn(aResponse().withStatus(503)));
    assertFalse(graph().execute("{game(id:\"g1\"){score}}").getErrors().isEmpty());
  }

  @Test
  public void eventualConsistency() {
    server.stubFor(
        get(urlEqualTo("/games/g1"))
            .inScenario("updates")
            .whenScenarioStateIs("Started")
            .willReturn(okJson("{\"score\":0}"))
            .willSetStateTo("updated"));
    server.stubFor(
        get(urlEqualTo("/games/g1"))
            .inScenario("updates")
            .whenScenarioStateIs("updated")
            .willReturn(okJson(GAME)));
    await()
        .atMost(Duration.ofSeconds(3))
        .pollInterval(Duration.ofMillis(50))
        .untilAsserted(
            () ->
                given()
                    .baseUri(server.baseUrl())
                    .get("/games/g1")
                    .then()
                    .body("score", equalTo(42)));
  }
}
