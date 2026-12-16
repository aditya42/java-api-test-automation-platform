package sports;

import static org.mockito.Mockito.*;
import static org.testng.Assert.*;

import org.mockito.ArgumentCaptor;
import org.testng.annotations.Test;

public class InteractionTest {
  @Test
  public void captureScoreTransitionOnce() {
    var sink = mock(Scoreboard.EventSink.class);
    try (var board = new Scoreboard(sink)) {
      board.update("g1", 55, "key-1");
      board.update("g1", 55, "key-1");
      var captured = ArgumentCaptor.forClass(Scoreboard.ScoreChanged.class);
      verify(sink).accept(captured.capture());
      assertEquals(captured.getValue(), new Scoreboard.ScoreChanged("key-1", "g1", 42, 55));
      verifyNoMoreInteractions(sink);
    }
  }

  @Test
  public void rejectBeforeSideEffects() {
    var sink = mock(Scoreboard.EventSink.class);
    try (var board = new Scoreboard(sink)) {
      expectThrows(IllegalArgumentException.class, () -> board.update("g1", -1, "invalid"));
      expectThrows(Scoreboard.MissingGame.class, () -> board.update("absent", 3, "missing"));
      verifyNoInteractions(sink);
    }
  }

  @Test
  public void failedDeliveryDoesNotCommitOrConsumeKey() {
    var sink = mock(Scoreboard.EventSink.class);
    doThrow(new IllegalStateException("fixture unavailable")).doNothing().when(sink).accept(any());
    try (var board = new Scoreboard(sink)) {
      expectThrows(IllegalStateException.class, () -> board.update("g1", 50, "retry"));
      assertEquals(board.find("g1").orElseThrow().score(), 42);
      assertFalse(board.update("g1", 50, "retry").replayed());
      verify(sink, times(2)).accept(new Scoreboard.ScoreChanged("retry", "g1", 42, 50));
    }
  }
}
