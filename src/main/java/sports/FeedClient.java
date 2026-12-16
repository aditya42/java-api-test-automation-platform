package sports;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Retries only transient failures of the read-only feed. Each logical read counts once. */
public final class FeedClient implements AutoCloseable {
  public static final class FeedFailure extends RuntimeException {
    public final int status;

    FeedFailure(int status, Throwable cause) {
      super(status == 0 ? "Feed transport error" : "Feed returned " + status, cause);
      this.status = status;
    }
  }

  private final HttpClient transport;
  private final HttpRequest request;
  private final Retry retry;
  private final CircuitBreaker breaker;

  public FeedClient(URI feed, Duration timeout, Duration cooldown) {
    transport = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    request = HttpRequest.newBuilder(feed).timeout(timeout).GET().build();
    retry =
        Retry.of(
            "feed",
            RetryConfig.custom()
                .maxAttempts(3)
                .waitDuration(Duration.ofMillis(15))
                .retryOnException(FeedClient::temporary)
                .build());
    breaker =
        CircuitBreaker.of(
            "feed",
            CircuitBreakerConfig.custom()
                .slidingWindowSize(2)
                .minimumNumberOfCalls(2)
                .failureRateThreshold(100)
                .waitDurationInOpenState(cooldown)
                .permittedNumberOfCallsInHalfOpenState(1)
                .ignoreException(t -> !temporary(t))
                .build());
  }

  private static boolean temporary(Throwable t) {
    return t instanceof FeedFailure f
        && (f.status == 0 || f.status == 502 || f.status == 503 || f.status == 504);
  }

  private String once() {
    try {
      var response = transport.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) throw new FeedFailure(response.statusCode(), null);
      return response.body();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted", ex);
    } catch (IOException ex) {
      throw new FeedFailure(0, ex);
    }
  }

  public String read() {
    return breaker.executeSupplier(() -> retry.executeSupplier(this::once));
  }

  public CircuitBreaker.State state() {
    return breaker.getState();
  }

  public long exhaustedReads() {
    return retry.getMetrics().getNumberOfFailedCallsWithRetryAttempt();
  }

  @Override
  public void close() {
    transport.close();
  }
}
