package sports;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.testng.Assert.*;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import org.testng.annotations.*;

public class ResilienceTest {
  WireMockServer upstream;

  @BeforeMethod
  public void start() {
    upstream = new WireMockServer(0);
    upstream.start();
  }

  @AfterMethod(alwaysRun = true)
  public void stop() {
    if (upstream != null) upstream.stop();
  }

  private FeedClient client(Duration timeout) {
    return new FeedClient(
        URI.create(upstream.baseUrl() + "/feed"), timeout, Duration.ofSeconds(10));
  }

  @Test
  public void retryTransientThenRecover() {
    upstream.stubFor(
        get("/feed")
            .inScenario("feed")
            .whenScenarioStateIs("Started")
            .willReturn(status(503))
            .willSetStateTo("ready"));
    upstream.stubFor(
        get("/feed").inScenario("feed").whenScenarioStateIs("ready").willReturn(ok("ok")));
    try (var client = client(Duration.ofSeconds(2))) {
      assertEquals(client.read(), "ok");
      upstream.verify(2, getRequestedFor(urlEqualTo("/feed")));
    }
  }

  @Test
  public void neverRetryClientErrors() {
    upstream.stubFor(get("/feed").willReturn(status(404)));
    try (var client = client(Duration.ofSeconds(2))) {
      for (int i = 0; i < 2; i++)
        assertEquals(expectThrows(FeedClient.FeedFailure.class, client::read).status, 404);
      assertEquals(client.state(), State.CLOSED);
      upstream.verify(2, getRequestedFor(urlEqualTo("/feed")));
    }
  }

  @Test
  public void timeoutHasBoundedRetries() {
    upstream.stubFor(get("/feed").willReturn(ok("late").withFixedDelay(1100)));
    try (var client = client(Duration.ofMillis(180))) {
      var failure = expectThrows(FeedClient.FeedFailure.class, client::read);
      assertTrue(failure.getCause() instanceof HttpTimeoutException);
      assertEquals(client.exhaustedReads(), 1L);
      upstream.verify(3, getRequestedFor(urlEqualTo("/feed")));
    }
  }

  @Test
  public void circuitOpensAndRejectsWithoutNetworkCall() {
    upstream.stubFor(get("/feed").willReturn(status(503)));
    try (var client = client(Duration.ofSeconds(2))) {
      for (int i = 0; i < 2; i++) expectThrows(FeedClient.FeedFailure.class, client::read);
      assertEquals(client.state(), State.OPEN);
      expectThrows(CallNotPermittedException.class, client::read);
      upstream.verify(6, getRequestedFor(urlEqualTo("/feed")));
    }
  }
}
