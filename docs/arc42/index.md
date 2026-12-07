# arc42: Order Service

Slim arc42 description of the Order Service (`com.ecommerce.order`), written at the start of Milestone 3 (Week 12, 2026-12-07). It brings together what Weeks 9 to 11 decided and measured. Each section is short and links to the detailed document instead of copying it. Sections 4 to 6 carry the architecture. Section 9 is the index of decisions.

Template: arc42 v8, all 12 sections.

| # | Section | Filled |
|---|---|---|
| 1 | [Introduction and Goals](#1-introduction-and-goals) | Yes |
| 2 | [Constraints](#2-constraints) | Yes |
| 3 | [Context and Scope](#3-context-and-scope) | Yes |
| 4 | [Solution Strategy](#4-solution-strategy) | Yes |
| 5 | [Building Block View](#5-building-block-view) | Yes |
| 6 | [Runtime View](#6-runtime-view) | Yes |
| 7 | [Deployment View](#7-deployment-view) | Yes |
| 8 | [Cross-cutting Concepts](#8-cross-cutting-concepts) | Yes |
| 9 | [Architecture Decisions](#9-architecture-decisions) | Yes |
| 10 | [Quality Requirements](#10-quality-requirements) | Yes |
| 11 | [Risks and Technical Debt](#11-risks-and-technical-debt) | Yes, see [risks.md](risks.md) |
| 12 | [Glossary](#12-glossary) | Yes, with a short reflection |

---

## 1. Introduction and Goals

The Order Service is the first slice cut out of the e-commerce monolith ([ADR-0007](../adr/0007-monolith-to-distributed-slice.md)). It owns one thing: the life of an order, from the moment a customer places it until it is paid or cancelled.

```text
DRAFT ──place──> PLACED ──charge ok──────────────> PAID ──cancel──> CANCELLED
                   │  └──gateway down──> PAYMENT_PENDING ──charge ok──> PAID
                   └──cancel──> CANCELLED      └──cancel──> CANCELLED
```

**Main features**

- Place an order with line items, a shipping address and prices copied from the checkout (`POST /api/v1/orders`).
- Read one order and list a customer's orders.
- Charge an order through a third-party payment gateway, and keep the payment intent when the gateway is down (`202`, `PAYMENT_PENDING`).
- Cancel an order.
- Publish `OrderPlaced` and `OrderCancelled` events. An asynchronous side-channel audits the order and sends the confirmation.

**Top three quality goals** (from the [utility tree](../quality/utility-tree.md))

| Priority | Quality goal | Measurable target | Status |
|---|---|---|---|
| 1 | **Availability** during a payment gateway outage | 0 5xx, ≥ 95% of payment requests answered in ≤ 5 ms, ≤ 30 of 200 worker threads busy (scenario S2) | Met: 0 5xx, p95 2.7 ms, 26 / 200 threads |
| 2 | **Performance** of normal checkout | `POST /orders` p95 ≤ 150 ms and payment p95 ≤ 150 ms at 100 checkouts/s (S1) | Met: 2.3 ms and 53.0 ms |
| 3 | **Maintainability**: add a second payment provider | ≤ 2 person-days, 0 changed lines in `domain..` and `application..` (S5) | Structure checked by ArchUnit; effort not measured yet |

**Stakeholders**

| Role | Expectation |
|---|---|
| Customer (web shop, mobile app) | A fast checkout that does not fail during a sale |
| Shop owner | No lost orders. Every deferred payment is settled or cancelled |
| Developer (solo, ICSI304) | Business rules testable without Spring; build fails on a broken rule |
| Course staff | Decisions traceable from scenario to ADR to code and measurement |

## 2. Constraints

| Type | Constraint | Why |
|---|---|---|
| Technical | **Java 25 LTS** (Temurin 25.0.4) and **Spring Boot 3.5.16**, built with the Maven wrapper | [ADR-0001](../adr/0001-adopt-java25-spring-boot.md) |
| Technical | The domain core (`domain..`) is **pure Java**: no Spring, Jakarta, Resilience4j or ORM types | [ADR-0006](../adr/0006-hexagonal-ports-adapters.md), enforced by ArchUnit |
| Technical | The compiler runs with `-Xlint:all` and **fails on any warning** | Keeps the build honest; set in `pom.xml` |
| Technical | **Database per service.** `order_db` belongs to the Order Service alone. No shared tables, no cross-service SQL | [service-decomposition.md](../service-decomposition.md) |
| Technical | Storage is **in memory** until the PostgreSQL adapter is built. Orders and deferred intents are lost on restart | Milestone 3 scope; see RISK-02 in [risks.md](risks.md) |
| Technical | The REST contract `/api/v1` is **locked**. A breaking change needs `/api/v2` | [m2-milestone-close.md](../m2-milestone-close.md), guarded by `OpenApiSnapshotContractTest` |
| Organizational | **One developer**, no second reviewer. Pull requests are merged by the author | Course setup |
| Organizational | Work is delivered in weekly increments on `m*` branches, and **GitHub Actions** must be green before a merge | `.github/workflows/ci.yml` |
| Convention | ADRs in Nygard format, titles of at most five words, never edited after acceptance (superseded instead) | [docs/adr/README.md](../adr/README.md) |

## 3. Context and Scope

### Business context (C4 level 1)

```mermaid
flowchart LR
    customer["Online Customer<br/>[Person]"]
    ops["Operator<br/>[Person]"]
    os["Order Service<br/>[Software System]<br/>places, pays and cancels orders"]
    pg["Payment Gateway<br/>[External System]<br/>third-party card provider"]
    mono["E-commerce Monolith<br/>[Software System]<br/>catalogue, customer, inventory"]

    customer -->|"places and pays orders<br/>REST/JSON over HTTPS"| os
    ops -->|"watches breaker and rate limiter<br/>/actuator"| os
    os -->|"charges order total<br/>synchronous, behind circuit breaker"| pg
    os -.->|"OrderPlaced, OrderCancelled<br/>planned: via message broker (M3)"| mono
```

| Neighbour | Interface | Direction | Notes |
|---|---|---|---|
| Customer (through storefront and, later, the API gateway) | REST `/api/v1`, OpenAPI 3, RFC 7807 errors | Inbound | Five operations, see the README |
| Payment gateway | `ExternalPaymentClient` (blocking call, 3 s read timeout) | Outbound, synchronous | Simulated by `SimulatedPaymentGatewayClient` until a real provider is connected |
| Operator | `/actuator/health`, `/actuator/circuitbreakers`, `/actuator/ratelimiters` | Inbound | Not secured yet (RISK-05) |
| Monolith (catalogue, customer, inventory) | None today. Events through a broker are planned | Outbound, asynchronous | ArchUnit forbids any class dependency in either direction |

**Out of scope:** product data, stock, customer profiles and authentication. The Order Service does not call the catalogue or the customer module. The client sends the SKU, the unit price and the address, and the order keeps them as snapshots.

### Technical context

| Channel | Technology |
|---|---|
| Client to service | HTTP/1.1, JSON, `application/problem+json` for errors, port 8080 |
| Service to gateway | In-process blocking call through `ExternalPaymentClient`; a real provider will be HTTPS |
| Events | Spring `ApplicationEventPublisher`, then an `@Async` thread pool (`side-channel-*`). No broker yet |

## 4. Solution Strategy

Four decisions shape everything else. Each one answers a quality goal from section 1.

| Goal or problem | Strategy | Decision |
|---|---|---|
| Business rules must be testable and must survive a storage change (Maintainability) | **Hexagonal architecture with tactical DDD.** A pure-Java `Order` aggregate guards every invariant. The domain owns its ports (`ManageOrdersUseCase` in, `OrderRepository`, `DomainEventPublisher`, `PaymentPort` out). Adapters plug in from outside | [ADR-0006](../adr/0006-hexagonal-ports-adapters.md) |
| Ordering changes weekly, the rest of the monolith rarely, and they share one failure domain | **Extract one distributed slice.** The Order Service has its own process, its own data and a published REST contract. Side effects run on an asynchronous in-process side-channel. Notification was evaluated as a sixth service and deliberately kept inside | [ADR-0007](../adr/0007-monolith-to-distributed-slice.md) |
| A slow payment gateway took all 200 worker threads and failed 60.1% of payments (measured) (Availability) | **Fail fast and degrade.** Circuit breaker + semaphore bulkhead (25) around `PaymentPort`. The fallback keeps the intent and answers `202 PAYMENT_PENDING` | [ADR-0008](../adr/0008-payment-resilience-and-load-shedding.md) |
| A flash sale must not overload the future database pool (Scalability) | **Shed load at the ingress.** A rate limiter on `POST /orders` (150 permits/s, like a token bucket refilled each second) answers `429` + `Retry-After` before the domain runs | [ADR-0008](../adr/0008-payment-resilience-and-load-shedding.md) |

Supporting choices:

- **Fitness functions instead of conventions.** Four ArchUnit test classes (28 rules) fail the build when a dependency points the wrong way. A fifth test checks this documentation (section 8).
- **The contract is a file in the repository.** `docs/openapi/rest-endpoints.json` is compared with the live API on every build.
- **Measure before mitigating.** Every tactic in ADR-0008 was added in response to a load-test number, and the unprotected baseline can still be switched on (`payment.resilience.enabled=false`).

## 5. Building Block View

### Level 1: containers (C4 level 2)

```mermaid
flowchart TB
    client["Storefront / API client"]

    subgraph os["Order Service [Spring Boot 3.5, Java 25]"]
        rl["CheckoutRateLimitFilter<br/>429 above 150/s"]
        rest["REST adapter<br/>presentation.rest"]
        app["Application<br/>OrderApplicationService"]
        dom["Domain<br/>Order, value objects, events, ports<br/>(pure Java)"]
        pers["Persistence adapter<br/>InMemoryOrderRepository"]
        evt["Event adapter<br/>SpringDomainEventPublisher"]
        res["Resilience adapter<br/>ResilientPaymentAdapter<br/>+ DeferredPaymentStore"]
        side["Side-channel<br/>infrastructure.messaging<br/>@Async audit + confirmation"]
    end

    gw["Payment gateway<br/>[external]"]
    db[("order_db<br/>PostgreSQL<br/>planned M3")]

    client --> rl --> rest
    rest -->|"ManageOrdersUseCase"| app
    app --> dom
    app -->|"OrderRepository"| pers
    app -->|"DomainEventPublisher"| evt
    app -->|"PaymentPort"| res
    res -->|"ExternalPaymentClient"| gw
    evt -.->|"OrderPlaced (async)"| side
    pers -.-> db
```

### Level 2: packages inside the hexagon

| Building block | Package | Responsibility | Depends on |
|---|---|---|---|
| Domain model | `domain.model` | `Order` aggregate root (lifecycle, 10,000 total limit, one currency), `OrderItem`, value objects `Money`, `Sku`, `Quantity`, `OrderId`, `CustomerId`, `ShippingAddress`, `PaymentResult` | `java..` only |
| Domain events | `domain.event` | `OrderPlacedDomainEvent`, `OrderCancelledDomainEvent` | `domain.model` |
| Inbound port | `domain.port.in` | `ManageOrdersUseCase` and its command records | `domain.model` |
| Outbound ports | `domain.port.out` | `OrderRepository`, `DomainEventPublisher`, `PaymentPort` | `domain.model` |
| Use cases | `application` | Load, call the aggregate, save, publish. Maps domain rejections to 400 / 409 / 402 exceptions | domain only |
| REST adapter | `presentation.rest`, `.dto` | Controller, validated request/response records, RFC 7807 handler, OpenAPI config | inbound port |
| Persistence | `infrastructure.adapter.out.persistence` | `InMemoryOrderRepository` (`ConcurrentHashMap`) | outbound port |
| Event publishing | `infrastructure.adapter.out.event` | `SpringDomainEventPublisher`; isolates listener failures | outbound port |
| Side-channel | `infrastructure.messaging` | `OrderAuditAndNotificationSideChannelListener` on its own pool (2 to 4 threads, queue 500) | domain events |
| Resilience | `infrastructure.resilience`, `.gateway` | `ResilientPaymentAdapter` (circuit breaker, bulkhead, fallback), `DeferredPaymentStore`, `CheckoutRateLimitFilter`, the gateway client, and `UnprotectedPaymentAdapter` (benchmarks only) | outbound port, Resilience4j |
| Export (bonus) | `export` | Pipe-and-filter CSV export | domain only |

The Week 5 pattern code (`mn.edu.num.sad.ecommerce`) stands for the rest of the monolith and is not part of this service. ArchUnit keeps the two apart.

## 6. Runtime View

### 6.1 Nominal checkout (gateway healthy)

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant F as RateLimitFilter
    participant R as OrderRestController
    participant S as OrderApplicationService
    participant O as Order (aggregate)
    participant Repo as OrderRepository
    participant P as ResilientPaymentAdapter
    participant G as Payment gateway
    participant SC as Side-channel (async)

    C->>F: POST /api/v1/orders
    F->>R: permit granted
    R->>S: placeOrder(command)
    S->>O: new Order, addLineItem, placeOrder
    S->>Repo: save(order)
    S-->>SC: OrderPlaced (after save, other thread)
    R-->>C: 201 Created + Location
    C->>R: PUT /orders/{id}/payment
    R->>S: payOrder(id)
    S->>O: assertPayable()
    S->>P: processPayment(id, total)
    P->>G: charge (≈50 ms)
    G-->>P: SUCCESS
    S->>O: markAsPaid()
    S->>Repo: save(order)
    R-->>C: 204 No Content
```

Measured at 100 checkouts/s for 5 minutes (S1): `POST` p95 2.3 ms, payment p95 53.0 ms, 0 errors.

### 6.2 Degraded checkout (gateway slow or down)

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant S as OrderApplicationService
    participant P as ResilientPaymentAdapter
    participant CB as Circuit breaker + bulkhead
    participant D as DeferredPaymentStore
    participant G as Payment gateway

    C->>S: PUT /orders/{id}/payment
    S->>P: processPayment(id, total)
    P->>CB: call permitted?
    alt circuit CLOSED and bulkhead has room
        CB->>G: charge
        G--xCB: no answer within 3 s (read timeout)
        CB->>CB: record failure (≥ 50% of last 10 → OPEN)
    else circuit OPEN or 25 calls already waiting
        CB->>CB: reject at once, no network call
    end
    CB->>P: fallback deferPayment()
    P->>D: record intent (UUID token)
    P-->>S: DEFERRED_PENDING
    S->>S: order.markPaymentDeferred() → PAYMENT_PENDING
    S-->>C: 202 Accepted {status: PAYMENT_PENDING, paymentReference}
```

- The breaker opens after at least 5 of the last 10 calls failed or took longer than 1 s. It stays OPEN for 5 s, then lets 3 trial calls through (HALF_OPEN).
- A full bulkhead is our own capacity decision, so it defers the payment without counting as a gateway failure.
- Measured under S2 load (120 payments/s, 60% of gateway calls take 5 s): payment p95 2.7 ms, 0 5xx, at most 26 of 200 threads busy, unrelated `GET` p95 1.9 ms. Without the mitigation, all 200 threads were busy and 60.1% of payments failed. That thread-exhaustion bug is solved, so it is **not** in the risk list.
- The customer can call `PUT .../payment` again to retry. Nothing settles the intent automatically yet (RISK-01).

### 6.3 Flash surge

`CheckoutRateLimitFilter` takes one permit per `POST /orders`. With no permit left in the current second, it answers `429 Too Many Requests` with `Retry-After: 1` and an RFC 7807 body, without calling the controller. Measured surge to 1,200 req/s: 148 orders/s admitted, the rest got 429, 0 5xx (S3).

## 7. Deployment View

### Today (Milestone 2 close and Week 11)

| Node | What runs | Details |
|---|---|---|
| Developer laptop (Windows 11, Intel i7-11800H, 16 GB) | `ecommerce-structures-1.0-SNAPSHOT.jar` on Temurin JDK 25 | `java -jar target/ecommerce-structures-1.0-SNAPSHOT.jar`, port 8080, in-memory storage. Measured start-up 8.4 to 9.0 s, about 300 MB resident memory when idle |
| GitHub Actions (`ubuntu-latest`) | Build, pure domain tests, resilience and contract tests, architecture fitness, documentation gate, full verify | `.github/workflows/ci.yml` |

Endpoints of the running instance: `http://localhost:8080/swagger-ui.html`, `/v3/api-docs`, `/actuator/health`, `/actuator/circuitbreakers`, `/actuator/ratelimiters`. There is no public deployment.

### Target (Milestone 3)

```mermaid
flowchart LR
    lb["Load balancer / API gateway<br/>TLS, per-client limits"]
    subgraph cluster["Container platform (2 replicas)"]
        a["Order Service #1<br/>OCI image, JDK 25"]
        b["Order Service #2<br/>OCI image, JDK 25"]
    end
    pg[("PostgreSQL 16<br/>order_db, managed, multi-AZ")]
    mq{{"Message broker"}}
    lb --> a & b
    a & b --> pg
    a & b -.->|outbox relay| mq
```

- Readiness and liveness use `/actuator/health`. The circuit breaker health indicator is already registered.
- With two replicas the rate limit becomes 2 × 150/s, so the limit has to be derived again from the measured database pool (ADR-0008, cost 3).
- A warm-up step before a replica takes traffic avoids the 38 deferred payments seen on a cold JVM (S1 finding).

## 8. Cross-cutting Concepts

| Concept | How it is done | Where |
|---|---|---|
| **Domain model integrity** | Value objects are immutable records that validate in their constructor. `Money` is `BigDecimal` with a `Currency` and two-decimal rounding. `Order` exposes intent methods only (`placeOrder`, `markAsPaid`, `cancel`), never setters | `domain.model`, 68 pure domain tests |
| **Error handling** | Every error is an RFC 7807 `ProblemDetail`: 400 validation, 402 declined, 404 unknown order, 409 illegal state, 429 rate limited, 500 without a stack trace | `GlobalRestExceptionHandler`, `CheckoutRateLimitFilter` |
| **Input validation** | Bean Validation on request DTOs, then the domain checks again. 5,000 of 5,000 hostile payloads got 400 (S4) | `presentation.rest.dto` |
| **API documentation** | springdoc OpenAPI 3 at `/v3/api-docs` and `/swagger-ui.html`, snapshot committed and diffed on every build | `OpenApiSnapshotContractTest` |
| **Domain events** | The aggregate records events. They are published only after `save` succeeds. Listener failures are caught and logged, so a side effect never undoes an order | `SpringDomainEventPublisher` |
| **Resilience** | Resilience4j instances `paymentService` (breaker), `paymentGateway` (bulkhead), `checkout` (rate limiter), configured in `application.properties`. Only `infrastructure.resilience` may use Resilience4j | `QualityArchitectureFitnessTest` |
| **Observability** | Actuator health, circuit breaker state and events, rate limiter state, `tomcat.threads.busy`. Log tags `[Payment Fallback]`, `[Side-Channel IN]`. No correlation id or tracing yet | `application.properties` |
| **Architecture fitness** | ArchUnit rules on the hexagon (10), the distributed slice (11), resilience placement (6), domain purity (1), plus a JUnit check that this documentation exists, has no placeholders, and that every ADR has a short title and a status | `*ArchitectureFitnessTest` |
| **Testing strategy** | Plain JUnit for the domain, Mockito for use cases, MockMvc for the REST contract, Spring Boot tests for the side-channel and the resilience adapter, and a load generator (`loadtest/LoadTest.java`) for the quality scenarios | `src/test`, `scripts/benchmark.sh` |

## 9. Architecture Decisions

All decisions are ADRs in [docs/adr](../adr/README.md), in Nygard format. An accepted ADR is never edited. A change of mind is a new ADR that supersedes the old one.

| ADR | Title | Status | Decision in one line | Main costs accepted |
|---|---|---|---|---|
| [0001](../adr/0001-adopt-java25-spring-boot.md) | Adopt Java 25 Spring Boot | Accepted | Java 25 LTS and Spring Boot 3.5 for the Order Service | ≈ 300 MB idle memory; 8 to 9 s start-up |
| [0005](../adr/0005-layered-mvc-for-orders.md) | Layered MVC for Orders | Superseded by 0006 | Four layers with the repository port in `application` | (historical) |
| [0006](../adr/0006-hexagonal-ports-adapters.md) | Hexagonal Ports and Adapters | Accepted, supersedes 0005 | Pure domain owns its ports; adapters plug in | Mapping boilerplate; more packages and indirection |
| [0007](../adr/0007-monolith-to-distributed-slice.md) | Monolith to Distributed Slice | Accepted | Extract only the Order Service; keep notification inside | Duplicated snapshots, eventual consistency; events can be lost |
| [0008](../adr/0008-payment-resilience-and-load-shedding.md) | Payment Resilience and Load Shedding | Accepted | Circuit breaker, bulkhead, deferring fallback, rate limiter | Settlement duty; thresholds to tune; customers turned away |
| [0009](../adr/0009-transactional-outbox-for-events.md) | Transactional Outbox for Events | Proposed (open question) | Make events and deferred intents durable: scheduled relay or CDC | Open; to be decided in Milestone 3 |

## 10. Quality Requirements

The quality tree is the Week 11 [utility tree](../quality/utility-tree.md). The scenarios behind it are in [scenarios.md](../quality/scenarios.md), and the numbers in [measurement-evidence.md](../quality/measurement-evidence.md).

| Leaf | Rank (business, difficulty) | Scenario | Result |
|---|---|---|---|
| Payment gateway outage | **(H, H)**, primary driver | S2 | 5xx 60.1% → 0%; payment p95 8,431 ms → 2.7 ms; busy threads 200 → 26; successful payment throughput 41.9 → 115.2 req/s |
| Settle deferred payments | (H, M) | none yet | Open: no reconciliation worker (RISK-01) |
| Nominal checkout latency | (H, M) | S1 | Met: `POST` p95 2.3 ms, payment p95 53.0 ms |
| Warm-up after deploy | (L, M) | S1 finding | Open: 38 deferred payments on a cold start |
| Flash sale traffic surge | (M, M) | S3 | Admission met (148/s, rest 429); database part waits for M3 |
| Malformed and injection payloads | (M, L) | S4 | Met: 5,000 / 5,000 got 400, p95 5.5 ms |
| Add a payment provider | (L, L) | S5 | Structure ready; effort not measured |

The trade-offs between these leaves are walked through in [atam-walk.md](../atam-walk.md).

## 11. Risks and Technical Debt

The live risk register is [risks.md](risks.md). It lists only problems that are **still open**: things that could hurt us, why, and what would trigger them. The solved worker-thread exhaustion from Week 11 is not on it.

| ID | Risk | Exposure |
|---|---|---|
| RISK-01 | Deferred payments are never settled, and retries create duplicate intents | High |
| RISK-02 | Orders, intents and in-flight events are lost on a crash or restart | High |
| RISK-03 | Concurrent payment of the same order can charge it twice | Medium |
| RISK-04 | One client can use up the global checkout rate limit | Medium |
| RISK-05 | Operational endpoints are public and unauthenticated | Medium |

Known technical debt, accepted on purpose: the `Money.of(double)` factory at the API boundary (ADR-0005), hand-written DTO mapping (ADR-0006), and no correlation id across the side-channel thread (ADR-0007).

## 12. Glossary

| Term | Meaning in this system |
|---|---|
| **Aggregate root** | `Order`. The only entry point for changing an order and its line items, and the boundary inside which every invariant holds after each command |
| **Value object** | An immutable type defined by its values, such as `Money`, `Sku` or `ShippingAddress`. It validates itself when it is created |
| **Snapshot** | Data copied from another service into the order when it is placed (unit price, address) and never updated afterwards |
| **Port / adapter** | A port is an interface the domain owns (`PaymentPort`). An adapter implements or calls it from outside (`ResilientPaymentAdapter`) |
| **Side-channel** | The `@Async` thread pool that audits placed orders and sends confirmations after the HTTP response |
| **Degraded fallback** | `deferPayment`: when the gateway cannot be used, store the payment intent and answer `202 PAYMENT_PENDING` instead of an error |
| **Payment intent** | A `DeferredPaymentIntent` (token, order, amount, reason, time) waiting to be charged later |
| **Circuit breaker states** | CLOSED (calls pass), OPEN (calls rejected at once for 5 s), HALF_OPEN (3 trial calls decide) |
| **Bulkhead** | A cap of 25 concurrent gateway calls, so a slow gateway cannot take every worker thread |
| **Load shedding** | Refusing excess work early (`429`) so the work that is admitted still succeeds |
| **Sensitivity point** | A parameter whose value strongly changes one quality, such as the bulkhead size for availability |
| **Trade-off point** | A parameter that affects two qualities in opposite directions, such as the deferral fallback (availability up, consistency down) |
| **Fitness function** | An automated test that checks an architectural rule, such as an ArchUnit rule |

### Reflection

Writing sections 4 to 6 against the code, not against our memory of it, showed two things the earlier documents never said plainly. First, the deferral fallback creates a new intent with a fresh random token on every retry, so one order can collect several intents. Second, nothing removes the intent of a cancelled order. Both are now part of RISK-01. Next time we would write the arc42 skeleton in Week 9 and grow it every week, so that each fitness test and each benchmark is linked to its section from the start, instead of being collected at the end.
