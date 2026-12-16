package sports;

import static org.testng.Assert.*;

import java.util.*;
import java.util.function.*;
import org.testng.annotations.Test;

public class PatternTest {
  interface Client {
    int get();
  }

  abstract static class Creator {
    abstract Client create();

    int execute() {
      return create().get();
    }
  }

  @Test
  public void factoryMethod() {
    assertEquals(
        new Creator() {
          Client create() {
            return () -> 42;
          }
        }.execute(),
        42);
  }

  interface Family {
    Client rest();

    Client graph();
  }

  @Test
  public void abstractFactory() {
    Family f =
        new Family() {
          public Client rest() {
            return () -> 42;
          }

          public Client graph() {
            return () -> 42;
          }
        };
    assertEquals(f.rest().get(), f.graph().get());
  }

  record Game(String id, int score) {}

  static class Builder {
    String id = "g1";
    int score;

    Builder score(int n) {
      score = n;
      return this;
    }

    Game build() {
      return new Game(id, score);
    }
  }

  @Test
  public void builder() {
    assertEquals(new Builder().score(42).build().score(), 42);
  }

  enum Config {
    INSTANCE
  }

  @Test
  public void singleton() {
    assertSame(Config.INSTANCE, Config.valueOf("INSTANCE"));
  }

  @Test
  public void prototype() {
    Game original = new Game("g1", 0);
    Game copy = new Game(original.id(), 42);
    assertEquals(original.score(), 0);
    assertEquals(copy.id(), original.id());
  }

  record Adapter(String raw) implements Client {
    public int get() {
      return Integer.parseInt(raw);
    }
  }

  @Test
  public void adapter() {
    assertEquals(new Adapter("42").get(), 42);
  }

  record Workflow(Client transport) {
    int execute() {
      return transport.get();
    }
  }

  @Test
  public void bridge() {
    assertEquals(new Workflow(() -> 42).execute(), 42);
  }

  record Composite(List<IntPredicate> rules) implements IntPredicate {
    public boolean test(int n) {
      return rules.stream().allMatch(r -> r.test(n));
    }
  }

  @Test
  public void composite() {
    assertTrue(new Composite(List.of(n -> n >= 0, n -> n < 100)).test(42));
  }

  record Decorator(Client inner, List<Integer> log) implements Client {
    public int get() {
      int n = inner.get();
      log.add(n);
      return n;
    }
  }

  @Test
  public void decorator() {
    var log = new ArrayList<Integer>();
    assertEquals(new Decorator(() -> 42, log).get(), 42);
    assertEquals(log, List.of(42));
  }

  record Facade(Client rest, Client graph) {
    boolean consistent() {
      return rest.get() == graph.get();
    }
  }

  @Test
  public void facade() {
    assertTrue(new Facade(() -> 42, () -> 42).consistent());
  }

  static class Rules {
    Map<String, IntPredicate> pool = new HashMap<>();

    IntPredicate get(String k) {
      return pool.computeIfAbsent(k, x -> n -> n >= 0);
    }
  }

  @Test
  public void flyweight() {
    var r = new Rules();
    assertSame(r.get("score"), r.get("score"));
  }

  record Proxy(Client inner, boolean ready) implements Client {
    public int get() {
      if (!ready) throw new IllegalStateException();
      return inner.get();
    }
  }

  @Test
  public void proxy() {
    expectThrows(IllegalStateException.class, () -> new Proxy(() -> 42, false).get());
  }

  record Handler(IntPredicate match, String label, Handler next) {
    String classify(int n) {
      return match.test(n) ? label : next == null ? "unknown" : next.classify(n);
    }
  }

  @Test
  public void chain() {
    assertEquals(
        new Handler(n -> n >= 500, "infra", new Handler(n -> n >= 400, "client", null))
            .classify(404),
        "client");
  }

  @Test
  public void command() {
    List<Integer> events = new ArrayList<>();
    Runnable command = () -> events.add(42);
    command.run();
    assertEquals(events, List.of(42));
  }

  interface Expression {
    boolean eval(int n);
  }

  record And(Expression a, Expression b) implements Expression {
    public boolean eval(int n) {
      return a.eval(n) && b.eval(n);
    }
  }

  @Test
  public void interpreter() {
    assertTrue(new And(n -> n > 0, n -> n < 100).eval(42));
  }

  @Test
  public void iterator() {
    Iterator<Integer> i = List.of(0, 42).iterator();
    assertEquals(i.next(), Integer.valueOf(0));
    assertEquals(i.next(), Integer.valueOf(42));
    assertFalse(i.hasNext());
  }

  static class Mediator {
    List<Consumer<Integer>> targets = new ArrayList<>();

    void send(int n) {
      targets.forEach(t -> t.accept(n));
    }
  }

  @Test
  public void mediator() {
    var m = new Mediator();
    var a = new ArrayList<Integer>();
    m.targets.add(a::add);
    m.send(42);
    assertEquals(a, List.of(42));
  }

  static class MutableGame {
    int score;

    record Snapshot(int score) {}

    Snapshot save() {
      return new Snapshot(score);
    }

    void restore(Snapshot s) {
      score = s.score();
    }
  }

  @Test
  public void memento() {
    var g = new MutableGame();
    var s = g.save();
    g.score = 42;
    g.restore(s);
    assertEquals(g.score, 0);
  }

  static class Publisher {
    List<IntConsumer> listeners = new ArrayList<>();

    void publish(int n) {
      listeners.forEach(l -> l.accept(n));
    }
  }

  @Test
  public void observer() {
    var p = new Publisher();
    var a = new ArrayList<Integer>();
    p.listeners.add(a::add);
    p.publish(42);
    assertEquals(a, List.of(42));
  }

  enum State {
    SCHEDULED,
    LIVE,
    FINAL;

    State next() {
      return switch (this) {
        case SCHEDULED -> LIVE;
        case LIVE -> FINAL;
        case FINAL -> throw new IllegalStateException();
      };
    }
  }

  @Test
  public void state() {
    assertEquals(State.SCHEDULED.next().next(), State.FINAL);
    expectThrows(IllegalStateException.class, State.FINAL::next);
  }

  @Test
  public void strategy() {
    IntPredicate rule = n -> n >= 0;
    assertTrue(rule.test(42));
    rule = n -> n == 0;
    assertFalse(rule.test(42));
  }

  abstract static class Template {
    final int run() {
      return validate(execute());
    }

    abstract int execute();

    int validate(int n) {
      if (n < 0) throw new IllegalArgumentException();
      return n;
    }
  }

  @Test
  public void template() {
    assertEquals(
        new Template() {
          int execute() {
            return 42;
          }
        }.run(),
        42);
  }

  interface Visitor {
    void visit(Game g);
  }

  record Node(Game game) {
    void accept(Visitor v) {
      v.visit(game);
    }
  }

  @Test
  public void visitor() {
    var a = new ArrayList<Integer>();
    new Node(new Game("g1", 42)).accept(g -> a.add(g.score()));
    assertEquals(a, List.of(42));
  }
}
