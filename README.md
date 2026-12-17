# OrderFlow

A full-stack store built around one question. What happens when 100 customers try to buy the last 10 units?

In a [GitHub Actions test](docs/benchmarks.md), **10 orders reached paid status, 90 checkouts returned stock conflicts and zero units were oversold**. Twelve simultaneous submissions with one idempotency key produced one order and one simulated payment.

[Verification runs](https://github.com/igulati123/orderflow/actions/workflows/check.yml) · [Test results](docs/benchmarks.md) · [Design and data model](docs/design.md) · [API](docs/api.md)

![OrderFlow storefront with stock availability and prices](docs/results/store.png)

## Try it locally

Install Docker Desktop with Linux containers, Git and Node.js 22 or newer. Start Docker Desktop, then run in PowerShell or a terminal.

```sh
git clone https://github.com/igulati123/orderflow.git
cd orderflow
node init.mjs
docker compose up -d --build
```

Run the initializer only once. It generates random local credentials and refuses to overwrite an existing `.env`. Wait for [API health](http://localhost:8080/actuator/health) to report UP before opening the [store](http://localhost:3000). The first build downloads the images and dependencies.

| Account | Email | Password in local .env |
| --- | --- | --- |
| Customer | customer@shop.test | CUSTOMER_KEY |
| Administrator | admin@shop.test | ADMIN_KEY |

1. Sign in as the customer or create an account. Search for a camera, add it to the cart and choose **Checkout**. Leave the simulation on SUCCESS.
2. Open **Orders** to track the purchase. Try FAIL to see stock return or DELAY for a cancellation window. Payments are simulated. No card or paid service is required.
3. In a separate browser window, sign in as the administrator. Ship and deliver a paid order under **Operations**. Change stock or create a product under **Inventory**.

![Operations console](docs/results/admin.png)

[Customer receipt](docs/results/receipt.png) · [Mobile inventory](docs/results/mobile.png) · [Grafana under test traffic](docs/results/metrics.png)

Start optional monitoring with `docker compose --profile metrics up -d`. Open [Grafana](http://localhost:3001/d/orderflow/orderflow-operations) or [Prometheus](http://localhost:9090). Stop everything with `docker compose --profile metrics down`. The database and broker volumes persist. To troubleshoot startup, run `docker compose logs api worker`.

## How checkout works

```mermaid
flowchart LR
  UI[React + TypeScript / nginx] -->|REST and polling| API[Spring Boot API]
  API -->|catalog reads| R[(Redis)]
  API -->|cart, reservations, outbox| DB[(PostgreSQL)]
  DB -->|due events| Relay[Outbox relay in API]
  Relay -->|publisher confirm| Q[RabbitMQ]
  Q --> W[Payment worker]
  W -->|settle or release| DB
  W -->|invalidate| R
  Q -->|exhausted retries| DLQ[Dead letters]
  P[Prometheus] --> API
  P --> W
  G[Grafana] --> P
```

- **Checkout** locks the buyer and product rows, validates current stock, snapshots prices and writes an outbox event in the same transaction.
- **Payment** runs in a separate JVM. The worker retries transient failures and checks the order state under lock before applying a payment. Duplicate deliveries are expected.
- **Fulfillment** allows only paid orders to ship. Customers can cancel pending purchases. A decline or cancellation releases the reservation.
- **Catalog** caches the default page for 30 seconds. The database remains authoritative for checkout.

One Java 21 codebase runs as an API and a worker. Spring JDBC keeps the PostgreSQL lock order explicit. Flyway manages the schema. Spring Security verifies expiring JWTs, and admin routes require an admin scope. See the [state machine, ER diagram and limitations](docs/design.md).

## Verification

[CI](.github/workflows/check.yml) runs Maven, JUnit, Mockito, TypeScript, Vitest, React Testing Library and a production dependency audit. Playwright drives the built UI against real services. A [Python harness](tests/commerce.py) checks concurrent purchases, duplicate events, retries, authorization, Redis downtime and catalog latency at 10 to 200 clients. JaCoCo merges unit and running JVM coverage.

Use the [benchmark report](docs/benchmarks.md) for timings, environment details and reproduction instructions. These short synthetic runs measure a local network on a hosted runner. They do not establish production capacity.

**Local demo only.** Keep ports on loopback. The simulation controls, anonymous monitoring and API docs are meant for a trusted machine. Stuck reservations require manual cancellation. Refreshing the browser clears the login token.

[MIT license](LICENSE)
