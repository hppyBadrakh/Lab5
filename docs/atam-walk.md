# ATAM-Light Walk (Week 12)

A shortened ATAM (Architecture Tradeoff Analysis Method) over the Order Service on `m8-architecture-doc`, 2026-12-07. Input: the Week 11 [utility tree](quality/utility-tree.md), the [scenarios](quality/scenarios.md), ADR-0006 to ADR-0008, and the code. Output: sensitivity points, three trade-offs with two mitigations each, risks and non-risks, and the review note.

**Format.** About 30 minutes: 5 minutes to present the business drivers and the architecture ([arc42](arc42/index.md) sections 1, 4 and 5), 15 minutes walking the utility tree leaf by leaf from the highest rank down, asking for each leaf "which architectural decision makes this response measure true, and what does that decision make worse?", and 10 minutes for the review checklist.

## 1. Business drivers (5-minute summary)

- Checkout is where the shop earns money. It must keep working during sales peaks, even if the payment provider struggles.
- Ordering is the Core subdomain and changes every week. The rest of the monolith must not slow it down.
- One developer. Every mechanism we add must be cheap to run and covered by an automated check.

## 2. Utility tree walk

| Leaf (rank) | Architectural approach | Sensitivity point(s) found | Trade-off with | Risk / non-risk |
|---|---|---|---|---|
| Payment gateway outage **(H, H)** | Circuit breaker + bulkhead + deferring fallback (ADR-0008) | **SP-1** bulkhead size 25. **SP-2** breaker thresholds (window 10, 50% failure or slow > 1 s, OPEN 5 s). **SP-3** gateway read timeout 3 s | Consistency (TO-1) | Non-risk for availability: measured 0 5xx, p95 2.7 ms. Risk for money: RISK-01 |
| Settle deferred payments (H, M) | None yet: intents in a `ConcurrentHashMap`, retried only by the client | **SP-4** the intent key (random UUID per deferral, not per order) | Availability (TO-1) | **Risk** RISK-01 and RISK-02 |
| Nominal checkout latency (H, M) | Hexagon in one process, in-memory storage, side effects off the request thread (ADR-0006, ADR-0007) | **SP-5** side-channel queue capacity 500 | Durability of events (TO-2) | Non-risk today (p95 2.3 ms). Becomes a risk with PostgreSQL in M3 |
| Warm-up after deploy (L, M) | None | SP-1 again: the bulkhead is sized for a warm JVM | Availability | Small risk: 38 deferred payments on a cold start |
| Flash sale traffic surge (M, M) | Global rate limiter, 150/s, no queueing (ADR-0008) | **SP-6** `limit-for-period` = 150, one bucket per instance | Admitted business, fairness (RISK-04) | Risk RISK-04. The limit is derived from a database that does not exist yet |
| Malformed and injection payloads (M, L) | Bean Validation at the edge, value objects validate again | None found | None | Non-risk: 5,000 / 5,000 rejected |
| Add a payment provider (L, L) | `PaymentPort` + `ExternalPaymentClient`, ArchUnit keeps Resilience4j out of the core (ADR-0006, ADR-0008) | None found | Domain purity costs CRUD velocity (TO-3) | Non-risk structurally; effort not measured |

### Sensitivity points

| ID | Parameter (where) | Quality it controls | What we measured or reasoned |
|---|---|---|---|
| SP-1 | `bulkhead.paymentGateway.max-concurrent-calls=25` | Availability (threads left for other endpoints) vs. charge rate | Without it: 195 / 200 threads in the first seconds. With 25: 26 / 200. On a cold JVM, 25 was too small and deferred 38 healthy payments |
| SP-2 | Breaker window 10, thresholds 50%, slow call 1 s, OPEN 5 s | How fast we stop waiting, and how many good payments we defer on a short blip | A gateway that is slow for 2 s trips the breaker and defers payments for the next 5 s that would have succeeded |
| SP-3 | `payment.gateway.read-timeout=3s` | Threads held per slow call | 3 s × 120/s × 60% slow ≈ 216 threads needed without the bulkhead |
| SP-4 | Intent key in `DeferredPaymentStore` | Correctness of settlement | A random UUID per deferral means duplicate intents per order (found in this walk) |
| SP-5 | Side-channel queue 500, 2 to 4 threads | Checkout latency vs. event loss | Full queue rejects the event instead of blocking checkout |
| SP-6 | `ratelimiter.checkout.limit-for-period=150` | Protection of the database pool vs. orders admitted | 85.3% of the surge refused; per instance, so N replicas admit N × 150 |

## 3. Trade-offs and mitigations

### Trade-off 1: Availability vs. financial consistency (trade-off point: the deferring fallback, SP-1 and SP-2)

**Collision.** When the gateway stalls, the fallback answers `202 Accepted, PAYMENT_PENDING` in under 5 ms (p95 2.7 ms under load). That is the availability goal met. But the customer and the shop now believe in an order that nobody has paid for, and the charge may later be declined. The tighter we set the breaker (SP-2), the more good payments are deferred. The smaller the bulkhead (SP-1), the more payments are deferred under normal load. The walk also showed the fallback is not idempotent (SP-4).

