package sports;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/** Loopback fixture. Simulated client credentials and tokens are unique to this server. */
public final class ScoreHttp implements AutoCloseable {
  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpServer server;
  private final Scoreboard board;
  private final String credential = UUID.randomUUID().toString();
  private final Map<String, String> tokens = new ConcurrentHashMap<>();
  private final java.util.concurrent.ExecutorService workers =
      Executors.newVirtualThreadPerTaskExecutor();

  public ScoreHttp(Scoreboard board) throws IOException {
    this.board = board;
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setExecutor(workers);
    server.createContext("/", this::handle);
    server.start();
  }

  public int port() {
    return server.getAddress().getPort();
  }

  public String url() {
    return "http://127.0.0.1:" + port();
  }

  public String credential() {
    return credential;
  }

  public void expireTokens() {
    tokens.clear();
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      try {
        dispatch(exchange);
      } catch (Scoreboard.MissingGame ex) {
        error(exchange, 404, "game_not_found");
      } catch (Scoreboard.Conflict ex) {
        error(exchange, 409, "idempotency_conflict");
      } catch (IllegalArgumentException | JsonProcessingException ex) {
        error(exchange, 400, "invalid_request");
      } catch (RuntimeException ex) {
        error(exchange, 503, "service_unavailable");
      }
    }
  }

  private void dispatch(HttpExchange x) throws IOException {
    String path = x.getRequestURI().getPath();
    String method = x.getRequestMethod();
    if (path.equals("/oauth/token") && method.equals("POST")) {
      issueToken(x);
    } else if (path.matches("/games/[^/]+") && method.equals("GET")) {
      send(x, 200, board.find(path.substring(7)).orElseThrow(Scoreboard.MissingGame::new));
    } else if (path.equals("/games") && method.equals("GET")) {
      if (!authorize(x, "read")) return;
      var query = fields(x.getRequestURI().getRawQuery());
      int size = Integer.parseInt(query.getOrDefault("limit", "2"));
      int offset = Integer.parseInt(query.getOrDefault("cursor", "0"));
      var games = board.all();
      if (size < 1 || size > 5 || offset < 0 || offset >= games.size()) {
        error(x, 400, "invalid_page");
        return;
      }
      int end = Math.min(offset + size, games.size());
      Map<String, Object> page = new LinkedHashMap<>();
      page.put("items", games.subList(offset, end));
      page.put("nextCursor", end < games.size() ? String.valueOf(end) : null);
      send(x, 200, page);
    } else if (path.matches("/games/[^/]+/score") && method.equals("POST")) {
      if (!authorize(x, "write")) return;
      String type = x.getRequestHeaders().getFirst("Content-Type");
      if (type == null || !type.split(";")[0].trim().equalsIgnoreCase("application/json")) {
        error(x, 415, "json_required");
        return;
      }
      var payload = mapper.readTree(x.getRequestBody());
      if (!payload.isObject() || payload.size() != 1 || !payload.path("score").isInt()) {
        error(x, 400, "invalid_request");
        return;
      }
      var result =
          board.update(
              path.split("/")[2],
              payload.get("score").intValue(),
              x.getRequestHeaders().getFirst("Idempotency-Key"));
      x.getResponseHeaders().set("Idempotent-Replay", String.valueOf(result.replayed()));
      send(x, 200, result.game());
    } else {
      error(x, 404, "unknown_route");
    }
  }

  private static Map<String, String> fields(String raw) {
    var out = new LinkedHashMap<String, String>();
    if (raw == null || raw.isEmpty()) return out;
    for (String pair : raw.split("&")) {
      String[] parts = pair.split("=", 2);
      if (parts.length != 2 || out.putIfAbsent(parts[0], parts[1]) != null) {
        throw new IllegalArgumentException("Malformed parameters");
      }
    }
    return out;
  }

  private void issueToken(HttpExchange x) throws IOException {
    var form =
        fields(
            new String(x.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
    if (!"client_credentials".equals(form.get("grant_type"))) {
      error(x, 400, "unsupported_grant_type");
      return;
    }
    if (!"score-client".equals(form.get("client_id"))
        || !credential.equals(form.get("client_secret"))) {
      error(x, 401, "invalid_client");
      return;
    }
    String scope = form.getOrDefault("scope", "read");
    if (!scope.equals("read") && !scope.equals("write")) {
      error(x, 400, "invalid_scope");
      return;
    }
    String token = UUID.randomUUID().toString();
    tokens.put("Bearer " + token, scope);
    x.getResponseHeaders().set("Cache-Control", "no-store");
    send(x, 200, Map.of("access_token", token, "token_type", "Bearer", "scope", scope));
  }

  private boolean authorize(HttpExchange x, String expected) throws IOException {
    String auth = x.getRequestHeaders().getFirst("Authorization");
    String scope = auth == null ? null : tokens.get(auth);
    if (scope == null) {
      x.getResponseHeaders().set("WWW-Authenticate", "Bearer");
      error(x, 401, "invalid_token");
      return false;
    }
    if (!scope.equals(expected)) {
      error(x, 403, "insufficient_scope");
      return false;
    }
    return true;
  }

  private void error(HttpExchange x, int code, String message) throws IOException {
    send(x, code, Map.of("error", message));
  }

  private void send(HttpExchange x, int status, Object body) throws IOException {
    byte[] bytes = mapper.writeValueAsBytes(body);
    x.getResponseHeaders().set("Content-Type", "application/json");
    x.sendResponseHeaders(status, bytes.length);
    x.getResponseBody().write(bytes);
  }

  @Override
  public void close() {
    server.stop(0);
    workers.close();
    board.close();
  }
}
