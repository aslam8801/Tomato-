# Database setup

The application uses PostgreSQL through Spring Data JPA. Flyway applies SQL migrations at startup, and Hibernate validates the resulting schema.

## Supabase PostgreSQL

The project root is where `.env` belongs. Copy the committed template and replace its placeholders:

```powershell
Copy-Item .env.example .env
notepad .env
```

`.env.example` is only a template. Spring Boot does not load `.env` files by itself. To load a simple `KEY=value` `.env` in the current PowerShell session, run this from the project root:

```powershell
Get-Content .env | ForEach-Object {
    if ($_ -notmatch '^\s*(#|$)') {
        $name, $value = $_ -split '=', 2
        [Environment]::SetEnvironmentVariable($name.Trim(), $value.Trim(), 'Process')
    }
}
.\mvnw.cmd spring-boot:run
```

This loads secrets into the current terminal process without printing them. `.env` is ignored by Git; never commit it. For deployment, configure the same variables in the hosting platform's environment/secret settings. Do not deploy `.env.example` as a source of real credentials.

The app reads these variables:

- `DB_URL`: JDBC URL. For the session pooler, use `jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require`
- `DB_USERNAME`: the database username shown in the Supabase connection details
- `DB_PASSWORD`: the database password; keep it out of source control and rotate it if exposed
- `JWT_SECRET`: a stable signing secret so issued bearer tokens remain valid across application restarts
- `PAYMENT_WEBHOOK_SECRET`: the payment provider's webhook signing secret

For an IPv4 network, use Supabase's **Session pooler** details (host, port `5432`, and project-specific username) in the JDBC format above. Use **Direct** if the runtime network supports IPv6. Avoid the transaction pooler for this app. The Supabase publishable API key is not a PostgreSQL password and is not used by this server-side JDBC connection.

After loading or setting the variables, start the application from the project root:

```powershell
.\mvnw.cmd spring-boot:run
```

Flyway applies `src/main/resources/db/migration/V1__create_persistent_order_state.sql` automatically. It creates tables for actors, orders, rider locations, dispatch offers, idempotency keys, and processed payment events. Do not edit a migration after it has been applied to a shared database; add a new versioned migration for later schema changes.

The test profile uses H2 and runs the same Flyway migration:

```powershell
.\mvnw.cmd test
```

## Current persistence scope

The existing API's actor seeding, orders, latest rider locations, dispatch offers, order idempotency, and payment-event deduplication are stored in PostgreSQL. SSE connections remain process-local and are recreated by clients after reconnecting. The project still has no public actor-registration/authentication endpoint; evaluation actors are created only when `EVAL_ENABLED=true`.
