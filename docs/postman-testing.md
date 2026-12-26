# Testing the API with Postman

## Local setup

The local `.env` enables the evaluation-actor endpoint so Postman can obtain test actors and JWTs. Keep `EVAL_ENABLED=false` in deployment settings; never deploy the local `.env`.

The configured database is Supabase, so test requests create persistent actors, orders, offers, locations, and payment-event records there. Use a separate Supabase project for test data if you need to keep production data clean.

Load `.env` and start the app from the project root in PowerShell:

```powershell
Get-Content .env | ForEach-Object {
    if ($_ -notmatch '^\s*(#|$)') {
        $name, $value = $_ -split '=', 2
        [Environment]::SetEnvironmentVariable($name.Trim(), $value.Trim(), 'Process')
    }
}
.\mvnw.cmd spring-boot:run
```

## Import and run

1. In Postman, import `postman/Tomato Live Local.postman_collection.json`.
2. Leave `baseUrl` as `http://localhost:8080` unless the app uses another port.
3. Run requests **1-12 in order**, then **14 - Health check**. The collection stores actor IDs, JWTs, order ID, and offer ID after the corresponding requests.
4. Before **4 - Simulate payment webhook**, create/select a Postman environment and set `paymentWebhookSecret` to exactly the same value as the local `PAYMENT_WEBHOOK_SECRET`. Keep this variable local and do not export or share it.
5. Run **13 - Track order (SSE; run separately)** manually. It intentionally holds the connection open.

The order workflow is: create actors → update rider location → create order → simulate payment → restaurant accepts and marks ready → rider views and accepts offer → rider marks picked up and delivered.

## Notes

- The test-actor endpoint is public only while `EVAL_ENABLED=true`; never enable it on a public deployment.
- If a newly created order has no rider offer, update the rider location again and retry the offers request. Dispatch only offers to recently active riders near pickup.
- The payment request generates the HMAC header format implemented by this app. It tests this app's webhook handler; it does not connect a real payment provider.
- To start a fresh order flow, run **1 - Create test actors** again, then continue in order.
