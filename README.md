# Java API Test Automation Platform

Java 21, Maven, TestNG, REST Assured, GraphQL Java, WireMock, Awaitility and Allure. Synthetic sports domain; no Apple APIs.

Run `mvn verify`, `python3 tools/qualification.py`, and `python3 tools/failure_analytics.py`. CI uploads raw Allure results, XML reports and quality evidence. GraphQL executes in-process and calls a virtual REST provider. OpenAPI parsing and JSON schema checks are separate. PatternTest contains 23 independent reference examples, not all integrated into the API client. ContractTest exercises a Pact consumer mock; independent provider verification remains required. Historical mixed outcomes are candidates for investigation, not confirmed flakes. CI must pass before claiming verified execution.
