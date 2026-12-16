package sports;

import static io.restassured.RestAssured.given;

import io.restassured.builder.RequestSpecBuilder;
import io.restassured.builder.ResponseSpecBuilder;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import io.restassured.specification.ResponseSpecification;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Per-test client. No mutable REST Assured global defaults or credentials in logs. */
final class SportsClient {
  private final ScoreHttp service;
  private String readToken;
  private int grants;

  SportsClient(ScoreHttp service) {
    this.service = service;
  }

  RequestSpecification request() {
    return given()
        .spec(
            new RequestSpecBuilder().setBaseUri(service.url()).setAccept(ContentType.JSON).build());
  }

  static ResponseSpecification json(int code) {
    return new ResponseSpecBuilder()
        .expectStatusCode(code)
        .expectContentType(ContentType.JSON)
        .build();
  }

  Response grant(String credential, String scope) {
    return request()
        .contentType(ContentType.URLENC)
        .formParam("grant_type", "client_credentials")
        .formParam("client_id", "score-client")
        .formParam("client_secret", credential)
        .formParam("scope", scope)
        .post("/oauth/token");
  }

  String token(String scope) {
    grants++;
    return grant(service.credential(), scope)
        .then()
        .spec(json(200))
        .extract()
        .jsonPath()
        .getString("access_token");
  }

  int grants() {
    return grants;
  }

  Response page(String cursor, int size) {
    if (readToken == null) readToken = token("read");
    var response = getPage(cursor, size);
    if (response.statusCode() == 401) {
      readToken = token("read");
      response = getPage(cursor, size);
    }
    return response;
  }

  private Response getPage(String cursor, int size) {
    var req = request().auth().oauth2(readToken).queryParam("limit", size);
    if (cursor != null) req.queryParam("cursor", cursor);
    return req.get("/games");
  }

  List<String> gameIds(int pageSize) {
    var ids = new ArrayList<String>();
    var seen = new HashSet<String>();
    String cursor = null;
    do {
      var json = page(cursor, pageSize).then().spec(json(200)).extract().jsonPath();
      ids.addAll(json.getList("items.id", String.class));
      cursor = json.getString("nextCursor");
      if (cursor != null && (!seen.add(cursor) || seen.size() > 100))
        throw new IllegalStateException("Pagination did not converge");
    } while (cursor != null);
    return ids;
  }

  Response update(String token, String id, String key, int score) {
    var req = request().auth().oauth2(token).contentType(ContentType.JSON);
    if (key != null) req.header("Idempotency-Key", key);
    return req.body(Map.of("score", score)).post("/games/{id}/score", id);
  }
}
