# Live Risks and Reflection (arc42 Section 11)

Status on 2026-12-07, at the start of Milestone 3. This register lists only risks that are **still open** in the code on `m8-architecture-doc`. Each one names what worries us, why, the event that would turn it into an incident, and what we will do.

**Not on this list:** worker-thread exhaustion under a slow payment gateway. It was the main finding of Week 11 (200 of 200 Tomcat threads busy, 60.1% HTTP 500), and the circuit breaker and bulkhead of ADR-0008 fixed it (26 of 200 threads, 0 5xx). A solved problem is evidence, not a risk.

| ID | Risk | Likelihood | Impact | Exposure | Linked to |
|---|---|---|---|---|---|
| RISK-01 | Deferred payments are never settled, and retries create duplicate intents | High | High | **High** | ADR-0008 cost 1, utility leaf "Settle deferred payments" |
| RISK-02 | Orders, intents and in-flight events are lost on a crash or restart | High | High | **High** | ADR-0007 cost 2, ADR-0009 |
| RISK-03 | Concurrent payment of the same order can charge it twice | Low | High | **Medium** | ADR-0005/0006 cost "no optimistic locking" |
| RISK-04 | One client can use up the global checkout rate limit | Medium | Medium | **Medium** | ADR-0008 cost 3 |
| RISK-05 | Operational endpoints are public and unauthenticated | Medium | Medium | **Medium** | ADR-0008 cost 2 |

---

## RISK-01: Deferred payments are never settled

**What worries us.** During a gateway outage, every payment is answered with `202 Accepted` and the order becomes `PAYMENT_PENDING`. The shop may ship goods for these orders, but no money has moved, and nothing in the system will ever move it: there is no reconciliation worker. On top of that, the code review for this document found two defects in `DeferredPaymentStore` and `ResilientPaymentAdapter`:

- Each retry of `PUT /orders/{id}/payment` on a `PAYMENT_PENDING` order that is deferred again stores a **new** intent with a fresh random UUID. One order can collect many intents. A naive worker that charges every stored intent would charge the customer several times.
- Cancelling a `PAYMENT_PENDING` order does not remove its intent. A worker that does not first check the order status would charge a cancelled order.
- There is no limit on the amount. A deferred order of 9,999 USD is accepted the same way as one of 5 USD.

**Why it matters.** Our top quality goal (availability during an outage) was bought with consistency. If the settlement side is missing, the availability gain turns into lost revenue later, and duplicate charges would cost far more trust than the outage itself.

**Trigger.** The gateway is degraded for more than 5 s (the breaker opens) while customers keep paying. In the S2 load test, 7,126 of 7,201 payments in one minute were deferred.

**Mitigation plan (Milestone 3).**
1. Make deferral idempotent per order: key the intent by `OrderId`, and return the existing token on a retry (ATAM trade-off 1, mitigation 2).
2. Remove or void the intent when the order is cancelled or paid.
3. Build the reconciliation worker. It runs while the circuit is CLOSED, charges each intent once, marks the order `PAID`, or cancels it after 3 failed attempts and notifies the customer. Target: every intent settled within 15 minutes of the gateway recovering.
4. Cap the exposure: defer only orders up to 250 USD. Above that, answer `503` with `Retry-After` and let the customer pay again later (ATAM trade-off 1, mitigation 1).

**Contingency until then.** After an outage, an operator lists the pending orders (`GET /api/v1/orders/{id}`, status `PAYMENT_PENDING`) and retries each payment once by hand.

## RISK-02: Data loss on a crash or restart

**What worries us.** Three things live only in the JVM heap:
- the orders (`InMemoryOrderRepository`);
- the deferred payment intents (`DeferredPaymentStore`);
- the `OrderPlaced` events waiting in the side-channel queue (up to 500).

A restart, a deployment or an `OutOfMemoryError` deletes all three. In addition, the side-channel queue rejects new events when it is full, so under overload confirmations and audit entries are dropped on purpose.

**Why it matters.** A customer could get a `201 Created` and later find no order. A deferred payment could disappear, which is RISK-01 without any trace left. The audit trail is best effort, which is not acceptable once payments are real.

