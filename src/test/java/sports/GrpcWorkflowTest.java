package sports;

import static org.testng.Assert.*;

import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import sports.grpc.workflow.ScoreApi.*;
import sports.grpc.workflow.ScoresGrpc;

public class GrpcWorkflowTest {
  private Scoreboard board;
  private List<Scoreboard.ScoreChanged> events;
  private Server server;
  private ManagedChannel channel;

  @BeforeMethod
  public void start() throws Exception {
    events = new CopyOnWriteArrayList<>();
    board = new Scoreboard(events::add);
    server = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", 0))
        .addService(new ScoreGrpcService(board)).build().start();
    channel = NettyChannelBuilder.forAddress("127.0.0.1", server.getPort())
        .usePlaintext().build();
  }

  @AfterMethod(alwaysRun = true)
  public void stop() throws InterruptedException {
    if (channel != null) channel.shutdownNow();
    if (server != null) server.shutdownNow();
    if (board != null) board.close();
    if (channel != null) channel.awaitTermination(5, TimeUnit.SECONDS);
    if (server != null) server.awaitTermination(5, TimeUnit.SECONDS);
  }

  private ScoresGrpc.ScoresBlockingStub client() {
    return ScoresGrpc.newBlockingStub(channel).withDeadlineAfter(5, TimeUnit.SECONDS);
  }

  private ScoreCommand command(int score) {
    return ScoreCommand.newBuilder().setGameId("g1").setScore(score).setKey("k1").build();
  }

  private void rejects(ScoreCommand request, Status.Code code) {
    var error = expectThrows(StatusRuntimeException.class, () -> client().updateScore(request));
    assertEquals(error.getStatus().getCode(), code);
  }

  @Test
  public void retryPublishesOnce() {
    var first = client().updateScore(command(55));
    var retry = client().updateScore(command(55));
    assertFalse(first.getReplayed());
    assertTrue(retry.getReplayed());
    assertEquals(first.getGame(), Game.newBuilder().setId("g1").setScore(55).setStatus("LIVE").build());
    assertEquals(retry.getGame(), first.getGame());
    assertEquals(events, List.of(new Scoreboard.ScoreChanged("k1", "g1", 42, 55)));
  }

  @Test
  public void conflictingKeyPreservesScore() {
    client().updateScore(command(55));
    rejects(command(56), Status.Code.ALREADY_EXISTS);
    assertEquals(board.find("g1").orElseThrow().score(), 55);
    assertEquals(events.size(), 1);
  }

  @Test
  public void omittedScoreDiffersFromZero() {
    rejects(command(0).toBuilder().clearScore().build(), Status.Code.INVALID_ARGUMENT);
    rejects(command(-1), Status.Code.INVALID_ARGUMENT);
    assertTrue(events.isEmpty());
    assertEquals(board.find("g1").orElseThrow().score(), 42);
    assertFalse(client().updateScore(command(0)).getReplayed());
    assertEquals(board.find("g1").orElseThrow().score(), 0);
  }

  @Test
  public void missingGameDoesNotConsumeKey() {
    rejects(command(10).toBuilder().setGameId("absent").build(), Status.Code.NOT_FOUND);
    assertTrue(events.isEmpty());
    assertFalse(client().updateScore(command(10)).getReplayed());
  }

  @Test
  public void streamReturnsOrderedSnapshot() {
    client().updateScore(command(71));
    var games = new ArrayList<Game>();
    client().listScores(ListRequest.getDefaultInstance()).forEachRemaining(games::add);
    assertEquals(games.stream().map(Game::getId).toList(), List.of("g1", "g2", "g3", "g4", "g5"));
    assertEquals(games.stream().map(Game::getScore).toList(), List.of(71, 43, 44, 45, 46));
  }
}
