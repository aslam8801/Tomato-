# Tomato Live

Tomato Live is a Spring Boot REST API for a food-delivery order workflow. It persists actors, orders, rider locations, dispatch offers, idempotency keys, and payment webhook events in PostgreSQL. Orders can be tracked through Server-Sent Events (SSE).

> **Project status:** This is a competition/demo backend, not a complete production marketplace. Evaluation actors provide test JWTs, but there is no customer/restaurant/rider registration or login flow. Payment webhooks use an HMAC test contract; no payment provider is integrated. Do not enable evaluation actors on a public deployment.

## Features

- Create and retrieve delivery orders
- Enforce order status transitions and actor ownership
- Dispatch ready orders to a nearby, available rider
- Respect rider capacity measured in order items
- Accept an offer and assign a rider
- Store the rider's latest location
- Stream order updates using SSE
- Process signed, idempotent payment events
- Provide simple order support responses
- Use Flyway to migrate the PostgreSQL schema

## Technology

- Java 25
- Spring Boot 4.1.4
- Maven Wrapper
- Spring MVC, Spring Security, Spring Data JPA
- PostgreSQL, Flyway
- Supabase PostgreSQL is supported
- H2 is used for automated tests

Redis is an optional dependency in the build but is not currently used by the service; it is not required to run the app.

## Run locally

Run all commands from the **project root** (the directory containing `pom.xml`, `mvnw.cmd`, and `.env.example`), not from `src`.

1. Copy the environment template and edit it:

   ```powershell
   Copy-Item .env.example .env
   notepad .env
   ```

2. Set `DB_URL`, `DB_USERNAME`, and `DB_PASSWORD` to your PostgreSQL/Supabase connection values. Use the JDBC format:

   ```dotenv
   DB_URL=jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require
   DB_USERNAME=postgres.<project-ref>
   DB_PASSWORD=<database-password>
   ```

   For an IPv4 network, use Supabase's **session pooler** host, port `5432`, and project-specific username. Use the direct connection if your runtime network supports IPv6. Do not use the transaction pooler for this app.

3. For local Postman tests only, set `EVAL_ENABLED=true`. Keep it `false` in Render or any public environment. Set `JWT_SECRET` to a stable, random secret; without it, the app creates an ephemeral JWT key and tokens stop working after restart. Set `PAYMENT_WEBHOOK_SECRET` to a local test secret for the simulated webhook.

4. Load `.env` into the current PowerShell process and run the app:

   ```powershell
   Get-Content .env | ForEach-Object {
       if ($_ -notmatch '^\s*(#|$)') {
           $name, $value = $_ -split '=', 2
           [Environment]::SetEnvironmentVariable($name.Trim(), $value.Trim(), 'Process')
       }
   }
   .\mvnw.cmd spring-boot:run
   ```

   Spring Boot does not load `.env` automatically. Keep the same terminal open while the app is running.

On startup, Flyway applies the versioned SQL migrations in `src/main/resources/db/migration`; Hibernate validates the resulting schema. Do not edit an applied migration—add a new versioned migration instead.

### Test

```powershell
.\mvnw.cmd clean test
```

Tests use the `test` profile and an in-memory H2 database; they do not write to Supabase.

## API

Base URL for local use: `http://localhost:8080`

Protected endpoints use `Authorization: Bearer <token>`. For local testing, obtain role-specific tokens from `POST /api/eval/actors`. The endpoint is disabled when `EVAL_ENABLED=false`.

Coordinates must have latitude in `[-90, 90]` and longitude in `[-180, 180]`. Error responses generally contain `error`, `message`, `path`, and `timestamp`.

| Method and path | Access | Request data | Response |
| --- | --- | --- | --- |
| `POST /api/eval/actors` | Public, local testing only | Positive `riders`, `restaurants`, `customers`, a `near` coordinate pair, and positive `rider_capacity` | Arrays of actors with `id` and JWT `token`; riders also have `capacity` |
| `POST /api/orders` | Customer JWT | `restaurant_id`, positive `total`, `dropoff`; optional `pickup`, optional nonnegative `item_count`. Requires `Idempotency-Key` header | `201`; order object, initially `PENDING_PAYMENT` |
| `POST /api/payments/webhook` | Public route; valid HMAC required | Payment event JSON described below and `X-Signature` header | Receipt with `status` (`processed`, `duplicate`, or `ignored`) and `order_id` |
| `POST /api/orders/{id}/status` | Related customer, restaurant, rider, or admin according to transition | `{ "status": "..." }` | Updated order object |
| `GET /api/orders/{id}` | Customer, restaurant, assigned rider, or admin for that order | No body | Order object, including status and ETA when available |
| `GET /api/orders/{id}/track` | Same order access rules | No body; `Accept: text/event-stream` | SSE `order_update` events; the connection remains open |
| `POST /api/riders/{id}/location` | That rider's JWT; path ID must match token ID | `lat`, `lng`; optional ISO-8601 `timestamp` | Rider ID and saved coordinates/timestamp |
| `GET /api/riders/{id}/offers` | That rider's JWT; path ID must match token ID | No body | `{ "offers": [{ "offer_id": "...", "order_id": "..." }] }` |
| `POST /api/riders/{id}/offers/{offerId}/accept` | Rider owning the offer | No body | Updated order after successful assignment |
| `POST /api/support/ask` | Customer or admin; customer must have access to the order | `question` and `order_id` (can be omitted to request an order ID) | `answer`, `order_id`, and `tool_calls` |
| `GET /actuator/health` | Public | No body | Health status, normally `{ "status": "UP" }` |

