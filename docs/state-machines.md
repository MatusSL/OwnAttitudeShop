# State machines

Every place where the app's behaviour depends on "what state is this in". The
two persisted lifecycles (order, cart) declare their legal transitions on the
enum (`OrderStatus.canTransitionTo`, `CartStatus.canTransitionTo`), and
`StatusTransitionTest` pins the full tables. Change the enum, the test, and this
page together.

## Persisted (database)

### 1. Order — `OrderStatus`, `orders.status`

```
                ┌─ checkout.session.completed / async_payment_succeeded ─▶ PAID       (terminal)
PENDING_PAYMENT ┤
                └─ checkout.session.expired / async_payment_failed ──────▶ CANCELLED  (terminal)
```

| Transition | Where | Side effects (same transaction) |
|---|---|---|
| created as `PENDING_PAYMENT` | `OrderService.createPendingCartOrder`, `GuestOrderService.findOrCreate` | stock reserved; account cart frozen |
| → `PAID` | `OrderService.applyPaidCheckout` | buyer/shipping copied from Stripe; cart → `CHECKED_OUT` |
| → `CANCELLED` | `OrderService.applyUnsuccessfulCheckout` | buyer/shipping copied; stock restored; cart → `ACTIVE` or `ABANDONED` |
| same status again | both apply methods | no-op (duplicate webhook) |
| anything else | both apply methods | `IllegalStateException` → `WebhookException` → HTTP 500 → event claim rolled back → Stripe retries |

The last row is an **unnamed "needs reconciliation" state**: e.g. a paid event for
an already-cancelled order is retried by Stripe until it gives up and is visible
only in logs.

Orthogonal sub-state on a `PENDING_PAYMENT` order, derived rather than stored:

```
no session ──Stripe create + attach──▶ session attached ──(Stripe: open → complete | expired)
     │
     └── createdAt older than 23h ──▶ retry window closed (409, never recreate a session)
```

Guards: `OrderService.attachPaymentSessionId` (never re-attach a different
session), `StripePaymentService.getSession` (attached session must be `open`;
`orderIsExpired`). An order whose session was never created and is never retried
keeps its stock reserved forever (documented in `guest-checkout.md`).

### 2. Cart — `CartStatus`, `carts.status`

```
ACTIVE ──checkout──▶ CHECKOUT_PENDING ──order PAID──▶ CHECKED_OUT
  │                   ├──order CANCELLED, no new cart or an empty one──▶ ACTIVE
  │                   └──order CANCELLED, new cart has items──▶ ABANDONED
  ├──────────order PAID (legacy, pre-V11 orders)────▶ CHECKED_OUT
  └──────────empty, replaced by the restored cart───▶ ABANDONED
```

A frozen cart cannot be frozen again, so a cart has at most one `PENDING_PAYMENT`
order. A checkout that loses the race for the cart gets the winner's order if it
used the same idempotency key, and an error otherwise
(`StripePaymentService.getOrCreateOrder`).

At most one `ACTIVE` cart per user (`uq_active_cart_per_user`). While a cart is
`CHECKOUT_PENDING`, `addToCart` starts a **new** `ACTIVE` cart.
`CartService.checkoutCart` is intentionally unguarded: payment is already
captured and must never be rejected.

When an order becomes `CANCELLED`, `CartService.restoreCart` gives the frozen cart
back to the user. Carts are never merged: if the user already has a new cart with
items, it stays unchanged and the old cart's items are not returned. A cart that is
no longer `CHECKOUT_PENDING` is left alone.

**Known gap:** until the order is cancelled, the cart stays frozen. Back from
Stripe on `/checkout/cancel`, the storefront shows "Your bag is still here", but
`loadBag` only reads the `ACTIVE` cart, so the account bag is empty.

### 3. Stripe event claim — `processed_stripe_events`

`unseen ──claimEvent (insert)──▶ claimed`. The claim commits only if the whole
order transition commits, so a failed transition leaves the event unclaimed for
redelivery. (`StripeEventService`, `OrderService.applyCheckout`)

### 4. Guest idempotency key

`unused → locked (pg_advisory_xact_lock) → order exists`. A repeat call with the
same items returns the order while it is `PENDING_PAYMENT`, returns 409 once it
is terminal, and returns 409 if the items differ. (`GuestOrderService`)

## Progress markers (exist for error reporting, not lifecycle)

- `WebhookStage`: `EVENT_CLAIM → ORDER_LOOKUP → ORDER_VERIFICATION →
  CHECKOUT_APPLICATION`. A local variable in `applyCheckout`, reported in
  `WebhookException`.
- `CheckoutStage`: `ORDER_CREATION`, `SESSION_CREATION`, `SESSION_ATTACHMENT`
  (`SESSION_EXPIRATION` is unused). Reported in `CheckoutException`.

## Redis

- **Product-detail cache generation** (`ProductDetailCacheGeneration`):
  `empty → generation captured → populated (only if generation unchanged)`;
  `evict` deletes both keys, so a read that started before the evict cannot
  write stale data back.
- **Auth rate limit** (`RateLimitService`, `AuthRateLimitFilter`): token bucket
  per client: `tokens left → exhausted (429) → refilled`. Redis down → 503.

## Frontend (`src/main/resources/static/app.js`)

State is held in module variables rather than one store. The variables that
encode state:

| Machine | Variables | States |
|---|---|---|
| Auth session | `token`, `sessionStorage['oa-token']` | guest ↔ signed in. Any 401 forces guest |
| Bag sync | `bag`, `bagReady`, `guestBag`, `localStorage['oa-bag']` | loading → ready / error. The guest and account bags are separate |
| Catalog | `catalogRequest`, `category`, `page` | loading → loaded / empty / error. Stale responses are dropped |
| Product detail | `detailRequest` | loading → loaded / error. Stale responses are dropped |
| Checkout attempt | `sessionStorage['oa-checkout'] = {fingerprint, key}`, `location.pathname` | idle → preparing → redirected → returned (success clears the attempt) / cancelled / error (retry reuses the key) |
| Auth form | `signup` | login ↔ sign-up |
| Product creation | `createdProduct = {id, uploaded}` | idle → product created → uploading n/m → done. A partial failure resumes from `uploaded` |
| Orders list | `orderPage` | first page ↔ appended pages |
| Toast | `toastTimer` | hidden ↔ shown (4s) |

Frontend edge cases noticed but not changed:

- A 401 sets `bagReady = false` but does not re-render, so the checkout button
  can stay enabled showing the account bag until the next render.
- Product creation: changing the selected files or form fields after a partial
  failure is ignored. The retry keeps the created product and continues at
  index `uploaded` of the *new* file list.
