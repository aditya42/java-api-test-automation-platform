# Engineering walkthrough

## Trace an update

1. Start with [RestWorkflowTest](../src/test/java/sports/RestWorkflowTest.java). Two simultaneous requests send the same command key to a dynamically allocated loopback endpoint. One is accepted, the other returns a stored result, and the event sink observes one delivery.
2. [Scoreboard](../src/main/java/sports/Scoreboard.java) checks the key and payload before calling the event sink. A new payload on the same key returns a conflict. A failed delivery leaves the in-memory state and receipt unchanged. A later replay of a prior success returns the original response without rolling back the current score.
3. [GraphWorkflowTest](../src/test/java/sports/GraphWorkflowTest.java) checks that a mutation is visible through REST, requests two subscription events and verifies order despite an intervening replay. A missing game under one alias must preserve the other alias. The compatibility test compares the current SDL with the committed baseline. A negative control removes the score field to exercise the detector.
4. [EventLabIT](../src/test/java/sports/EventLabIT.java) delivers a real Kafka record and applies it twice to a PostgreSQL table keyed by event ID. The second insert must affect zero rows. A final REST query and SQL read must agree. Awaitility polls on the Kafka consumer's owning thread with a deadline.

## Contract flow

[ContractTest](../src/test/java/sports/ContractTest.java) produces `target/pacts/score-client-score-provider.json`. [ProviderIT](../src/test/java/sports/ProviderIT.java) starts the independent JDK HTTP fixture and replays the pact through the JUnit 5 verifier. The full profile also starts a PostgreSQL-backed Pact Broker. [PublishedPactLabIT](../src/test/java/sports/PublishedPactLabIT.java) uploads that run's contract with the revision as the version and asks the verifier to retrieve it from the Broker and publish its result. The Broker is ephemeral. Durable cross-team history and external deployment approval are outside this rehearsal.

## Failure controls

| Reproduction | Expected evidence |
| --- | --- |
| Run `python3 tools/qualification.py --full` after the local suite | NO_GO with both missing lab methods |
| Run `python3 -m unittest discover -s tools -v` | Negative controls cover Pact-only discovery, method substitution, malformed XML, missing Allure data, missing pacts and failed prerequisites |
| Inspect `timeoutHasBoundedRetries` | A delayed WireMock response triggers a bounded transport failure with three attempts |
| Inspect `circuitOpensAndRejectsWithoutNetworkCall` | Two failed logical reads cause six upstream attempts. A third read is rejected locally |
| Inspect `captureScoreTransitionOnce` | The captured event contains the game, key, previous score and updated score |

The analytics script stores sanitized classifications and method identifiers. The raw Maven and Allure evidence may include stack traces. Keep fixture data synthetic. GitHub Actions uploads the report artifact for 14 days and uses a separate cache for trends. Cache eviction can reset history. Each clean local build has a separate observation ID, so refreshing analytics for unchanged evidence does not create a second observation.

## Scope and limits

- The OAuth flow simulates the client credentials exchange. Tokens and grants live in an isolated server process. Expiry is triggered deterministically by the tests. This is not an identity provider conformance suite.
- The API client builds a fresh REST Assured request per call. It reacquires a read token once on a 401. The feed retries only read-side transport failures and 502, 503 or 504. The circuit counts exhausted logical reads.
- The fixture keeps command receipts in memory. A real multi-replica service would need durable coordination between its business writes and event delivery. The Kafka test demonstrates duplicate-safe projection within its test database.
- GraphQL subscriptions use a reactive stream inside the JVM. WebSocket transport is outside the suite. HTTP response validation uses JSON Schema, while OpenAPI checks cover declarations and selected operation requirements.
- For additional coverage, add TestNG cases in a class ending in `Test` or JUnit 5 cases in a class ending in `IT`. Use the `LabIT` suffix for Docker-only checks. Add every expected method once to the appropriate section of `tools/required-tests.json`. The current manifest assumes one invocation per method. Extend the identity format before adding parameterized cases.
