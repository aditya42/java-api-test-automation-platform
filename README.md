# Enterprise API Test Automation Platform

[![API quality gates](https://github.com/aditya42/java-api-test-automation-platform/actions/workflows/ci.yml/badge.svg)](https://github.com/aditya42/java-api-test-automation-platform/actions/workflows/ci.yml)

**Can a sports client safely retry a score update when its network response is lost?** This Java 21 project tests the answer at the HTTP boundary, over gRPC, in a GraphQL subscription, through an event sink and in a PostgreSQL projection. It uses a synthetic sports service on loopback and disposable test infrastructure.

## Verified example

[GitHub Actions run 14](https://github.com/aditya42/java-api-test-automation-platform/actions/runs/49783417058) executed all 59 Java tests with zero failures, errors or skips. Its [saved qualification record](docs/verified-run-14.json) lists each class and the exact revision. The same run passed all 12 checks of the gate itself. Open the workflow badge above for the latest status.

In a separate negative control, changing the HTTP provider's game status from `LIVE` to `FINAL` left the Pact consumer green and failed the provider at `$.status`. Running the full gate on core-only evidence also returned `NO_GO` and named both missing Docker tests.

## Run the local suite

Use JDK 21, Maven 3.9 and Python 3.11 or newer. Maven downloads dependencies on first use. No account, access token or database is required.

```sh
git clone https://github.com/aditya42/java-api-test-automation-platform.git
cd java-api-test-automation-platform
mvn -B clean verify
python3 -m unittest discover -s tools -v
python3 tools/qualification.py
```


A complete local run produces **CORE_PASS** with 63 Java tests. The Python command separately runs 12 tests of the decision logic. The local suite has no release authority.


To see the history and failure report, install Node.js 22 with npm or Allure CLI 2.34.1. The script uses a local Allure CLI when available and otherwise runs the pinned package with npx.

```sh
bash tools/report.sh
open target/standalone/index.html
```

On systems without the macOS `open` command, open the HTML file in a browser. Run a second clean build and generate the report again to populate the trend. The cache lives outside Maven's `target` directory.

## Run the gRPC tests

```sh
mvn -B clean test-compile failsafe:integration-test failsafe:verify -Dit.test=GrpcScoreIT
```

Maven generates Java messages and stubs from [scores.proto](src/test/proto/scores.proto).
[GrpcScoreIT](src/test/java/sports/GrpcScoreIT.java) starts a synthetic Netty server on an ephemeral loopback port and uses plaintext HTTP/2. The fixture has its own score history, independent of the REST service. The tests check that the last streamed revision matches the unary snapshot, distinguish a failed stream from normal completion, and reuse the channel after a deadline expires. A focused run produces partial evidence. Run the complete suite for qualification.

## Run the full rehearsal

Start a Docker-compatible daemon with access to the PostgreSQL, Kafka and Pact Broker images. Testcontainers creates the stores and broker and removes them after the run.

```sh
mvn -B -Pfull clean verify
bash tools/report.sh --full
python3 tools/qualification.py --full
```

The full gate requires 65 distinct Java tests from eleven classes. **GO** is a decision about the synthetic reference suite. It does not deploy an application. **NO_GO** identifies missing methods, duplicate results, wrong engines, failures, skips or inconsistent evidence.

## Test inventory

| Test class | Tests | What is exercised |
| --- | ---: | --- |
| ApiTest | 8 | REST Assured, OpenAPI, JSON Schema, GraphQL to WireMock, negative responses and Awaitility |
| RestWorkflowTest | 11 | OAuth client credentials fixture, token renewal, permissions, pagination, replay, concurrent commands and invalid input |
| GraphWorkflowTest | 6 | Mutation to REST consistency, subscription order and deduplication, partial errors, schema compatibility and a breaking change control |
| GrpcWorkflowTest | 5 | Unary score updates, idempotency, status codes, optional field presence and ordered server streaming |
| InteractionTest | 3 | Mockito argument capture, side-effect prevention and retry after delivery failure |
| ResilienceTest | 4 | WireMock scenarios, HTTP deadlines, bounded retries and a Resilience4j circuit breaker |
| PatternTest | 23 | Isolated teaching examples of software design patterns |
| ContractTest | 1 | Pact V4 consumer interaction |
| GrpcScoreIT | 6 | Unary and server-streaming RPCs, status codes, deadlines and channel reuse |
| ProviderIT | 1 | Independent HTTP verification of the consumer pact |
| EventLabIT | 1 | Full profile. REST to Kafka, idempotent PostgreSQL write and REST read-back |
| PublishedPactLabIT | 1 | Full profile. Publish and verify the contract through an isolated Pact Broker |

The 23 pattern examples are counted separately from the 42 service, contract and integration tests in the full run. The [expected method inventory](tools/required-tests.json) is checked in. Review it alongside test changes.

## Architecture

```mermaid
flowchart TD
  A["Maven clean verify"] --> B["Surefire · TestNG"]
  A --> C["Failsafe · JUnit 5"]
  B --> D["REST, GraphQL and resilience"]
  B --> E["Mockito and pattern tests"]
  C --> F["Pact consumer and provider"]
  C --> G["Full profile · Kafka and PostgreSQL"]
  F --> H["Full profile · Pact Broker"]
  D --> I["Per-test XML and Allure results"]
  E --> I
  F --> I
  G --> I
  H --> I
  I --> J["Qualification and failure history"]
```

Surefire explicitly selects the TestNG provider. Failsafe explicitly selects JUnit Platform, runs the consumer before the two provider checks and fails the build at verify if integration checks fail. Use `clean verify` to clear stale evidence. A bare `mvn test` runs only the TestNG phase.

## Review the CI result

Open [GitHub Actions](https://github.com/aditya42/java-api-test-automation-platform/actions/workflows/ci.yml) and download **quality-evidence** from a run. Review `qualification.json` first. Open `standalone/index.html` for per-test timing and history. The artifact also includes XML, raw Allure results, a generated Pact V4 document and `failure-analytics.json`.

The gate reads individual test cases from Surefire and Failsafe even when TestNG groups them under one suite. It compares their identities with the expected list and passing Allure results. Skips, hidden retries and failed prerequisites block qualification. Mixed outcomes over the most recent 20 observations are leads for investigation. Changes to code, dependencies or fixtures can also cause mixed outcomes.

See [the engineering walkthrough](docs/engineering.md) for example failures, operational limits and extension points.
