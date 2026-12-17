# ADR 0004 - Layered test strategy, litmus + Testcontainers

Status: proposed

## Context

Tests today: unit tests per module, in-process Jetty tests in `fileserv-app`, and the
scenario library `fileserv-test-webdav` (used by `WebDavScenariosTest` and by the standalone CLI).
Missing: protocol conformance, an authorization matrix, security/negative tests,
tests of the container image, and client compatibility checks.

## Decision

- Use a test pyramid with clear layers. See [Testing.md](../Testing.md) for the full plan.
- **Surefire** runs `*Test` (unit and in-process component, < 2 min).
  **Failsafe** runs `*IT` (container-based, profile `-Pit`).
- **litmus** (the reference WebDAV compliance suite) runs against the server
  in a container through **Testcontainers**.
- **The authorization matrix is data-driven** (CSV/YAML under `src/test/resources`)
  and runs at two layers: against the evaluator (unit) and over HTTP (component).
- **`fileserv-test-webdav` scenarios stay the single source of truth** for end-to-end flows.
  The same scenarios run in-process in CI and against the deployed container on the target host.

## Consequences

- CI needs Docker for the `it` profile (GitHub-hosted Ubuntu runners have it).
- A platform matrix (host OS x filesystem) runs the portable `@Tag("platform")` suite, see ADR 0005 and Testing.md section 7b.
- New dependencies, test scope only: `testcontainers`, `jqwik`, `jacoco`, `pitest` (optional).
