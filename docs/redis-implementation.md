# Redis implementation tasks for Astra

Say `implement Part 1` to start with the rate limiter. The part numbers below are
the task IDs. Implement one part at a time; Part 4 is optional and requires an
explicit request. Reuse any work already present in the branch, including
unfinished changes. Do not overwrite or commit the user's changes.

PostgreSQL remains authoritative for orders, carts, payments, inventory and Stripe
webhook deduplication. Keep stateless JWT authentication and the existing HTTP
contracts. A catalog cache miss must not affect checkout correctness.

## Part 0 — Shared Redis setup

- Check `pom.xml`, `docker-compose.yaml`, and `application.properties` before
  adding anything. Boot manages Spring Data Redis and Lettuce versions. Use
  `localhost` when Java runs on the host and `redis` from the Compose app container.
- Set bounded connection and command timeouts. Keep any published development
  Redis port on loopback. Follow the repo's Testcontainers pattern for real Redis
  tests; mock Redis-dependent interfaces in unrelated tests as needed.
- Note the local build order: the Dockerfile copies the Maven-built JAR, so package
  it before rebuilding the app image.

**Verify:** Compose config is valid, Redis responds to `PING`, and a Spring
integration test writes and reads an expiring key from a real Redis instance.
Complete any missing setup needed by Part 1 when starting there.

For local Compose runs, package the JAR before rebuilding the app image because
the Dockerfile copies it from `target`:

```sh
./mvnw package
docker compose up -d --build
docker compose exec redis redis-cli ping
```

## Part 1 — Distributed rate limiter

- Replace the per-JVM bucket map in `RateLimitService` with Bucket4j's Redis/Lettuce
  integration, matching the repo's Bucket4j version. Keep `IRateLimitService`,
  the existing policies, greedy refill, and the filter's `429` / `Retry-After`
  contract.
- Namespace keys by rate-limit policy and client identity; configure idle bucket
  expiry so an exhausted bucket cannot expire before it would have refilled.
  Verify which address `AuthRateLimitFilter` sees behind Nginx. If proxy handling
  needs changing, only trust addresses supplied through the configured proxy.
- If Redis is unavailable, return `503` for the rate-limited endpoints rather
  than claiming the quota is exhausted or silently disabling enforcement. Leave
  unrelated endpoints unaffected.

**Verify:** Two independently constructed limiter instances share one quota in
real Redis, including under concurrent requests. Distinct policies and client
identities have independent quotas. Test `429` and `Retry-After`, idle expiry,
and the `503` outage behavior.

For Compose, Nginx and the app share a dedicated proxy network. Nginx has the
fixed address `172.30.248.2`, and Tomcat's native forwarded-header handling
trusts only that address, not the default private-network ranges. Nginx replaces
`X-Forwarded-For` with its socket peer address, so the filter sees that peer
rather than Nginx; forwarded host and port supplied by clients are removed.
Choose a non-overlapping proxy subnet if this one conflicts with a local network,
and update both the fixed address and Tomcat's trusted address together. This
assumes untrusted containers cannot join the proxy network or impersonate Nginx.
When Java runs directly on the host without these Compose settings, the filter
uses the direct socket peer and does not trust forwarded headers. Docker's
published-port networking or an additional upstream proxy can make Nginx see a
gateway or proxy address rather than the original client.

## Part 2 — Product detail by ID

- Finish the existing cache work for `ProductService.getProductById`. Use a
  namespaced, versioned key by UUID, typed JSON for `ProductDto`, and an initial
  30-second TTL. Cache successful DTOs, not entities or not-found results.
- Evict affected detail keys after successful product edits, deletes, and image
  mutations. For transactional writes, evict after commit, not on rollback.
  Stock displayed by the catalog may be briefly stale within the TTL after
  reservation or restoration; checkout must still use PostgreSQL.
- For Redis connectivity failures, let catalog reads fall back to PostgreSQL
  and make the failure observable. Report failed evictions; expiry is the
  backstop. Do not hide serialization bugs as connectivity failures.

**Verify:** The first request loads from PostgreSQL; the second returns the same
DTO, including nested images, without another repository read. Verify refresh
after eviction and expiry, no eviction on rollback for transactional writes, and
successful catalog reads during a Redis outage.

## Part 3 — Products by category

- Cache `ProductService.getAllProductsByCategory` by **category + page + size**.
  Start with the default first page and page size; other valid requests still
  work normally against PostgreSQL. Cache the response DTO, not a JPA entity or
  Spring Data `Page`. Reuse the catalog cache's connectivity failure policy.
- Start with a short TTL (30 seconds) and explicitly accept that category pages
  can lag behind catalog writes for that window. Include category moves,
  additions, deletions, cover changes, price and stock in that tradeoff. Do not
  add broad key scans or complex invalidation unless faster freshness is required.

**Verify:** Repeated default-page requests skip PostgreSQL. Different categories
never share a result, non-default pagination returns the correct page without
using the default entry, and moving a product is reflected in both categories
after the old entries expire.

## Part 4 — Unfiltered product listing (optional)

If usage shows that `GET /api/v1/products` gets enough repeated traffic, cache
its default first page under a separate cache name. Follow the category cache's
TTL and fallback approach. Do not implement this speculatively.

**Verify:** Repeated reads skip PostgreSQL, the entry cannot collide with a
category page, and writes are reflected after expiry.

## Part 5 — Production readiness

- Document private networking, Redis ACLs and TLS where appropriate, memory
  limits and eviction policy, and the difference between disposable cache
  entries and limiter state. Recommend separate production instances if catalog
  eviction could reset rate limits; do not provision infrastructure in this task.
- Add or document checks for cache hit rate, Redis latency, timeouts, evictions,
  and limiter `429` / `503` responses using the existing observability setup.
- Operator runbook: [redis-production.md](redis-production.md).

**Verify:** Document how to detect and check a slow, full, or unavailable Redis,
and confirm that a Redis outage falls back for the catalog without bypassing
the limiter policy.

## After every part: explain it to the user

Lead with what now works. Then walk through one real request from the endpoint
or filter to Redis and, where applicable, PostgreSQL. Link to the changed files
and show an example key, how long it lives, and what happens on a miss, expiry,
or Redis failure. Explain the main design tradeoff in plain language. Include
the tests actually run and one short command sequence the user can use to verify
the behavior locally. State any check you couldn't run; don't present it as passed.
