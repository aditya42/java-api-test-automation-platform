package sports;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import sports.grpc.workflow.ScoreApi.*;
import sports.grpc.workflow.ScoresGrpc;

final class ScoreGrpcService extends ScoresGrpc.ScoresImplBase {
  private final Scoreboard board;

  ScoreGrpcService(Scoreboard board) {
    this.board = board;
  }

  private static Game encode(Scoreboard.Game game) {
    return Game.newBuilder()
        .setId(game.id()).setScore(game.score()).setStatus(game.status()).build();
  }

  @Override
  public void updateScore(ScoreCommand command, StreamObserver<Receipt> out) {
    if (!command.hasScore() || command.getGameId().isBlank()) {
      out.onError(Status.INVALID_ARGUMENT.asRuntimeException());
      return;
    }
    Scoreboard.Update update;
    try {
      update = board.update(command.getGameId(), command.getScore(), command.getKey());
    } catch (IllegalArgumentException e) {
      out.onError(Status.INVALID_ARGUMENT.asRuntimeException());
      return;
    } catch (Scoreboard.MissingGame e) {
      out.onError(Status.NOT_FOUND.asRuntimeException());
      return;
    } catch (Scoreboard.Conflict e) {
      out.onError(Status.ALREADY_EXISTS.asRuntimeException());
      return;
    }
    out.onNext(Receipt.newBuilder()
        .setGame(encode(update.game())).setReplayed(update.replayed()).build());
    out.onCompleted();
  }

  @Override
  public void listScores(ListRequest request, StreamObserver<Game> out) {
    board.all().forEach(game -> out.onNext(encode(game)));
    out.onCompleted();
  }
}
