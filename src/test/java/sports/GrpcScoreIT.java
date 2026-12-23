package sports;

import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sports.grpc.GameRequest;
import sports.grpc.Score;
import sports.grpc.ScoresGrpc;

import static org.junit.jupiter.api.Assertions.*;

class GrpcScoreIT {
    private static Server server;
    private static ManagedChannel channel;

    @BeforeAll
    static void start() throws Exception {
        server = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", 0))
                .addService(new ScoreFixture()).build().start();
        channel = NettyChannelBuilder.forAddress("127.0.0.1", server.getPort())
                .usePlaintext().build();
    }

    @AfterAll
    static void stop() throws InterruptedException {
        if (channel != null) channel.shutdownNow();
        if (server != null) server.shutdownNow();
        if (channel != null) assertTrue(channel.awaitTermination(5, TimeUnit.SECONDS));
        if (server != null) assertTrue(server.awaitTermination(5, TimeUnit.SECONDS));
    }

    private ScoresGrpc.ScoresBlockingStub client() {
        return ScoresGrpc.newBlockingStub(channel).withDeadlineAfter(5, TimeUnit.SECONDS);
    }

    private GameRequest game(String id) {
        return GameRequest.newBuilder().setGameId(id).build();
    }

    @Test
    void returnsLatestScore() {
        Score score = client().getScore(game("g1"));
        assertEquals("g1", score.getGameId());
        assertEquals(2, score.getHome());
        assertEquals(1, score.getAway());
        assertEquals(12, score.getRevision());
    }

    @Test
    void rejectsBlankGameId() {
        var error = assertThrows(StatusRuntimeException.class, () -> client().getScore(game(" ")));
        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
    }

    @Test
    void reportsMissingGame() {
        var error = assertThrows(StatusRuntimeException.class, () -> client().getScore(game("absent")));
        assertEquals(Status.Code.NOT_FOUND, error.getStatus().getCode());
    }

    @Test
    void streamsInOrderAndCompletes() {
        var updates = client().watchScores(game("g1"));
        Score first = updates.next();
        assertEquals("g1", first.getGameId());
        assertEquals(11, first.getRevision());
        assertEquals(1, first.getHome());
        assertEquals(1, first.getAway());
        Score last = updates.next();
        assertEquals(12, last.getRevision());
        assertEquals(client().getScore(game("g1")), last);
        assertFalse(updates.hasNext());
    }

    @Test
    void propagatesStreamFailureAfterFirstUpdate() {
        var updates = client().watchScores(game("interrupted"));
        assertEquals(11, updates.next().getRevision());
        var error = assertThrows(StatusRuntimeException.class, updates::hasNext);
        assertEquals(Status.Code.UNAVAILABLE, error.getStatus().getCode());
    }

    @Test
    void boundsStalledCallAndReusesChannel() {
        var bounded = client().withDeadlineAfter(300, TimeUnit.MILLISECONDS);
        var error = assertThrows(StatusRuntimeException.class, () -> bounded.getScore(game("stalled")));
        assertEquals(Status.Code.DEADLINE_EXCEEDED, error.getStatus().getCode());
        assertEquals(12, client().getScore(game("g1")).getRevision());
    }

    private static final class ScoreFixture extends ScoresGrpc.ScoresImplBase {
        private static final List<Score> HISTORY = List.of(
                Score.newBuilder().setGameId("g1").setHome(1).setAway(1).setRevision(11).build(),
                Score.newBuilder().setGameId("g1").setHome(2).setAway(1).setRevision(12).build());

        @Override
        public void getScore(GameRequest request, StreamObserver<Score> response) {
            String id = request.getGameId();
            if (id.isBlank()) {
                response.onError(Status.INVALID_ARGUMENT.asRuntimeException());
            } else if (id.equals("stalled")) {
                // Leave this RPC open until the client deadline cancels it.
                return;
            } else if (!id.equals("g1")) {
                response.onError(Status.NOT_FOUND.asRuntimeException());
            } else {
                response.onNext(HISTORY.getLast());
                response.onCompleted();
            }
        }

        @Override
        public void watchScores(GameRequest request, StreamObserver<Score> response) {
            switch (request.getGameId()) {
                case "g1" -> {
                    HISTORY.forEach(response::onNext);
                    response.onCompleted();
                }
                case "interrupted" -> {
                    response.onNext(HISTORY.getFirst().toBuilder().setGameId("interrupted").build());
                    response.onError(Status.UNAVAILABLE.asRuntimeException());
                }
                default -> response.onError(Status.NOT_FOUND.asRuntimeException());
            }
        }
    }
}
