# Checkout test simulation

The local Stripe mock models only session creation, repeated idempotent requests,
and two error responses. It is based on `specs/stripe-checkout-test.yaml`, a narrow
subset of the official Stripe session and idempotency documentation linked there.
An owner-published mock was not used; this fixture is intentionally local and synthetic.
It never forwards requests to Stripe and uses no real API keys.

Start it in one terminal (Postman CLI 1.70+):

```sh
postman simulation run postman/simulations/stripe-checkout-test.sim.yaml --port 4900 --output ndjson
```

In another terminal, use Java 21 and run the focused tests:

```sh
./mvnw -Dtest=StripePaymentServiceTest,StripeCheckoutHttpTest,OrderServiceTest,OrderServiceIntegrationTest,CheckoutControllerTest,OrderControllerTest -Dstripe.simulation.url=http://127.0.0.1:4900/stripe test
```

`OrderServiceIntegrationTest` uses an isolated PostgreSQL 17 Testcontainer and real
Flyway migrations. Docker is required; the class is skipped when Docker is unavailable.
It never connects to the application's configured database.

Without a simulation, omit `stripe.simulation.url`; the five SDK HTTP tests skip.
The unit and controller tests require neither PostgreSQL nor the simulation.
Stop the simulation with Ctrl-C after testing. Its log contains synthetic requests;
do not commit runtime logs.

The mock validates required fields and keeps an in-memory mapping of idempotency
keys to request bodies and sessions. Different bodies with the same key return 400.
For deterministic error testing only, order IDs ending in `000000000400` or
`000000000503` select 400 and 503 responses. This selection convention is a test
fixture, not behavior implemented by Stripe. State resets when the mock restarts.
The fixture does not model webhooks, key expiry, concurrent Stripe request conflicts,
or Stripe's complete validation rules.

Controller tests use Spring's MVC test security setup and an authenticated `User`
principal; they do not prove JWT verification or the production security filter chain.
Database tests exercise the real order service transaction proxies, uniqueness,
rollback, snapshot loading, filtering, pagination, and simultaneous requests.