**Trigger.** Any restart of the single instance: a deployment, a crash, or a host reboot.

**Mitigation plan.** Store orders in PostgreSQL behind `OrderRepository` (planned for M3). Store intents and outgoing events in the same transaction as the order change (transactional outbox, ADR-0009). Until then, the README states that orders are lost on restart.

## RISK-03: Double charge on concurrent payment

**What worries us.** `OrderApplicationService.payOrder` loads the order, checks `assertPayable()`, calls the gateway, and saves. The in-memory repository hands out the same live `Order` object to every thread and has no version check. Two `PUT .../payment` requests for the same order that arrive within the gateway's 50 ms can both pass the check and both call the gateway.

**Why it matters.** The order ends up `PAID` once, but the customer is charged twice. Refunds are manual, and the customer only notices on their bank statement.

**Trigger.** A double click on "Pay", a client retry after a network timeout, or a mobile app that repeats a request when it comes back to the foreground. The likelihood is low today because there are no real clients yet. The impact is high.

**Mitigation plan.** Send an idempotency key (the order id is enough) to the gateway so that it charges an order only once. Add a `version` column with optimistic locking in the JPA adapter, and answer `409` to the second request. Add a concurrency test that fires two payments for one order at the same time.

## RISK-04: Global rate limit starvation

**What worries us.** `CheckoutRateLimitFilter` has one bucket for everyone: 150 order placements per second for the whole instance. It does not know who is calling.

**Why it matters.** One misbehaving client (a scraper, a buggy app retrying in a loop, a bot during a sale) can take most of the 150 permits, and real customers then get `429`. In the S3 surge test, 85.3% of requests were refused. In that test all traffic came from one generator, so the refusals were fair. With a single hostile client, they would hit innocent customers.

**Trigger.** One client sending more than about 100 order requests per second.

**Mitigation plan.** Add per-client limits (per API key or IP address) in the API gateway, as sketched in [api-gateway.md](../api-gateway.md). Keep the global limit in the service as the last line of defence for the database. Expose the number of 429 responses per client as a metric, so that starvation can be seen.

## RISK-05: Unauthenticated operational endpoints

**What worries us.** `/actuator/health` (with `show-details=always`), `/actuator/circuitbreakers`, `/actuator/circuitbreakerevents`, `/actuator/ratelimiters` and `/actuator/metrics` are reachable by anyone who can reach port 8080. So is the whole REST API, which has no authentication at all.

**Why it matters.** The breaker events reveal when the payment gateway is struggling, and the metrics reveal traffic volumes. An attacker can see exactly when the service is degraded and time a load attack for that moment. Anyone can cancel any order if they know its id.

**Trigger.** The first deployment where the service can be reached from outside the developer laptop.

**Mitigation plan.** Before any shared deployment: serve the Actuator endpoints on a separate management port bound to the internal network, turn `show-details` down to `when-authorized`, and put authentication (OAuth2 resource server, checked at the gateway) in front of `/api/v1`. This is a gate for Milestone 3, not a nice-to-have.

---

## Reflection: what we would do differently

1. **Write down what we found, when we found it.** The two RISK-01 defects (duplicate intents, intents left behind after cancellation) were there since Week 11. We saw them only now, while writing the runtime view against the code. A short "known issues" line in each weekly PR would have caught them three weeks earlier.
2. **Build the storage first, not last.** Every High risk on this list comes back to "everything is in memory". We postponed PostgreSQL because the in-memory adapter made the domain easy to test, which it did. But it also hid the two hardest problems in this domain, concurrency and durability, behind a `ConcurrentHashMap`. Next time we would add a real database adapter in the same week as the hexagon. Testcontainers would keep the tests fast enough.
3. **Treat the fallback as a feature with its own lifecycle.** We designed the `202 PAYMENT_PENDING` path as the end of an availability story. It is really the start of a payment workflow (defer, settle, retry, cancel, notify), and that workflow needed its own scenario and its own ADR in Week 11, not a line in the M3 draft.
4. **Security should have had an (H, *) leaf.** Our utility tree ranked security (M, L) and tested only input validation. Unauthenticated endpoints and public breaker state (RISK-05) were never weighed against anything, because no scenario asked about them.