**Mitigations.**
1. **Cap the exposure and settle in the background.** Defer only orders up to 250 USD. Above that, answer `503` with `Retry-After`, so a large unpaid order is never confirmed. A reconciliation worker runs every 60 s while the breaker is CLOSED, charges each intent once, marks the order `PAID`, or cancels it after 3 failures and tells the customer. Target: all intents settled within 15 minutes of recovery (utility leaf "Settle deferred payments").
2. **Make the intent idempotent.** Key the intent by `OrderId` instead of a random UUID, return the same token on every retry, void it when the order is cancelled or paid, and pass the order id to the gateway as its idempotency key. One order then has at most one intent and can be charged at most once, even with client retries (also closes most of RISK-03).

### Trade-off 2: Service autonomy vs. data consistency and query power (trade-off point: database per service, ADR-0007)

**Collision.** The Order Service owns `order_db` and never calls the catalogue or customer module while placing an order. That gives autonomous deployment and keeps checkout off other services' failures (no 0.99^n availability chain). In exchange there are no joins with product or customer data, the unit price and address are duplicated as snapshots, and `GET /customers/{id}/orders` cannot tell an unknown customer from one with no orders.

**Mitigations.**
1. **Treat copies as immutable history, not as stale data.** The unit price and address in an order are what the customer agreed to at checkout. They are snapshots by design and are never updated, so "eventual consistency" only applies to display data such as product names, which the client fetches from the catalogue by SKU. This is already how the domain works. It is now written down in arc42 section 12.
2. **Keep the hot path in-process and contract-test the edges.** Pricing and order rules stay inside the `Order` aggregate (ADR-0007 extracted one slice, not five), which saves the 2 to 3 synchronous calls checkout would need per order. Where data does cross the boundary, the OpenAPI snapshot test guards our side today. In M3, add consumer-driven contract tests (Pact) for the events we publish, before Inventory starts consuming them.

### Trade-off 3: Domain purity vs. delivery speed (trade-off point: hexagonal boundaries, ADR-0006)

**Collision.** The domain is pure Java, checked by 28 ArchUnit rules. That buys fast tests (68 domain tests without Spring) and modifiability (S5). It costs boilerplate. A new order field touches up to five types (request DTO, command, value object, aggregate, response DTO), and following one request crosses nine packages. Simple read-only queries pay the same mapping cost as commands that change state.

**Mitigations.**
1. **Use records and let ArchUnit hold the line.** Every DTO, command and value object is a Java record, so a mapping is one constructor call, not a class. ArchUnit fails the build on a real boundary breach, so reviews do not have to argue about package rules, and the extra types are cheap to keep correct.
2. **Allow a read-side shortcut for queries only.** `GET /customers/{id}/orders` already maps aggregates straight to `CustomerOrderSummaryResponse` without a command. When the PostgreSQL adapter arrives, read-only list queries may project rows directly into response DTOs through a dedicated query port, skipping aggregate reconstitution. Commands that change state still go through the aggregate. The rule "only queries may skip the aggregate" goes into an ArchUnit test.

## 4. Risk themes

| Theme | Risks behind it | Business driver threatened |
|---|---|---|
| **"In memory" hides the hard problems** | RISK-01, RISK-02, RISK-03 | No lost orders, no unpaid shipments |
| **Protection is global, not per caller** | RISK-04, RISK-05 | Checkout keeps working during peaks |

Non-risks confirmed: domain purity (ArchUnit), the published contract (snapshot test), input validation (S4), and isolation of side effects from the response (`SideChannelIsolationIntegrationTest`).

## 5. Review note

**Solo project. No second squad was available for the 15-minute peer review**, as in Weeks 9 to 11. The review was done as a structured self-review against the checklist below, and it re-read the code rather than the earlier documents. If a classmate reviews the pull request later, their findings will be added as a new section below this one, without editing this one.

| Check | Result |
|---|---|
| arc42: 12 sections named, at least 10 filled, sections 4 to 6 substantial, section 9 links every ADR, no placeholder markers | Pass (checked by `M3DocumentationAndArchitectureFitnessTest`) |
| risks.md: 3 to 5 live risks with what, why, trigger; solved problems removed | Pass: 5 risks; thread exhaustion removed |
| ADRs: at least 3, titles of at most 5 words, at least 2 operational costs each, old ADRs superseded, not edited | Pass: 6 ADRs, all titles 4 to 5 words. ADR-0009 is open, so its costs are expected rather than measured |
| ATAM: 3 trade-offs with 2 mitigations each, sensitivity points named | Pass: 3 trade-offs, 6 mitigations, 6 sensitivity points |
| Code matches the documents | **Two findings**: (1) `ResilientPaymentAdapter.deferPayment` stores a new random-UUID intent on every retry of a `PAYMENT_PENDING` order. (2) Cancelling an order does not void its intent. Both added to RISK-01 and to the mitigations of trade-off 1 |
| `./mvnw clean verify` green | Pass |

**What changed because of the walk:** the 250 USD deferral cap and the per-order idempotent intent were added to the M3 plan (RISK-01), and the read-side shortcut rule (trade-off 3, mitigation 2) was made explicit so that it does not grow into a general bypass of the aggregate.
