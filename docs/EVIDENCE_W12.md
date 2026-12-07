# Week 12 Evidence Checklist

Run these from a **Git Bash** terminal in the project folder. `JAVA_HOME` must point at JDK 25.

## Local evidence

### 1. Green build with the M3 fitness test
- **Run:** `./mvnw clean verify`
- **Must show:** `Tests run: 200, Failures: 0, Errors: 0` and `BUILD SUCCESS`.

### 2. M3 documentation fitness test on its own
- **Run:** `./mvnw test "-Dtest=M3DocumentationAndArchitectureFitnessTest" "-Dsurefire.useFile=false"`
- **Must show:** 5 JUnit tests and 1 ArchUnit rule passing.
- **Optional negative proof:**
  1. Append `Owner: TBD` to `docs/atam-walk.md`.
  2. Run the test again. It fails with `docs/atam-walk.md still contains the placeholder 'TBD'`.
  3. Undo the change with `git checkout docs/atam-walk.md`.

### 3. Documents
- `docs/arc42/index.md`: the section table, then sections 4, 5 and 6 with their Mermaid diagrams, and section 9 with the ADR table. GitHub renders Mermaid in the file view.
- `docs/arc42/risks.md`: the register table and RISK-01, then the reflection at the bottom.
- `docs/adr/README.md`, `0001-adopt-java25-spring-boot.md` (its measured costs) and `0009-transactional-outbox-for-events.md` (Proposed, three options).
- `docs/atam-walk.md`: the utility-tree walk table, the sensitivity points, the three trade-offs and the review note.
- `docs/m3-architecture-document.md`: section 1 (pinned commits and URLs) and section 4.2 (quality evidence).

### 4. Running URLs
- **Run:** `./mvnw -q -DskipTests package && java -jar target/ecommerce-structures-1.0-SNAPSHOT.jar`
- **Open:**
  - http://localhost:8080/swagger-ui.html
  - http://localhost:8080/actuator/health
  - http://localhost:8080/actuator/circuitbreakers

### 5. Git history
- **Run:** `git log --oneline --graph --decorate -n 7`
- **Must show:** the Week 12 commits on `feature/m2-arc42-and-adrs`, on top of `m8-architecture-doc`.

## GitHub evidence

### 6. Pull request
- **a. PR page:** the title `[W12] M3: arc42 + ADRs + ATAM-Light`, base `m8-architecture-doc`, and the description with the 4 reflections and the review note.
- **b. Checks:** Build, Pure domain tests, Resilience and contract tests, Architecture fitness, M3 documentation gate and Full verify, all green.
- **c. Merge:** solo project, so there is no peer approval. Screenshot the "merged" entry.

## Bonus: 8-minute M3 video (script)

| Time | Show | Say |
|---|---|---|
| 0:00 to 0:45 | `docs/m3-architecture-document.md` section 1 | What the Order Service is, the pinned commit, and how to reproduce it |
| 0:45 to 2:00 | `java -jar ...`, then Swagger UI: place an order (201), read it (200), pay it (204) | The published `/api/v1` contract and RFC 7807 errors (send a bad body, get 400) |
| 2:00 to 3:30 | Restart with `--payment.gateway.slow-call-ratio=1`, pay five orders, open `/actuator/circuitbreakers` | The first payments wait 3 s and get 202. The breaker shows OPEN, and the next payment returns 202 immediately with the order `PAYMENT_PENDING` |
| 3:30 to 4:30 | `docs/quality/measurement-evidence.md` Run 1 table | Before and after: 60.1% HTTP 500 → 0, 200 → 26 busy threads, p95 8,431 ms → 2.7 ms |
| 4:30 to 6:00 | `docs/arc42/index.md` sections 4 to 6, then `risks.md` RISK-01 | The strategy, the degraded sequence diagram, and the two defects found while writing it |
| 6:00 to 7:15 | `docs/atam-walk.md` trade-off 1 | Availability versus financial consistency, and the 250 USD cap with idempotent intents |
| 7:15 to 8:00 | `./mvnw test -Dtest=M3DocumentationAndArchitectureFitnessTest` | The documentation is checked by the build |
