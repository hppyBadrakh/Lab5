# M3 Architecture Document (Archive)

Milestone 3 architecture archive of the Order Service, assembled in Week 12 (2026-12-07) on branch `m8-architecture-doc`. It joins the Milestone 2 baseline (domain, hexagon, distributed slice) and the Week 11 quality work (scenarios, measurements, resilience) into one frozen, reproducible reference. Use this page as the entry point. Every other document is linked from here.

## 1. Pinned baseline

| Item | Value |
|---|---|
| Repository | `https://github.com/hppyBadrakh/Lab5` |
| Code baseline commit | `35be887` (`35be8872195691c352fdbf9a3dd79050b4ae73c9`), 2026-11-23, "Merge pull request #4 from feature/quality-scenarios" into `m7-quality` |
| What the code baseline contains | All production code described here: `src/main`, `pom.xml`, `loadtest/`, `scripts/`. Week 12 changes **no production code**. It adds documentation, one test class (`M3DocumentationAndArchitectureFitnessTest`) and one CI job |
| Archive commit | `5731c06` (see [section 7](#7-archive-record)) |
| Runtime | Temurin JDK 25.0.4, Spring Boot 3.5.16, Resilience4j 2.3.0, springdoc-openapi 2.8.17, ArchUnit 1.4.1 |
| Build | `./mvnw clean verify`: 200 tests, 0 failures, 0 errors, no compiler warnings under `-Xlint:all` |
| Deployment | No public deployment. The service runs locally as an executable jar (arc42 [section 7](arc42/index.md#7-deployment-view)) |

### Running URLs (local instance)

Start with `./mvnw -q -DskipTests package` and then `java -jar target/ecommerce-structures-1.0-SNAPSHOT.jar`.

| URL | What it proves |
|---|---|
| http://localhost:8080/swagger-ui.html | The published REST contract, five operations |
| http://localhost:8080/v3/api-docs | OpenAPI 3 document, equal to the snapshot [openapi/rest-endpoints.json](openapi/rest-endpoints.json) |
| http://localhost:8080/actuator/health | Liveness and readiness, including the circuit breaker health indicator |
| http://localhost:8080/actuator/circuitbreakers | `paymentService` state (CLOSED, OPEN, HALF_OPEN) |
| http://localhost:8080/actuator/ratelimiters | `checkout` rate limiter (150 permits/s) |

### Reproduce this baseline

```bash
git clone https://github.com/hppyBadrakh/Lab5.git && cd Lab5
git checkout 35be887                    # code baseline; or m8-architecture-doc for code + M3 docs
./mvnw clean verify                     # 194 tests at 35be887; 200 on m8-architecture-doc
./mvnw -q -DskipTests package
bash scripts/benchmark.sh baseline      # Week 11 "before": 200/200 threads, ~60% HTTP 500
bash scripts/benchmark.sh mitigated     # Week 11 "after": ~26/200 threads, 0 5xx
bash scripts/demo.sh                    # REST walkthrough with curl
```

## 2. Document map

| Area | Document | Contents |
|---|---|---|
| **Architecture description** | [arc42/index.md](arc42/index.md) | All 12 arc42 sections; strategy, building blocks and runtime flows in sections 4 to 6 |
| **Live risks** | [arc42/risks.md](arc42/risks.md) | RISK-01 to RISK-05 with triggers and mitigations, and the reflection |
| **Decisions** | [adr/README.md](adr/README.md) | ADR-0001, 0005 (superseded), 0006, 0007, 0008 (accepted), 0009 (open) |
| **Trade-off analysis** | [atam-walk.md](atam-walk.md) | ATAM-Light walk: sensitivity points, 3 trade-offs with 2 mitigations each, review note |
| **C4 context** | [arc42 section 3](arc42/index.md#3-context-and-scope) | Customer, operator, payment gateway, monolith |
| **C4 containers** | [m2-milestone-close.md section 2](m2-milestone-close.md#2-c4-container-view-at-m2-close), [arc42 section 5](arc42/index.md#5-building-block-view) | Order Service and its planned neighbours; components inside the hexagon |
| **Domain** | [contexts.md](contexts.md) | Context map, ubiquitous language |
| **Decomposition** | [service-decomposition.md](service-decomposition.md) | Five target services, database per service, sync versus async |
| **Quality scenarios** | [quality/scenarios.md](quality/scenarios.md) | S1 to S5, six-part form, numeric measures |
| **Utility tree** | [quality/utility-tree.md](quality/utility-tree.md) | Seven ranked leaves, primary driver (H, H) |
| **Load test evidence** | [quality/measurement-evidence.md](quality/measurement-evidence.md), [raw output](quality/benchmark-results-raw.md) | Four runs, before and after, bottleneck diagnosis |
| **API contract** | [openapi/rest-endpoints.json](openapi/rest-endpoints.json) | Committed OpenAPI snapshot |
| **Gateway (sketch)** | [api-gateway.md](api-gateway.md) | Per-client limits and routing in front of the services |

**About "k6".** The lab names k6 for load tests. k6 could not be installed on the measuring machine, so [`loadtest/LoadTest.java`](../loadtest/LoadTest.java) produces the same open-model load (constant arrival rate, like k6's `constant-arrival-rate` executor) using only the JDK, and reports the same figures: p50, p95, p99, max, req/s and the status-code mix.

## 3. Milestone 2 baseline (unchanged)

Frozen on 2026-11-22 in [m2-milestone-close.md](m2-milestone-close.md). Still true at this archive:

- **Domain.** `Order` aggregate root with value objects and domain events, lifecycle `DRAFT -> PLACED -> PAID / CANCELLED`, 10,000 order limit, pure Java (ADR-0006).
- **Hexagon.** The domain owns its ports, adapters depend inwards, driving adapters use only the inbound port (ADR-0006, 10 ArchUnit rules).
- **Distributed slice.** The Order Service is its own deployable with its own data and a published `/api/v1` contract. Notification and audit stay inside on an asynchronous side-channel (ADR-0007, 11 ArchUnit rules).
- **Locked items.** Context boundaries, container topology, invariants, dependency rules, REST `/api/v1`, and the integration style: synchronous REST for clients, asynchronous events between services.

## 4. Milestone 3 additions so far (Weeks 11 and 12)

### 4.1 What changed since M2 close

| Gap handed over at M2 close | State at this archive |
|---|---|
| No timeouts, retries or circuit breakers | **Done in Week 11.** Circuit breaker, bulkhead and deferring fallback around the new `PaymentPort` (ADR-0008). The client still calls `PUT .../payment` directly, because the Payment Service does not exist yet |
| No authentication or rate limiting | **Partly.** A service-level rate limiter on `POST /orders` (150/s, 429). Per-client limits and authentication are still open (RISK-04, RISK-05) |
| Orders stored in memory, no optimistic locking | **Open.** Now also deferred payment intents (RISK-02, RISK-03) |
| Side-channel events can be lost | **Open.** Outbox options written up in ADR-0009, not decided |
| No correlation id or tracing | **Open** |
| Only the Order Service is extracted | Unchanged. Payment is next (ADR-0008, M3 draft step 3) |
| Order lifecycle | Extended by `PAYMENT_PENDING` (ADR-0008), reachable only from `PLACED` and leading to `PAID` or `CANCELLED` |
| REST contract | Extended without a breaking change: `202` and `402` on payment, `429` on placement. Snapshot updated |

### 4.2 Quality evidence

Same machine and method for every run (details in [measurement-evidence.md](quality/measurement-evidence.md)).

| Scenario | Load | Result | Met |
|---|---|---|---|
| S2 gateway degradation (primary driver) | 120 payments/s + 20 reads/s, 60% of gateway calls take 5 s | HTTP 500: **60.1% → 0%**. Payment p95: **8,431 ms → 2.7 ms**. Busy threads: **200 → 26** of 200. Successful payment throughput: **41.9 → 115.2 req/s**. Unrelated `GET` p95: 5,541 ms → 1.9 ms | Yes |
| S1 nominal checkout | 100 checkouts/s for 5 min | `POST` p95 2.3 ms, payment p95 53.0 ms, 0 errors, 99.87% charged (38 deferred on a cold start) | Latency yes; charge rate missed by 0.03 points |
| S3 flash surge | 20 → 1,200 orders/s | 148/s admitted, 85.3% got 429, 0 5xx | Admission yes; database part waits for PostgreSQL |
| S4 hostile payloads | 5,000 requests, 8 kinds | 100% got 400, p95 5.5 ms | Yes |
| S5 second payment provider | Not run | Structure checked by ArchUnit | Not measured |

### 4.3 Executable architecture checks

| Test class | Kind | What it guards |
|---|---|---|
| `HexagonalArchitectureFitnessTest` | ArchUnit, 10 rules | Pure domain, onion dependencies, port usage, no cycles (ADR-0006) |
| `DistributedSliceArchitectureFitnessTest` | ArchUnit, 11 rules | No dependency between the Order Service and the monolith; REST types stay in `presentation.rest`; async listeners (ADR-0007) |
| `QualityArchitectureFitnessTest` | ArchUnit, 6 rules | Resilience4j only in `infrastructure.resilience`; every `PaymentPort` adapter lives there (ADR-0008) |
| `M3DocumentationAndArchitectureFitnessTest` | ArchUnit 1 rule + 5 JUnit tests | Domain free of Spring, Resilience4j and JPA; the four M3 documents exist and have no placeholder; arc42 has 12 sections and section 9 links every ADR; every ADR title has at most five words and a Status; 3 to 5 risks; 3 trade-offs with 2 mitigations each; this archive pins a commit and the URLs |
| `ResilientPaymentAdapterTest` | Spring Boot test | Circuit trips, short-circuits in under 5 ms at p95 without calling the gateway, recovers through HALF_OPEN, defers on a full bulkhead |
| `OpenApiSnapshotContractTest` | Spring Boot test | The live API equals the committed snapshot |
| `SideChannelIsolationIntegrationTest` | Spring Boot test | A hanging or failing side-channel neither delays nor fails the `201` |

CI (`.github/workflows/ci.yml`) runs these as separate jobs: Build, Pure domain tests, Resilience and contract tests, Architecture fitness, M3 documentation gate, Full verify.

## 5. Decisions at this archive

| ADR | Status | One line |
|---|---|---|
| [0001](adr/0001-adopt-java25-spring-boot.md) Adopt Java 25 Spring Boot | Accepted | Java 25 LTS + Spring Boot 3.5; costs about 300 MB idle and 8 to 9 s start-up |
| [0005](adr/0005-layered-mvc-for-orders.md) Layered MVC for Orders | Superseded by 0006 | Historical |
| [0006](adr/0006-hexagonal-ports-adapters.md) Hexagonal Ports and Adapters | Accepted | Pure domain owns its ports |
| [0007](adr/0007-monolith-to-distributed-slice.md) Monolith to Distributed Slice | Accepted | Extract only the Order Service |
| [0008](adr/0008-payment-resilience-and-load-shedding.md) Payment Resilience and Load Shedding | Accepted | Breaker, bulkhead, deferring fallback, rate limiter |
| [0009](adr/0009-transactional-outbox-for-events.md) Transactional Outbox for Events | Proposed, open | Polling relay or Debezium CDC, to decide in M3 |

## 6. What Milestone 3 builds next

Ordered by the risk they remove ([risks.md](arc42/risks.md)):

1. **Idempotent deferral and settlement** (RISK-01). Key intents per order, void them on cancel or pay, cap deferral at 250 USD, and add the reconciliation worker. Target: settled within 15 minutes of gateway recovery.
2. **PostgreSQL `order_db` and the outbox** (RISK-02, ADR-0009). JPA adapter behind `OrderRepository` with a `version` column (RISK-03), intents and events written in the order's transaction.
3. **Secure the edges** (RISK-05, RISK-04). Separate management port, authentication at the gateway, per-client limits.
4. **Measure again.** Repeat S1 and S3 against PostgreSQL with Hikari pool saturation (target ≤ 85%), then derive the rate limit again from the measured pool.
5. **Extract the Payment Service** (ADR-0007 step 3), once a broker exists.

## 7. Archive record

| Item | Value |
|---|---|
| Archive date | 2026-12-07 |
| Branch | `feature/m2-arc42-and-adrs`, pull request into `m8-architecture-doc` |
| Code baseline commit | `35be887` |
| Archive commit | `5731c06`: the first commit that contains every M3 artifact listed here and the documentation fitness test. Later commits only add this row, README links and the pull request text |
| Verified with | `./mvnw clean verify` (200 tests, 0 failures) and the CI "M3 documentation gate" job |
