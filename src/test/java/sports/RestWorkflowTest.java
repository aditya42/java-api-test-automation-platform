package sports;

import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.testng.Assert.*;
import static sports.SportsClient.json;

import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.testng.annotations.*;

public class RestWorkflowTest {
  private ScoreHttp server;
  private SportsClient client;
  private AtomicInteger delivered;

  @BeforeMethod
  public void start() throws Exception {
    delivered = new AtomicInteger();
    server = new ScoreHttp(new Scoreboard(change -> delivered.incrementAndGet()));
    client = new SportsClient(server);
  }

  @AfterMethod(alwaysRun = true)
  public void stop() {
    if (server != null) server.close();
  }

  @Test
  public void clientCredentials() {
    client
        .grant(server.credential(), "read")
        .then()
        .spec(json(200))
        .header("Cache-Control", "no-store")
        .body(
            "token_type",
            equalTo("Bearer"),
            "scope",
            equalTo("read"),
            "access_token",
            notNullValue());
  }

  @Test
  public void invalidClientRejected() {
    client
        .grant("invalid-fixture", "read")
        .then()
        .spec(json(401))
        .body("error", equalTo("invalid_client"));
  }

  @Test
  public void readScopeCannotWrite() {
    client
        .update(client.token("read"), "g1", "cmd", 80)
        .then()
        .spec(json(403))
        .body("error", equalTo("insufficient_scope"));
    assertEquals(delivered.get(), 0);
  }

  @Test
  public void missingBearerChallenged() {
    client.request().get("/games").then().spec(json(401)).header("WWW-Authenticate", "Bearer");
  }

  @Test
  public void accessTokenRenewal() {
    client.page(null, 3).then().spec(json(200));
    server.expireTokens();
    client.page("3", 3).then().spec(json(200)).body("items.size()", equalTo(2));
    assertEquals(client.grants(), 2);
  }

  @Test
  public void paginationEndsWithoutGapsOrDuplicates() {
    assertEquals(client.gameIds(2), List.of("g1", "g2", "g3", "g4", "g5"));
    assertEquals(client.grants(), 1);
  }

  @Test
  public void invalidCursorAndLimits() {
    client.page("99", 2).then().spec(json(400));
    client.page("invalid", 2).then().spec(json(400));
    client.page(null, 0).then().spec(json(400));
    assertEquals(client.grants(), 1);
  }

  @Test
  public void replayReturnsOriginalResult() {
    var token = client.token("write");
    client
        .update(token, "g1", "first", 50)
        .then()
        .spec(json(200))
        .header("Idempotent-Replay", "false")
        .body(matchesJsonSchemaInClasspath("game-schema.json"));
    client.update(token, "g1", "second", 60).then().spec(json(200));
    client
        .update(token, "g1", "first", 50)
        .then()
        .spec(json(200))
        .header("Idempotent-Replay", "true")
        .body("score", equalTo(50));
    client.request().get("/games/g1").then().spec(json(200)).body("score", equalTo(60));
    assertEquals(delivered.get(), 2);
  }

  @Test
  public void conflictingReplay() {
    var token = client.token("write");
    client.update(token, "g1", "shared", 50).then().spec(json(200));
    client
        .update(token, "g1", "shared", 60)
        .then()
        .spec(json(409))
        .body("error", equalTo("idempotency_conflict"));
    client.update(token, "g2", "shared", 50).then().spec(json(409));
    assertEquals(delivered.get(), 1);
  }

  @Test
  public void concurrentDuplicateWrites() throws Exception {
    var token = client.token("write");
    var barrier = new CyclicBarrier(2);
    Callable<String> send =
        () -> {
          barrier.await(5, TimeUnit.SECONDS);
          return client
              .update(token, "g1", "same", 90)
              .then()
              .spec(json(200))
              .extract()
              .header("Idempotent-Replay");
        };
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var a = pool.submit(send);
      var b = pool.submit(send);
      assertNotEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
      assertEquals(delivered.get(), 1);
    }
  }

  @Test
  public void invalidCommandsNeverPublish() {
    var token = client.token("write");
    client.update(token, "g1", null, 11).then().spec(json(400));
    client.update(token, "g1", "negative", -1).then().spec(json(400));
    client.update(token, "g1", "large", 1000).then().spec(json(400));
    client.update(token, "missing", "unknown", 11).then().spec(json(404));
    client
        .request()
        .auth()
        .oauth2(token)
        .header("Idempotency-Key", "bad")
        .contentType("application/json")
        .body("{")
        .post("/games/g1/score")
        .then()
        .spec(json(400));
    client
        .request()
        .auth()
        .oauth2(token)
        .contentType("text/plain")
        .body("score")
        .post("/games/g1/score")
        .then()
        .spec(json(415));
    assertEquals(delivered.get(), 0);
  }
}
