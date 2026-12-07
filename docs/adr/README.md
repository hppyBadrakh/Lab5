# Architecture Decision Records

Nygard format: Title, Status, Context, Decision, Consequences, and Rejected Alternatives where a choice was made. Titles are at most five words, excluding the ADR number. Every ADR names at least two real operational costs.

**Immutability.** An accepted ADR is not edited. When a decision changes, a new ADR supersedes it, and only the old ADR's status line is changed to point to its successor (ADR-0005 to ADR-0006). `M3DocumentationAndArchitectureFitnessTest` checks that every ADR has a title of at most five words and a Status section.

| ADR | Title | Status |
|---|---|---|
| [0001](0001-adopt-java25-spring-boot.md) | Adopt Java 25 Spring Boot | Accepted (recorded after the fact) |
| [0005](0005-layered-mvc-for-orders.md) | Layered MVC for Orders | Superseded by ADR-0006 |
| [0006](0006-hexagonal-ports-adapters.md) | Hexagonal Ports and Adapters | Accepted, supersedes ADR-0005 |
| [0007](0007-monolith-to-distributed-slice.md) | Monolith to Distributed Slice | Accepted |
| [0008](0008-payment-resilience-and-load-shedding.md) | Payment Resilience and Load Shedding | Accepted |
| [0009](0009-transactional-outbox-for-events.md) | Transactional Outbox for Events | Proposed (open question) |

Numbers 0002 to 0004 were never used. The Week 5 structural pattern choices (Adapter, Facade, Decorator, Composite, Proxy) are recorded in [m2-architecture-vision.md](../m2-architecture-vision.md), not as ADRs.

The decisions are summarized and linked from section 9 of the [arc42 document](../arc42/index.md#9-architecture-decisions).
