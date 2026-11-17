# Guest checkout

`POST /api/v1/checkout/guest` requires no login. Send a fresh random UUID in the
`Idempotency-Key` header and product IDs with quantities in the JSON body:

```http
POST /api/v1/checkout/guest
Content-Type: application/json
Idempotency-Key: 7a6f72c8-b340-43a1-acd5-939416c2c662

{
  "items": [
    { "productId": "9ed9ff82-e7ea-4be4-80cf-bdc43256cbd6", "quantity": 2 }
  ]
}
```

Success returns the Stripe URL using the existing API envelope:

```json
{"data":"https://checkout.stripe.com/...","message":"checkout session created"}
```

Frontend integration:

- Keep guest items in localStorage. No database cart is created for guests.
- Save the UUID with the checkout attempt and reuse it for retries, including
  network errors. Treat it as private: possession allows retrying that checkout.
- Use a new UUID when starting an attempt with changed items. Reusing a key with
  different items returns 409. Item order and splitting a quantity across duplicate
  IDs do not change the logical request.
- Redirect to the returned URL. The redirect back from Stripe is not proof of
  payment; the signed webhook finalizes the order.
- The authenticated `POST /api/v1/checkout` endpoint still checks out the user's
  persisted active cart. Calling `/checkout/guest` always creates an unowned order,
  even if the caller supplies a JWT.

## Validation and concurrency

Requests accept 1–100 item entries, each with an integer quantity of 1–999.
Duplicate product IDs are combined, with a maximum combined quantity of 999.
Prices, product names, totals, and stock come from the database. Missing products
and malformed input return 400; unavailable stock, changed payloads with an old
key, and completed/cancelled attempts return 409.

A PostgreSQL transaction-scoped advisory lock serializes guest requests with the
same key, and a partial unique index independently enforces guest key uniqueness.
Product rows are locked in database UUID order; snapshots, stock deductions, and
order insertion commit together. Authenticated and guest buyers lock the same
product rows. No database transaction stays open during a Stripe network call.

Stripe creation uses the saved order ID as its idempotency key. Retries retrieve
an attached session rather than create a replacement. An expired/completed session
is rejected. Unattached orders older than 23 hours are rejected to avoid recreating
a payment session after Stripe's idempotency retention window.

Stripe timeouts preserve stock because a session may already exist. Retry the
same attempt to attach that session. Signed expiry/failure webhooks release stock
exactly once. If a request never reaches Stripe and is never retried, there is no
Stripe expiry event: automatic reconciliation of such orphan reservations is not
implemented; those orders require operational reconciliation before releasing stock.

## Stripe configuration

Both checkout paths now collect shipping addresses and phone numbers; Stripe
collects the customer email. `STRIPE_SHIPPING_COUNTRIES` configures comma-separated
uppercase ISO country codes (default `SK`). No shipping fee or tax is added by
this change. Configure the existing Stripe API key, webhook secret, success URL,
and cancel URL for your deployment.

Subscribe the webhook endpoint to `checkout.session.completed`,
`checkout.session.async_payment_succeeded`, `checkout.session.async_payment_failed`,
and `checkout.session.expired`. The existing webhook flow verifies session ID,
amount, and currency before updating customer details and payment status.

## Verification

Run `./mvnw test` with Java 21 and Docker available. Integration tests apply real
Flyway migrations to PostgreSQL containers; only Stripe is mocked. Tests cover
same-key races, different buyers competing for the last item, authenticated versus
guest contention, two authenticated buyers, reversed multi-product requests,
rollback, conflicting payloads, timeout retries, and duplicate/concurrent webhooks.
