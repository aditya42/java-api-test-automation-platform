package sports;

import graphql.GraphQL;
import graphql.GraphqlErrorBuilder;
import graphql.execution.DataFetcherResult;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import sports.Scoreboard.Game;

/** Query, mutation and subscription resolvers using the same state as the HTTP provider. */
public final class ScoreGraph {
  private ScoreGraph() {}

  public static String schema() throws IOException {
    try (var in = Objects.requireNonNull(ScoreGraph.class.getResourceAsStream("/score.graphqls"))) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  public static GraphQL create(Scoreboard board) throws IOException {
    var wiring =
        RuntimeWiring.newRuntimeWiring()
            .type(
                "Query",
                q ->
                    q.dataFetcher(
                            "game",
                            env -> {
                              var game = board.find(env.getArgument("id"));
                              return game.isPresent() ? game.get() : error(env, "GAME_NOT_FOUND");
                            })
                        .dataFetcher("games", env -> board.all()))
            .type(
                "Mutation",
                m ->
                    m.dataFetcher(
                        "setScore",
                        env -> {
                          try {
                            return board
                                .update(
                                    env.getArgument("id"),
                                    env.getArgument("score"),
                                    env.getArgument("key"))
                                .game();
                          } catch (Scoreboard.MissingGame e) {
                            return error(env, "GAME_NOT_FOUND");
                          } catch (Scoreboard.Conflict e) {
                            return error(env, "COMMAND_CONFLICT");
                          } catch (IllegalArgumentException e) {
                            return error(env, "INVALID_SCORE");
                          }
                        }))
            .type("Subscription", s -> s.dataFetcher("scoreChanged", env -> board.changes()))
            .build();
    var registry = new SchemaParser().parse(schema());
    return GraphQL.newGraphQL(new SchemaGenerator().makeExecutableSchema(registry, wiring)).build();
  }

  private static DataFetcherResult<Game> error(DataFetchingEnvironment env, String code) {
    return DataFetcherResult.<Game>newResult()
        .error(
            GraphqlErrorBuilder.newError(env)
                .message(code)
                .extensions(Map.of("code", code))
                .build())
        .build();
  }
}
