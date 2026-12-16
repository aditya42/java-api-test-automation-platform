package sports;

import static org.testng.Assert.*;

import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.schema.diff.SchemaDiff;
import graphql.schema.diff.SchemaDiffSet;
import graphql.schema.diff.reporting.CapturingReporter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;
import org.testng.annotations.*;

public class GraphWorkflowTest {
  private Scoreboard board;
  private GraphQL graphql;

  @BeforeMethod
  public void setup() throws Exception {
    board = new Scoreboard();
    graphql = ScoreGraph.create(board);
  }

  @AfterMethod(alwaysRun = true)
  public void close() {
    if (board != null) board.close();
  }

  private ExecutionResult mutate(int score, String key) {
    return graphql.execute(
        ExecutionInput.newExecutionInput()
            .query(
                "mutation Change($n:Int!, $k:ID!){setScore(id:\"g1\",score:$n,key:$k){id score}}")
            .variables(Map.of("n", score, "k", key))
            .build());
  }

  @Test
  public void mutationVisibleOverRest() throws Exception {
    try (var http = new ScoreHttp(board)) {
      var result = mutate(68, "change-1");
      assertTrue(result.getErrors().isEmpty(), result.getErrors().toString());
      assertEquals(
          result.<Map<String, Object>>getData().get("setScore"), Map.of("id", "g1", "score", 68));
      new SportsClient(http)
          .request()
          .get("/games/g1")
          .then()
          .statusCode(200)
          .body("score", org.hamcrest.Matchers.equalTo(68));
    }
  }

  @Test
  public void partialErrorsPreserveOtherAliases() {
    var result =
        graphql.execute("{live:game(id:\"g1\"){score} absent:game(id:\"unknown\"){score}}");
    Map<String, Object> data = result.getData();
    assertEquals(data.get("live"), Map.of("score", 42));
    assertTrue(data.containsKey("absent"));
    assertNull(data.get("absent"));
    assertEquals(result.getErrors().size(), 1);
    var error = result.getErrors().getFirst();
    assertEquals(error.getPath(), List.of("absent"));
    assertEquals(error.getExtensions().get("code"), "GAME_NOT_FOUND");
  }

  @Test
  public void invalidAndConflictingMutationsLeaveStateIntact() {
    assertEquals(mutate(-1, "one").getErrors().getFirst().getMessage(), "INVALID_SCORE");
    assertTrue(mutate(99, "one").getErrors().isEmpty());
    assertEquals(mutate(10, "one").getErrors().getFirst().getMessage(), "COMMAND_CONFLICT");
    assertEquals(board.find("g1").orElseThrow().score(), 99);
  }

  @Test
  public void subscriptionDeliversMutationsInOrder() throws Exception {
    var result = graphql.execute("subscription Watch { scoreChanged { id score } }");
    assertTrue(result.getErrors().isEmpty(), result.getErrors().toString());
    Publisher<ExecutionResult> stream = result.getData();
    var subscribed = new CompletableFuture<Subscription>();
    var received = new CompletableFuture<List<Integer>>();
    stream.subscribe(
        new Subscriber<>() {
          private final java.util.ArrayList<Integer> scores = new java.util.ArrayList<>();

          public void onSubscribe(Subscription s) {
            s.request(2);
            subscribed.complete(s);
          }

          public void onNext(ExecutionResult event) {
            if (!event.getErrors().isEmpty()) {
              received.completeExceptionally(new AssertionError(event.getErrors().toString()));
              return;
            }
            Map<String, Map<String, Object>> data = event.getData();
            scores.add((Integer) data.get("scoreChanged").get("score"));
            if (scores.size() == 2) received.complete(List.copyOf(scores));
          }

          public void onError(Throwable t) {
            received.completeExceptionally(t);
          }

          public void onComplete() {
            received.complete(List.copyOf(scores));
          }
        });
    var subscription = subscribed.get(3, TimeUnit.SECONDS);
    try {
      assertTrue(mutate(55, "a").getErrors().isEmpty());
      assertTrue(mutate(55, "a").getErrors().isEmpty());
      assertTrue(mutate(56, "b").getErrors().isEmpty());
      assertEquals(received.get(5, TimeUnit.SECONDS), List.of(55, 56));
    } finally {
      subscription.cancel();
    }
  }

  private int breakingChanges(String current) throws Exception {
    try (var in = getClass().getResourceAsStream("/baseline.graphqls")) {
      var previous = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      var diff = SchemaDiffSet.diffSetFromSdl(previous, current);
      return new SchemaDiff().diffSchema(diff, new CapturingReporter());
    }
  }

  @Test
  public void schemaIsBackwardCompatible() throws Exception {
    assertEquals(breakingChanges(ScoreGraph.schema()), 0);
  }

  @Test
  public void removingScoreIsBreaking() throws Exception {
    assertTrue(breakingChanges(ScoreGraph.schema().replaceFirst("score: Int!", "")) > 0);
  }
}
