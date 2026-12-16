package sports;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.SubmissionPublisher;
import org.reactivestreams.FlowAdapters;
import org.reactivestreams.Publisher;

/** A small synthetic provider with one ordered event for each accepted score update. */
public final class Scoreboard implements AutoCloseable {
  public record Game(String id, int score, String status) {}

  public record ScoreChanged(String key, String gameId, int before, int after) {}

  public record Update(Game game, boolean replayed) {}

  public interface EventSink {
    void accept(ScoreChanged change);
  }

  public static final class Conflict extends RuntimeException {}

  public static final class MissingGame extends RuntimeException {}

  private final Map<String, Game> games = new LinkedHashMap<>();
  private final Map<String, Game> receipts = new LinkedHashMap<>();
  private final SubmissionPublisher<Game> updates = new SubmissionPublisher<>();
  private final EventSink sink;

  public Scoreboard() {
    this(event -> {});
  }

  public Scoreboard(EventSink sink) {
    this.sink = sink;
    for (int i = 1; i <= 5; i++) {
      Game game = new Game("g" + i, 41 + i, "LIVE");
      games.put(game.id(), game);
    }
  }

  public synchronized Optional<Game> find(String id) {
    return Optional.ofNullable(games.get(id));
  }

  public synchronized List<Game> all() {
    return List.copyOf(games.values());
  }

  public synchronized Update update(String id, int score, String key) {
    if (key == null || key.isBlank() || key.length() > 80 || score < 0 || score > 999) {
      throw new IllegalArgumentException("Invalid score or command key");
    }
    Game receipt = receipts.get(key);
    if (receipt != null) {
      if (!receipt.id().equals(id) || receipt.score() != score) throw new Conflict();
      return new Update(receipt, true);
    }
    Game old = find(id).orElseThrow(MissingGame::new);
    Game next = new Game(id, score, old.status());
    sink.accept(new ScoreChanged(key, id, old.score(), score));
    games.put(id, next);
    receipts.put(key, next);
    updates.submit(next);
    return new Update(next, false);
  }

  public Publisher<Game> changes() {
    return FlowAdapters.toPublisher(updates);
  }

  @Override
  public void close() {
    updates.close();
  }
}
