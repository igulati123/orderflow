# Design notes

## What is committed together?

```mermaid
erDiagram
  ACCOUNTS ||--o{ CART : owns
  PRODUCTS ||--o{ CART : references
  ACCOUNTS ||--o{ ORDERS : places
  ORDERS ||--|{ LINES : contains
  PRODUCTS ||--o{ LINES : identifies
  ORDERS ||--o| OUTBOX : schedules
  ORDERS ||--o| PAYMENTS : settles
```

[Flyway schema](../src/main/resources/db/migration/V1__shop.sql) · [Checkout](../src/main/java/shop/Orders.java) · [Relay and consumer](../src/main/java/shop/Messaging.java)

Cart rows are unique by buyer and product. A cart holds quantities only. Checkout reads current prices in integer USD cents and copies them into immutable order lines. A price change between review and submission applies at checkout. A real store should require the customer to reconfirm a changed quote.

PostgreSQL runs at READ COMMITTED. Cart writes and checkout lock the buyer first. A repeat request waits, then sees the committed order for that buyer and UUID. Another mode with the same UUID returns 409. A new purchase needs a fresh UUID, even if the cart contents match. The browser keeps the current key across submission retries in memory. A reload loses the key, so check history before rebuilding a cart after a network interruption.

The transaction locks product rows in ascending ID order. Two buyers can run concurrently for disjoint products. Buyers for the last unit serialize and the loser sees the updated quantity. A conflict rolls back earlier deductions, the new order and its lines. A nonnegative stock constraint adds a final guard. Admin edits compare the previously displayed quantity with the current one, but simultaneous metadata edits remain last writer wins.

Stock is available-to-sell. A PENDING order already holds its units. The same transaction clears the cart and writes a due event. The worker locks the order and records one payment per order. A decline restores units once. Cancellation uses a conditional update, so it cannot return units after the worker wins. Releases follow the same product lock order as checkout.

```mermaid
stateDiagram-v2
  [*] --> PENDING
  PENDING --> PAID: accepted
  PENDING --> FAILED: declined, release
  PENDING --> CANCELLED: buyer cancels, release
  PAID --> SHIPPED: admin
  SHIPPED --> DELIVERED: admin
```

## Why keep a database outbox?

Publishing inside checkout before commit could send a message for a rolled-back order. Publishing after commit without durable intent could lose the message on a crash. A relay polls every 300 ms, locks due rows with SKIP LOCKED and waits for RabbitMQ confirms before deleting them. A crash after publish can deliver the event twice. The pending-state check and payment primary key protect the business effect. This is at-least-once delivery with a provisioned durable queue, persistent broker volume and eventual service recovery. It does not guarantee exactly-once delivery or tolerate destruction of the broker volume. Publisher confirms alone do not detect a manually removed routing destination.

| Checkout simulation | What to observe |
| --- | --- |
| SUCCESS | A pending order becomes paid. |
| FAIL | A declined payment returns stock. |
| DELAY | The event is due after 20 seconds. Cancel before then to release stock. |
| DUPLICATE | Two sends share one order ID. The second consumer skips a settled order. |
| RETRY | The first attempt times out. The next succeeds. |
| DEAD | Three failed attempts with 0.5 s and 1 s backoff route to payments.dead. |

Inspect queues with `docker compose exec mq rabbitmqctl list_queues name messages`. For DEAD, cancel the pending order as its buyer and place a fresh successful order. The dead letter remains for inspection. There is no automatic reservation expiry or dead-letter replay. Investigate stuck orders before any manual intervention. Match the checkout response X-Request-ID to the trace in structured worker logs. Counters measure attempts before commit, so reconcile money and stock from PostgreSQL.

## Read path and security

Only the unfiltered newest page uses Redis. A generation counter advances after committed writes. Older in-flight reads can populate only the prior generation. Pages expire in 30 seconds. Redis outages fall back to PostgreSQL and missed invalidations may leave stale display data briefly after recovery. Details, carts and stock decisions use PostgreSQL. Search uses parameters and a fixed sort allowlist. Pages are bounded, with an indexed buyer history and a single query per list. Substring scans and offset pagination would need revisiting for a large catalog.

Spring Security verifies one-hour signed JWTs. The API derives ownership from the token subject. Registration always creates customers. BCrypt stores password hashes and the browser holds tokens in memory. The UI proxies same-origin requests without session cookies or permissive CORS. Compose binds host ports to loopback. Keep the random .env private. Metrics, API docs, the anonymous Grafana viewer and payment fault controls are for a trusted local demo only. The admin seed runs on first setup. Replacing environment values does not rotate existing database credentials.

For an internet deployment, add TLS, secret rotation, login throttling, token revocation, isolated monitoring, restricted simulation controls, backups and broker redundancy. There is no real gateway, refund handling, shipping integration or email verification. Never enter card information.
