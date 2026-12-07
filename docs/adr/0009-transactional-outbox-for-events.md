# ADR-0009: Transactional Outbox for Events

## Status

Proposed (2026-12-07). **Open question, not decided.** It will be decided in Milestone 3, once the PostgreSQL adapter for `OrderRepository` exists and we know who will run a message broker.

Would build on [ADR-0007](0007-monolith-to-distributed-slice.md) (asynchronous side-channel) and [ADR-0008](0008-payment-resilience-and-load-shedding.md) (deferred payment intents). It would not supersede them.

## Context

Two things the business cares about are only in memory today and can be lost (RISK-01 and RISK-02 in [risks.md](../arc42/risks.md)):

- **Domain events.** `OrderPlaced` and `OrderCancelled` are published in-process after `save`, then handed to a bounded `@Async` queue (500 entries). The event is lost if the process stops between the save and the hand-off, or while it waits in the queue, and it is dropped on purpose when the queue is full.
- **Deferred payment intents.** `DeferredPaymentStore` is a `ConcurrentHashMap`. A restart during or after a gateway outage deletes every intent, and the orders stay `PAYMENT_PENDING` with nothing left to settle them.

Both problems have the same shape: a state change in `order_db` and a message about it must succeed or fail **together**. A database transaction cannot include a message broker, and a two-phase commit across them is not supported by the brokers we would consider.

The usual answer is a **transactional outbox**: write the event (or intent) into an `outbox` table in the same transaction as the order, and let a separate relay publish it afterwards. What is open is **how the relay works**.

## Options under consideration

### Option A: polling relay inside the Order Service

A Spring `@Scheduled` job reads unpublished outbox rows every second (`SELECT ... FOR UPDATE SKIP LOCKED`), publishes them, and marks them as sent. The reconciliation worker for deferred payments (RISK-01) would be a second job of the same kind.

- For: no new infrastructure besides the broker. Easy to test with Testcontainers. Fits a solo developer.
- Against: polling adds load and up to one second of delay. With two replicas, the jobs must not publish the same row twice (row locks or a leader election). Delivery is at least once, so every consumer must be idempotent.

### Option B: change data capture with Debezium and Kafka

Debezium reads the PostgreSQL write-ahead log and streams every new outbox row to Kafka. The Order Service only writes rows.

- For: no polling, low delay, no publishing code in the service, and the event order follows the commit order.
- Against: Kafka, Kafka Connect and Debezium are three more systems to run, monitor and upgrade. Logical replication must be enabled on the managed database. This is far more operations than a one-person team can carry, and much more than the current load (at most 150 orders/s by design) needs.

### Option C: no outbox, publish to the broker after commit and accept the loss window

- For: the least work.
- Against: it keeps RISK-02 open for events and does nothing for deferred intents. It is listed only to show what we are comparing against.

## What would decide it

1. **Who runs the broker.** If the platform team offers a managed Kafka with Connect, Option B becomes cheap for us. If we have to run it ourselves, Option A.
2. **Measured relay delay in Option A.** If the polling relay keeps p95 delay under 2 s at 150 events/s against PostgreSQL, Option A is enough for confirmations and audit.
3. **Number of consumers.** ADR-0007 says to extract Notification when a second producer needs it. Several producers and consumers would favour Kafka and Option B.

Current leaning: **Option A** for Milestone 3, with the outbox table designed so that Debezium can read it later without a schema change.

## Consequences (expected, for either outbox option)

Benefits:

- No order change without its event, and no deferred intent lost on restart, which closes most of RISK-02 and gives RISK-01's reconciliation worker a durable list to work from.

Operational costs:

1. **At-least-once delivery.** The relay can publish a row twice (crash after publishing, before marking). Every consumer needs an idempotency check on the event id, and the payment worker must never charge an intent twice.
2. **A growing table.** Sent rows must be deleted or archived by a scheduled job, or the outbox table grows without limit.
3. **Delay.** Confirmations arrive up to the relay interval later than they do today.
4. **Schema as contract.** The outbox payload becomes a published event schema, versioned like the REST API.
