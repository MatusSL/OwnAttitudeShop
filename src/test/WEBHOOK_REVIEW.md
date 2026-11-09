# Stripe webhook regression review

Production code was left unchanged for this review. The tests deliberately stay
red until the corresponding behavior is fixed.

Run with Java 21 and Docker:

```sh
./mvnw -Dtest=StripeWebhookServiceTest,OrderWebhookApplicationTest,OrderServiceIntegrationTest,StripeWebhookEndpointContractTest,StripeEventServiceTest,ProcessedStripeEventRepositoryTest test
```

Observed result: **62 tests, 43 passed, 19 failed, 0 errors, 0 skipped**.
No real Stripe API calls, hosted webhook resources, signing secrets, or application
database were used. PostgreSQL tests use disposable Testcontainers and real Flyway
migrations. The payload fixture is synthetic, based on Stripe's documented Event
and Checkout Session objects. The real Stripe SDK verifies its HMAC signatures.
This is not evidence of delivery from Stripe itself.

## Recommended fix order

1. **Cents versus euros** — 5 failing tests.
   `StripeWebhookServiceTest.convertsStripeCentsToTheSameEuroUnitAsSavedOrders`
   has four amount cases; `OrderServiceIntegrationTest.signedPaidWebhookActuallyPaysTheSavedOrder`
   checks the complete signature-to-database path. Stripe's `4980` represents
   EUR 49.80; the current mapper produces `BigDecimal("4980")`. Convert to the
   same unit as `Order.total` before passing the data to the order service.
   The fixtures are EUR; a fixed scale of 2 is not a universal currency converter.

2. **Scale-sensitive BigDecimal comparison** — 3 failing tests.
   `OrderWebhookApplicationTest.numericallyEqualAmountsAreAcceptedRegardlessOfDecimalScale`
   checks `10`, `10.0`, and `10.000` against `10.00`. These have the same monetary
   value, but `BigDecimal.equals()` considers scale. Compare their numeric values.
   This is a distinct issue from converting cents to euros.

3. **Verification failures are acknowledged and permanently consume events** —
   7 failing tests across the unit and PostgreSQL suites.
   `mismatchedPaymentMustFailRatherThanReturnSuccess` covers amount, session,
   and currency mismatches. `rejectedPaymentMustNotPermanentlyConsumeEvent`
   verifies those same cases leave no committed successful event claim.
   `webhookArrivingBeforeSessionAttachmentCanSucceedOnRedelivery` reproduces
   a timing issue: an event arrives before its session ID is saved, is rejected,
   and later redelivery must still be able to pay the order.

   Currently, `applyPaidCheckout()` claims the event and then returns normally
   when verification fails. A normal return commits the transaction, including
   the claim. `@Transactional` rolls back on an appropriate exception, not on
   the programmer deciding that verification failed. Do not record the event
   as successfully processed when the required state transition did not happen.
   A durable failure/reconciliation design would also be possible, but it must
   distinguish failure from successful processing; the current table does not.

4. **Wrong JSON exception import** — 1 failing test.
   `StripeWebhookServiceTest.signedMalformedJsonReturnsBadRequestRatherThanGsonException`
   signs a malformed JSON body correctly, so the test reaches JSON parsing.
   Stripe's Java SDK throws a Gson parsing exception; the service currently
   catches Spring Boot's unrelated `JsonParseException`. The expected public
   result is a bad-request exception, rather than leaking the parser failure.

5. **Already-paid order is applied again** — 1 failing test.
   `OrderWebhookApplicationTest.laterEventForAlreadyPaidOrderDoesNotApplyTheTransitionAgain`
   uses a different event ID for an already-paid order. Different Stripe events
   can describe the same payment. Currently this causes another save; there is
   no fulfillment side effect yet. Add the state guard before introducing stock
   deduction or other actions that must happen only once. This test does not
   claim the current code charges the customer twice.

## Unfinished HTTP wiring, not completed-handler regressions

Two acceptance tests in `StripeWebhookEndpointContractTest` are intentionally red:

- `stripeCanReachWebhookWithoutCustomerJwt`: POST `/api/v1/webhooks/stripe`
  returns 403 under the actual SecurityConfig instead of reaching a handler.
- `webhookPostRouteExistsAndPreservesRawBodyAndSignature`: an authenticated POST
  reaches MVC but gets 500 because no webhook controller route is implemented.

These tests expect a controller with `Webhook` in its name (matching the planned
StripeWebhookController), discovered by the MVC slice. The webhook service is
mocked only in this endpoint suite; signature verification is exercised by the
service and PostgreSQL tests. A future controller should accept raw body text and
the signature header, call the service, and acknowledge success. Permit only the
intended webhook POST route; checkout must still require customer authentication.

## Passing controls

The tests also verify rejection of bad, expired, wrong-secret, and body-tampered
signatures; ignoring unpaid/unrelated events; safe failure on incompatible API
versions and unexpected object types; forwarding both supported paid event types;
propagating database errors; and event claim uniqueness, concurrency, and rollback.
Existing PostgreSQL order creation, pagination, migration, and retry tests passed.

Sources:
- https://docs.stripe.com/webhooks
- https://docs.stripe.com/api/events/object
- https://docs.stripe.com/api/checkout/sessions/object
- https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/math/BigDecimal.html
