package sports;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/** Real Kafka delivery and a transactional PostgreSQL projection on disposable infrastructure. */
class EventLabIT {
  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void scoreEventReconcilesWithDatabase() throws Exception {
    try (var db = new PostgreSQLContainer<>("postgres:16-alpine");
        var broker = new KafkaContainer("apache/kafka-native:3.8.0")) {
      db.start();
      broker.start();
      var producerOptions = new Properties();
      producerOptions.put("bootstrap.servers", broker.getBootstrapServers());
      producerOptions.put("acks", "all");
      producerOptions.put("max.block.ms", "20000");
      var consumerOptions = new Properties();
      consumerOptions.put("bootstrap.servers", broker.getBootstrapServers());
      consumerOptions.put("group.id", "qa-" + UUID.randomUUID());
      consumerOptions.put("enable.auto.commit", "false");
      consumerOptions.put("auto.offset.reset", "earliest");
      try (var sql =
              DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
          var producer =
              new KafkaProducer<>(producerOptions, new StringSerializer(), new StringSerializer());
          var consumer =
              new KafkaConsumer<>(
                  consumerOptions, new StringDeserializer(), new StringDeserializer())) {
        try (var st = sql.createStatement()) {
          st.execute(
              "create table score_events (event_id text primary key, game text not null, score int"
                  + " not null)");
        }
        String topic = "score-changed";
        consumer.subscribe(List.of(topic));
        var board =
            new Scoreboard(
                event -> {
                  try {
                    producer
                        .send(
                            new ProducerRecord<>(
                                topic, event.gameId(), JSON.writeValueAsString(event)))
                        .get(25, TimeUnit.SECONDS);
                  } catch (Exception e) {
                    throw new IllegalStateException("Event delivery failed", e);
                  }
                });
        try (var server = new ScoreHttp(board)) {
          var client = new SportsClient(server);
          String token = client.token("write");
          client.update(token, "g1", "event-1", 67).then().statusCode(200);
          var received = new java.util.ArrayList<Scoreboard.ScoreChanged>();
          await()
              .pollInSameThread()
              .atMost(Duration.ofSeconds(35))
              .until(
                  () -> {
                    for (var record : consumer.poll(Duration.ofMillis(350))) {
                      assertEquals("g1", record.key());
                      received.add(JSON.readValue(record.value(), Scoreboard.ScoreChanged.class));
                    }
                    return !received.isEmpty();
                  });
          var expected = new Scoreboard.ScoreChanged("event-1", "g1", 42, 67);
          assertEquals(List.of(expected), received);
          assertEquals(1, project(sql, received.getFirst()));
          assertEquals(
              0, project(sql, received.getFirst()), "Replaying a delivery must not double-write");
          consumer.commitSync();
          int current =
              client
                  .request()
                  .get("/games/g1")
                  .then()
                  .statusCode(200)
                  .extract()
                  .jsonPath()
                  .getInt("score");
          try (var statement = sql.createStatement();
              var rows = statement.executeQuery("select game,score from score_events")) {
            assertTrue(rows.next());
            assertEquals("g1", rows.getString("game"));
            assertEquals(current, rows.getInt("score"));
            assertFalse(rows.next());
          }
        }
      }
    }
  }

  private static int project(Connection sql, Scoreboard.ScoreChanged change) throws SQLException {
    try (var statement =
        sql.prepareStatement(
            "insert into score_events values (?, ?, ?) on conflict (event_id) do nothing")) {
      statement.setString(1, change.key());
      statement.setString(2, change.gameId());
      statement.setInt(3, change.after());
      return statement.executeUpdate();
    }
  }
}