### Request examples

Create evaluation actors (local testing only):

```json
{
  "riders": 1,
  "restaurants": 1,
  "customers": 1,
  "near": { "lat": 40.7128, "lng": -74.0060 },
  "rider_capacity": 10
}
```

Create an order (use the restaurant ID returned above and a customer JWT):

```http
POST /api/orders
Authorization: Bearer <customer-token>
Idempotency-Key: <unique-request-key>
Content-Type: application/json
```

```json
{
  "restaurant_id": "<restaurant-id>",
  "total": 18.50,
  "dropoff": { "lat": 40.7150, "lng": -74.0030 },
  "item_count": 1
}
```

The response contains `id`, `status`, `total`, customer/restaurant/rider IDs, pickup/dropoff coordinates, timestamps, and `eta_seconds`.

Update rider location:

```json
{
  "lat": 40.7128,
  "lng": -74.0060,
  "timestamp": "2026-12-27T03:00:00Z"
}
```

Move an order to a new status:

```json
{ "status": "ACCEPTED" }
```

Valid statuses are `PENDING_PAYMENT`, `PLACED`, `ACCEPTED`, `READY`, `PICKED_UP`, `DELIVERED`, and `CANCELLED`. Normal flow:

1. New order: `PENDING_PAYMENT`.
2. Valid `payment.succeeded` webhook: `PLACED`.
3. Restaurant: `ACCEPTED`, then `READY`.
4. Rider receives and accepts an offer, then sets `PICKED_UP` and `DELIVERED`.

The payment webhook JSON is:

```json
{
  "id": "unique-event-id",
  "type": "payment.succeeded",
  "data": { "order_id": "<order-id>", "amount": 18.50 }
}
```

`X-Signature` must be `t=<unix-seconds>,v1=<hex-hmac>`, where the HMAC-SHA256 is calculated over `<unix-seconds>.<exact-raw-request-body>` using `PAYMENT_WEBHOOK_SECRET`. The timestamp must be within five minutes. The Postman collection includes a script that generates this signature.

## Database

PostgreSQL is the persistent store. `spring.jpa.hibernate.ddl-auto=validate` means Hibernate validates the schema; Flyway owns schema creation and changes.

| Table | Stored data |
| --- | --- |
| `actors` | Actor role, rider capacity, and restaurant coordinates |
| `tomato_orders` | Customer/restaurant/rider references, order items, total, coordinates, status, timestamps |
| `rider_locations` | The latest location for each rider (not a location history) |
| `dispatch_offers` | Rider offers and expiration/active state |
| `idempotency_keys` | Customer request keys mapped to created orders |
| `processed_payment_events` | Processed webhook event IDs and results |
| `flyway_schema_history` | Applied database migration versions |

The first migration is `V1__create_persistent_order_state.sql`. SSE subscriptions are held in the app process and are not stored in PostgreSQL; clients should reconnect after a restart.

For database connection help, see [docs/database-setup.md](docs/database-setup.md).

## Postman

Import [`postman/Tomato Live Local.postman_collection.json`](postman/Tomato%20Live%20Local.postman_collection.json) and follow [docs/postman-testing.md](docs/postman-testing.md). The collection creates persistent test data in the configured database. Prefer a separate Supabase test project if you need to protect production data.

## Deploy to Render

The root `Dockerfile` builds and tests the app with Java 25 and runs it as a non-root user. To deploy:

1. Push the project to a Git repository.
2. In Render, create a **Web Service** connected to that repository and choose **Docker** runtime, using the root `Dockerfile`.
3. Add environment variables in Render's Environment settings; do **not** upload `.env`:
   - `DB_URL`: Supabase JDBC URL, preferably the session pooler on port `5432` for IPv4.
   - `DB_USERNAME`, `DB_PASSWORD`: Supabase database credentials.
   - `JWT_SECRET`: stable, random secret of at least 32 bytes.
   - `PAYMENT_WEBHOOK_SECRET`: real provider signing secret when a provider is integrated; otherwise do not accept live payment webhooks.
   - `EVAL_ENABLED=false`.
   - `SPRINGDOC_SWAGGER_UI_ENABLED=false` and `SPRINGDOC_API_DOCS_ENABLED=false` if API documentation should not be public.
4. Set Render's health check path to `/actuator/health`.
5. Deploy and check the service logs. Flyway applies pending migrations on startup.

**Production gaps to resolve before real customers or payments:** the app has no real account registration/login or identity-provider integration; evaluation actors are for demos only. A payment provider must be integrated and its signature format tested. SSE subscriptions are in-memory, so multi-instance deployments need shared event delivery or another scaling strategy. Back up the database and test restoration before launch.

## Git and secrets

Commit `.env.example`, source code, the Maven Wrapper, migrations, Dockerfile, `.dockerignore`, README, docs, and the Postman collection. Do not commit `.env`, passwords, signing secrets, build output, local IDE files, or generated modernization artifacts. `.gitignore` excludes these local/generated files; review `git status` before pushing.
