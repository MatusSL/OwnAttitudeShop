# Redis production runbook

Operator guide for the Redis-backed catalog cache and the Bucket4j rate limiter.
It describes the current wiring, safe read-only checks, and the decisions that
must be made before production. It does not provision Redis, change application
configuration, or add metrics.

## Current wiring and its limits

- One Boot-managed `LettuceConnectionFactory` is used by both the catalog cache
  and the rate limiter. Both read the same `spring.data.redis.*` properties.
- The catalog cache is configured in
  [ProductCacheConfig](../src/main/java/com/ownattitude/shop/config/ProductCacheConfig.java)
  with a 30-second TTL and these namespaces:
  - `ownattitude:product-detail-v1::<uuid>`
  - `ownattitude:product-detail-v1-generation::{ownattitude:product-detail-v1::<uuid>}` (30-second fill token)
  - `ownattitude:product-category-v1::<CATEGORY>:<page>:<size>`
  - `ownattitude:product-list-v1::<page>:<size>`
- On a detail miss, the app captures a Redis generation before loading from
  PostgreSQL. Lua checks the generation and writes the cached value atomically;
  eviction deletes both keys atomically. The keys share a Redis Cluster slot.
  Apply the generation-key ACL before deploying. The guard is only fully
  effective after all replicas run the new code; older replicas can write
  unconditionally and evict without invalidating a generation.
- The limiter is implemented in
  [RateLimitService](../src/main/java/com/ownattitude/shop/service/ratelimit/RateLimitService.java)
  and keys look like
  `ownattitude:rate-limit:v1:<POLICY>:<capacity>/<ISO-refill-period>:<client-address>`. Policies are `LOGIN`
  (5/minute), `SIGN_UP` (3/10 minutes), and `CHECKOUT` (10/minute), defined in
  [RateLimitConfig](../src/main/java/com/ownattitude/shop/config/RateLimitConfig.java).
  A change to capacity or refill period starts a fresh bucket. The first rollout
  of revisioned keys does the same. Old keys expire naturally; during a mixed
  rollout, replicas using different revisions enforce separate quotas.
- The limiter samples Redis `TIME` once per check, using a keyed `EVAL` to
  route the sample to the bucket's primary in Redis Cluster. Bucket4j uses
  that sample for refills and TTLs, rather than the application JVM's clock.
  Keep Redis hosts time-synchronized: failover or slot migration can move the
  bucket to a primary with a different clock.
- Both Redis timeouts are 2 seconds in
  [application.properties](../src/main/resources/application.properties):
  `spring.data.redis.connect-timeout=2s` and `spring.data.redis.timeout=2s`.
  A blackholed Redis can add up to roughly 2 seconds per Redis command before
  the catalog falls back or the limiter returns 503. A request can issue more
  than one command (the limiter samples time with `EVAL`, then Bucket4j reads
  state with `GET` and can update it with `EVAL`), so treat 2 seconds as a
  per-command bound, not a request bound.
- There is no second Redis connection factory and no cache/limiter-specific
  endpoint property. Pointing the cache and limiter at separate Redis instances
  is a recommendation below, but it requires future application wiring. Until
  that wiring exists, one Redis failure affects both paths, with different
  behavior.

The local Compose file publishes Redis on `127.0.0.1:6379` for development. Do
not carry that published port into production. The app container reaches Redis
as `redis`; Java on the host uses `localhost`. See
[docker-compose.yaml](../docker-compose.yaml).

## Private networking

- Put Redis on a private network reachable only by the application. Do not
  publish port 6379 publicly or to a broad host network. In Compose terms,
  attach Redis only to an internal network shared with `app`; Nginx does not
  need Redis access.
- Bind Redis to the private interface and keep `protected-mode yes`. Use a
  network policy, security group, or firewall rule that allows 6379 only from
  the application's network identity.
- Prefer TLS even on a private network, and use mutual TLS where the Redis
  deployment supports it. A private network is not a substitute for
  authentication or authorization.
- If Redis is managed, use its private endpoint, TLS, and a dedicated ACL user.
  Do not use an internet-facing endpoint or a shared administrator credential.
- Redis 8 ACLs are the authorization boundary. Network isolation alone does not
  prevent a compromised app container from issuing administrative commands.

## TLS and secret injection (Spring Boot 4 properties)

The property names below are the Boot 4 names from
`spring-boot-data-redis` and `spring-boot-autoconfigure`; the Redis client
properties remain under `spring.data.redis`.

```properties
spring.data.redis.host=redis.internal
spring.data.redis.port=6379
spring.data.redis.username=shop-app
spring.data.redis.password=${REDIS_APP_PASSWORD}
spring.data.redis.ssl.enabled=true
spring.data.redis.ssl.bundle=redis-client

# Trust the private CA used by the Redis server.
spring.ssl.bundle.pem.redis-client.truststore.certificate=file:/run/secrets/redis-ca.pem
```

For mutual TLS, add the client certificate and key to the same bundle:

```properties
spring.ssl.bundle.pem.redis-client.keystore.certificate=file:/run/secrets/redis-client-cert.pem
spring.ssl.bundle.pem.redis-client.keystore.private-key=file:/run/secrets/redis-client-key.pem
# Only if the private key is encrypted:
# spring.ssl.bundle.pem.redis-client.keystore.private-key-password=${REDIS_CLIENT_KEY_PASSWORD}
```

Inject `REDIS_APP_PASSWORD` and the key password from the orchestrator's secret
store as environment variables, or mount a Boot config tree and import it:

```properties
spring.config.import=optional:configtree:/run/secrets/
```

With a config tree, a file named `spring.data.redis.password` supplies
`spring.data.redis.password`; a file named `spring.data.redis.username` supplies
the user name. Do not commit passwords, private keys, or the CA private key.
Do not place secrets in `application.properties`, Compose files, or this
document.

On the Redis side, a TLS-only listener typically uses `tls-port 6379`, `port 0`,
`tls-cert-file`, `tls-key-file`, `tls-ca-cert-file`, and `tls-auth-clients yes`
for mutual TLS. Those are server settings, not application properties.

## ACLs: service and operator users

Create two users. The application user gets only the commands and key patterns
used by this code. The operator user is separate, read-only for diagnostics, and
is never configured in the application.

### Application user

The cache uses `GET`, `SET` (with `PX`), `DEL`, and `EVAL` for detail generation
checks. The limiter reads bucket state with `GET` and uses `EVAL` to sample the
clock and update state. The Lua scripts call `TIME`, `GET`, `SET`, `DEL`, and
`PSETEX`. Grant `+time` before deploying this limiter version. Lettuce also
sends `CLIENT SETINFO` on connection.
The actuator starter is on the classpath and `/actuator/health` is exposed by
default; its Redis health indicator calls `INFO`, so the application user needs
`+info` unless you disable `management.health.redis.enabled` or use a separate
health-check user. Redis 7+ checks commands invoked inside Lua against the
calling user's ACL, so the script-internal commands must be allowed too.

Rule shape (replace the password placeholder through your secret tooling; do not
paste a literal secret into shell history):

```text
ACL SETUSER shop-app reset on >APP_PASSWORD_PLACEHOLDER \
  ~ownattitude:product-detail-v1::* \
  ~ownattitude:product-detail-v1-generation::* \
  ~ownattitude:product-category-v1::* \
  ~ownattitude:product-list-v1::* \
  ~ownattitude:rate-limit:v1:* \
  resetchannels -@all \
  +get +set +del +psetex +eval +time +info +client|setinfo
```

Notes:

- `AUTH` and `HELLO` are always allowed and are not part of the allowlist.
- This repo uses database 0, leaves the client protocol at Lettuce's RESP3
  default, and does not set a client name. If you change
  `spring.data.redis.database` to a non-zero value, add `+select`. If you force
  RESP2 and set `spring.data.redis.client-name`, add `+client|setname`.
- `+ping` is not needed by the application. Add it only if a probe uses this
  user and actually sends `PING`.
- Do not grant `+keys`, `+flushall`, `+flushdb`, `+config|set`, `+acl|setuser`,
  `+script|flush`, `+shutdown`, or `+@admin` to the application user. No
  production path calls cache `clear()`, so `KEYS` is not needed.
- An ACL file mounted read-only is easier to review than ad-hoc `ACL SETUSER`
  calls. Store hashes (`#<sha256>`) rather than plaintext where possible, and
  reload with `ACL LOAD` using an administrative user.

### Operator user

Use a separate user for humans and automation. It should be read-only and must
not be the application user:

```text
ACL SETUSER shop-operator reset on >OPERATOR_PASSWORD_PLACEHOLDER \
  ~* resetchannels -@all \
  +ping +info +slowlog|get +latency|latest +latency|doctor \
  +memory|usage +ttl +scan +dbsize +client|list \
  +config|get +acl|getuser +acl|log
```

`CONFIG GET` can expose sensitive server settings. Read only the specific
parameters you need (for example `maxmemory` and `maxmemory-policy`); do not
dump `CONFIG GET *` into tickets or logs.

## Memory, eviction, and failure domains

### Cache versus limiter state

They have different correctness requirements:

| State | Loss/eviction consequence | Policy |
| --- | --- | --- |
| Catalog cache | Extra PostgreSQL reads; catalog remains correct | Evictable, disposable |
| Rate limiter | Quota can reset early; a client may get a fresh allowance | Must not be evicted before its refill window |

A cache entry expiring after 30 seconds is normal. A limiter bucket expiring
after its refill window is also normal: by then the bucket is full. A limiter
bucket being evicted *before* that point resets the quota and is a policy
bypass, even though the request itself was not bypassed.

### Recommended failure domains

Run two Redis instances (or two managed deployments):

1. **Catalog cache**: `maxmemory-policy allkeys-lru` (or `allkeys-lfu` for a
   skewed workload), no persistence required, sized for the 30-second working
   set plus headroom. Evictions here are a performance signal, not a
   correctness failure.
2. **Rate limiter**: `maxmemory-policy noeviction`, sized for peak distinct
   client identities per policy window plus headroom. Do not put cache keys on
   this instance. Persistence is optional; without it, a restart or failover
   that loses keys resets active buckets.

Do not use `volatile-lru`, `volatile-ttl`, or `allkeys-random` as a compromise
on a shared instance. Bucket4j keys carry TTLs, so `volatile-*` policies can
evict limiter state. Logical database separation is also not enough:
`maxmemory` and `maxmemory-policy` are instance-wide.

Today the application cannot point the two paths at different endpoints; see
"Current wiring and its limits." The practical choices until that changes are:

- Shared instance with `noeviction`: protects the limiter, but cache writes can
  fail when memory is full.
- Shared instance with `allkeys-lru`: keeps the cache writable, but can evict
  limiter buckets and reset quotas.

Neither is a substitute for separate instances.

### maxmemory and headroom

Set `maxmemory` explicitly and keep it below the container/host limit. Leave
headroom for allocator fragmentation, client buffers, replication/AOF buffers,
and normal RSS overhead; otherwise the kernel can OOM-kill Redis and lose both
cache and limiter state. `maxmemory 0` means unlimited and should not be used in
production.

Safe sizing inputs:

- Cache: estimate the peak number of distinct keys created within 30 seconds,
  multiplied by the average serialized DTO size. Measure representative values
  with `MEMORY USAGE` on a detail, category-page, and list key. Detail DTOs with
  images are larger than list rows.
- Limiter: estimate peak distinct client addresses per policy window, multiplied
  by the measured bucket size. Measure a representative key with
  `MEMORY USAGE ownattitude:rate-limit:v1:LOGIN:5/PT1M:<sample>`. Bucket size is small,
  but cardinality can be large; NAT and address rotation change the estimate.
- Add headroom for fragmentation and for the largest expected burst. Re-measure
  after traffic changes; do not treat a cold-start `DBSIZE` as the peak.

### Eviction versus expiry

- `expired_keys` rising is expected: cache entries expire at 30 seconds and
  buckets expire after their refill window (up to 10 minutes for `SIGN_UP`, plus
  up to 1 second of Bucket4j cushion).
- `evicted_keys` rising means memory pressure forced keys out. On the cache
  instance this means the cache is undersized. On the limiter instance it means
  quotas may reset early and must be treated as an incident.
- `errorstat_OOM` (or an `OOM command not allowed` reply) means `noeviction`
  rejected a write at `maxmemory`. The limiter request is still blocked, but see
  the status caveat below.
- A `TTL` of `-1` on an `ownattitude:*` key is suspicious: it means the key has
  no expiry and will consume memory until removed. `-2` means the key is already
  gone. Sample keys with `SCAN`, not `KEYS`.

### Status caveat: no guaranteed 503 for OOM

`RateLimitService` maps connection failures, command timeouts, `LOADING`,
`BUSY`, and `READONLY` errors (including nested causes) to
`RateLimitUnavailableException`, which
[AuthRateLimitFilter](../src/main/java/com/ownattitude/shop/filter/AuthRateLimitFilter.java)
turns into 503. Cause-less Bucket4j/Redis execution failures are propagated
unchanged; `RateLimitServiceFailureTranslationTest` proves that behavior. An
OOM or ACL error can therefore surface as 500 rather than 503. The request is
still fail-closed (the filter does not call the downstream chain), but alerting
only on 503 will miss it.

The catalog cache has a similar boundary. `ProductCacheConfig` falls back only
for connectivity/socket/timeout failures. A failed read loads from PostgreSQL
without trying to populate Redis. Each app instance bypasses catalog cache reads
and population for five seconds after a connectivity failure, but still attempts
evictions. Concurrent requests already waiting on Redis can still time out.
OOM, `NOPERM`, and serialization errors are not treated as cache misses, so a
catalog request may fail with 500 instead of falling back to PostgreSQL.
An eviction failure does not fail a committed mutation, whether the eviction
runs in an after-commit callback or immediately after a repository commit. A
previously cached value can remain visible until its 30-second TTL expires.

## Signals and triage

### What exists in this repository

- Redis `INFO`, `SLOWLOG`, `LATENCY`, `ACL LOG`, and `MEMORY USAGE` (read-only).
- Nginx access logs with the custom format in
  [docker/nginx/default.conf](../docker/nginx/default.conf):
  `client`, `method`, `path`, `status`, `request_time`, `upstream`,
  `upstream_status`, and `upstream_time`.
- The application cache fallback warning from `ProductCacheConfig` contains
  `bypassing catalog cache reads and population for 5 seconds`. It includes
  the operation (`read` or `populate`) and exception type, with at
  most one warning per bypass window per app instance. Serialization failures
  do not produce this warning; they are rethrown.
- Configure a log alert on ERROR events containing `catalog_cache_eviction_failed`.
  The app emits at most one such event per five seconds per instance. Since
  mutations still succeed, HTTP 5xx monitoring will not detect these failures.
  Check Redis connectivity and `ACL LOG` for rejected `DEL` commands. This
  repository does not ship a log alerting backend.
- The only custom Micrometer meter in this repository is the Stripe webhook
  signature counter. This repository does not define cache/limiter meters or a
  Prometheus scrape. Do not invent actuator cache/limiter metric names or
  dashboards.

There is no dedicated log line for a limiter 503 in `AuthRateLimitFilter` or
`RateLimitService`. The 503 is visible at Nginx and to the client; use the
Nginx status and the Redis checks below rather than looking for a limiter log
message.

### Safe read-only command set

Use the operator user and load the password from the secret store, not the
command line:

```sh
export REDISCLI_AUTH="$(cat /run/secrets/redis-operator-password)"
redis-cli --tls --cacert /run/secrets/redis-ca.pem \
  -h redis.internal -p 6379 --user shop-operator PING
# Keep REDISCLI_AUTH exported for the read-only checks below; unset it when finished.
```

For a non-TLS local instance, omit `--tls --cacert`. The commands below assume
the same connection flags.

```sh
# Reachability and bounded latency. If timeout is unavailable, run and stop it.
timeout 10s redis-cli ... --latency

# Server, memory, keyspace, and traffic counters.
redis-cli ... INFO server
redis-cli ... INFO memory
redis-cli ... INFO stats
redis-cli ... INFO keyspace
redis-cli ... INFO commandstats
redis-cli ... INFO latencystats
redis-cli ... INFO errorstats
redis-cli ... INFO clients

# Slow work and recent latency spikes (read-only; do not reset).
redis-cli ... SLOWLOG GET 10
redis-cli ... LATENCY LATEST
redis-cli ... LATENCY DOCTOR

# ACL denials, which look different from an outage.
redis-cli ... ACL LOG 10

# Sample keys without KEYS. Stop after a few results.
redis-cli ... --scan --pattern 'ownattitude:rate-limit:v1:*' | head -n 5
redis-cli ... --scan --pattern 'ownattitude:product-detail-v1::*' | head -n 5
redis-cli ... TTL <sampled-key>
redis-cli ... MEMORY USAGE <sampled-key>
redis-cli ... DBSIZE
```

Do not run `KEYS *`, `MONITOR`, `FLUSHALL`, `FLUSHDB`, `CONFIG RESETSTAT`, or
`SLOWLOG RESET` during triage. `SCAN` is still work; keep it bounded and avoid
scanning the whole keyspace repeatedly.

### Slow Redis

Symptoms: `PING` is slow or `--latency` shows high max, `INFO latencystats`
shows high percentiles, `SLOWLOG GET` has entries, `INFO commandstats` shows
high `usec_per_call` for `get`, `set`, or `eval`, and Nginx `upstream_time` is
high across endpoints.

Checks:

- Compare Redis latency with Nginx `upstream_time`. If Redis is fast but
  upstream time is high, look at PostgreSQL, application CPU, or the specific
  endpoint.
- Look for large values (`MEMORY USAGE` on sampled keys) and slow `EVAL` work.
  Bucket4j's scripts are small; a slow script usually points to server pressure
  or an unexpected custom script.
- Check `used_memory` versus `maxmemory`, `evicted_keys`, CPU, network, and swap.
  Redis is largely single-threaded; one slow command delays others.
- Remember the 2-second timeouts: a slow or blackholed Redis can make catalog
  reads wait up to the timeout before falling back, and can make protected POSTs
  wait before 503. This appears as high Nginx upstream time even though
  PostgreSQL eventually serves the catalog.

### Full Redis

Symptoms: `used_memory` is at or near `maxmemory`; either `evicted_keys` rises
(cache policy) or `errorstat_OOM`/`OOM command not allowed` appears
(`noeviction`); `INFO keyspace` shows a large key count; sampled `MEMORY USAGE`
values are large.

Distinguish:

- **TTL expiry**: `expired_keys` rises, sampled cache keys have TTLs of 0-30
  seconds, bucket keys have TTLs within their refill window. This is normal.
- **Eviction**: `evicted_keys` rises. On the cache instance, resize the cache or
  reduce the working set. On a shared or limiter instance, treat it as a quota
  reset risk.
- **OOM**: `errorstat_OOM` rises under `noeviction`. Writes fail; the limiter
  remains fail-closed, but may return 500 rather than 503. The catalog may also
  return 500 because OOM is not a connectivity fallback. Free memory or move
  workloads before retrying.
- **Unlimited memory**: `maxmemory` is 0. Redis can grow until the host or
  container OOM-kills it. Set a limit.

### Redis down

Symptoms: `PING` fails or times out; app logs show Redis connection failures and
the catalog cache bypass warning; protected POSTs return 503 at Nginx;
catalog GETs may still succeed from PostgreSQL but are slower because each cache
operation can wait up to 2 seconds.

Checks and interpretation:

- If `PING` fails and the catalog still serves GETs, the catalog fallback is
  working. This is expected for connection failures and timeouts.
- If only `POST /api/v1/auth/login`, `/auth/sign-up`, `/checkout`, and
  `/checkout/guest` return 503 while other paths work, the limiter is failing
  closed. The filter only applies to those POST paths.
- If Redis is up but returns `NOPERM`, this is an ACL problem, not an outage.
  Catalog reads may 500 instead of falling back, and limiter requests may 500
  instead of 503. Check `ACL LOG` and the application user's key patterns and
  command list.
- If Redis is up but returns `OOM`, see "Full Redis." Do not wait for a 503.
- If Nginx returns 502/504, the application or the Nginx-to-app hop is the
  problem, not necessarily Redis. `upstream_status` and `upstream_time` help
  separate the two.

### Legitimate 429 versus infrastructure 503

| Status | Source | Meaning | Useful checks |
| --- | --- | --- | --- |
| 429 | `AuthRateLimitFilter`, `allowed=false` | The client exhausted its policy; `Retry-After` is set | Path, client address, bucket key `TTL`, `cmdstat_eval` |
| 503 | `AuthRateLimitFilter`, `RateLimitUnavailableException` | Redis connection/timeout/loading/busy/readonly failure; no `Retry-After` | `PING`, app logs, Nginx `upstream_status=503` |
| 500 | Uncaught Redis/Bucket4j error (for example OOM or ACL denial) | Fail-closed, but not classified as an outage | `INFO errorstats`, `ACL LOG`, app stack trace |
| 502/504 | Nginx or upstream | App unreachable or upstream timeout | `upstream_status`, app health, Nginx error log |

A 429 is not an infrastructure incident by itself. A 503 only on the protected
POST paths is the limiter's fail-closed path. A 503 on all paths points at the
application or proxy, not the limiter. A 500 on a protected POST is still
fail-closed but needs the Redis error checks above.

Nginx log examples for the limiter paths:

```sh
docker compose logs --since=15m nginx \
  | grep -E 'method=POST path="/api/v1/(auth/login|auth/sign-up|checkout|checkout/guest)"' \
  | grep -E ' status=(429|503) ' \
  | tail -n 50

docker compose logs --since=15m nginx \
  | grep -E 'method=POST path="/api/v1/(auth/login|auth/sign-up|checkout|checkout/guest)"' \
  | grep -oE ' status=[0-9]+' | sort | uniq -c
```

Inspect `request_time` and `upstream_time` on those lines. `request_time` is the
whole Nginx request; `upstream_time` is time spent waiting for the app. If both
are high, the app (including Redis or PostgreSQL) is slow. If `request_time` is
high but `upstream_time` is low, look at the client, network, or response
streaming. Nginx may show `-` or a comma-separated list when an upstream retry
occurred; do not treat those as numeric samples.

### Cache hit/miss, latency, and zero samples

`keyspace_hits` and `keyspace_misses` are instance-wide. On a shared instance
they include cache reads, Bucket4j's direct `GET` of bucket state, and the `GET`
inside its Lua scripts, plus any other client. `cmdstat_eval` is a useful limiter
indicator; `cmdstat_get` mixes cache reads with Bucket4j's direct and
script-internal `GET`s. If the catalog cache is isolated on its own instance and
has no other clients, its `keyspace_*` and `cmdstat_get` deltas are effectively
catalog-only.

Take two snapshots over a known traffic interval and compute deltas:

```sh
redis-cli ... INFO server | grep uptime_in_seconds
redis-cli ... INFO stats | grep -E 'keyspace_hits|keyspace_misses|evicted_keys|expired_keys|total_commands_processed'
# wait for the traffic window, then repeat both snapshots
unset REDISCLI_AUTH
```

- If `total_commands_processed` did not increase, there was no traffic; do not
  compute a hit ratio or conclude anything from zero samples.
- If `uptime_in_seconds` is small or counters dropped, Redis restarted and the
  counters reset. Do not divide by a zero denominator or compare across a
  restart. `CONFIG RESETSTAT` also resets counters; avoid it during triage.
- A low hit ratio after deploy, a cold start, or after the 30-second TTL is
  normal. `keyspace_misses` also includes missing product IDs. Non-default
  pagination bypasses the cache entirely, so it does not contribute to these
  counters.
- Use `evicted_keys`, not hit ratio, as the cache sizing signal. Use
  `errorstat_OOM` and `used_memory`/`maxmemory` for the limiter sizing signal.

For per-command latency, `INFO latencystats` gives percentiles for `get`, `set`,
and `eval`; `SLOWLOG GET` shows individual slow calls. `LATENCY LATEST` and
`LATENCY DOCTOR` summarize latency events. None of these are application
metrics; they describe the Redis instance.

## Non-destructive local outage validation

The existing integration tests use disposable Testcontainers where Redis is
needed, and the catalog outage tests stop only those containers. They do not
stop the Compose Redis, flush keys, or touch production.
`AuthRateLimitFilterRedisOutageTest` points the app at a closed port, so it does
not need a Redis container. The Testcontainers-backed classes use
`@Testcontainers(disabledWithoutDocker = true)` and are skipped when Docker is
unavailable; the filter unit/outage tests run without Docker. The detail and
category tests include TTL waits and can take tens of seconds.

Run the focused set requested for this change:

```sh
./mvnw -Dtest=ProductDetailCacheIntegrationTest,ProductCategoryCacheIntegrationTest,AuthRateLimitFilterRedisOutageTest,AuthRateLimitFilterTest test
```

Then run the specific outage and limiter proofs:

```sh
# Catalog detail: stops its Redis, reads from PostgreSQL, and tolerates the failed eviction.
./mvnw -Dtest=ProductDetailCacheIntegrationTest#redisConnectionOutageFallsBackToDatabaseReadAndDoesNotBreakWriteOrEviction test

# Category and product-list: stops its Redis and reads from PostgreSQL.
./mvnw -Dtest=ProductCategoryCacheIntegrationTest#redisConnectivityFailureFallsBackToPostgres test

# Real RateLimitService against an unreachable Redis: 503 only for protected POSTs.
./mvnw -Dtest=AuthRateLimitFilterRedisOutageTest#startsWithoutRedisAndReturns503OnlyForProtectedRequests test

# Filter contract: 429 + Retry-After, 503 fail-closed, unrelated paths skip the limiter.
./mvnw -Dtest=AuthRateLimitFilterTest#protectedRequestIsRejectedWithRetryAfterWhenAllowanceIsExhausted+redisOutageFailsClosedForProtectedRequestWithServiceUnavailable+unrelatedRequestPassesDuringRedisOutageWithoutCallingLimiter test

# Shared quota, policy revisions, independent clients, and idle bucket expiry in real Redis.
./mvnw -Dtest=RateLimitRedisIntegrationTest test

# Cause-less Bucket4j/Redis failures propagate rather than becoming 503.
./mvnw -Dtest=RateLimitServiceFailureTranslationTest test
```

What these prove, and what they do not:

- Catalog fallback is proven for connection failures/timeouts that
  `ProductCacheConfig` classifies as connectivity failures. It is not proof that
  OOM, ACL denial, or serialization errors fall back.
- The limiter is proven fail-closed for an unreachable Redis and for the
  `RateLimitUnavailableException` path: protected requests get 503, and the
  filter returns before calling the downstream chain. Unrelated requests still
  pass. It is not proof that every Redis error maps to 503; cause-less errors
  propagate (and may be 500).
- The 429 path is proven to set `Retry-After`. The shared-quota test proves two
  independently constructed limiter instances share one allowance and that
  exactly the configured capacity is allowed under concurrency; it is not a
  production load test.
- These tests do not validate TLS, ACLs, private networking, memory pressure,
  eviction policy, OOM behavior, or production Redis sizing.

## What this runbook does not cover

- Provisioning Redis, creating networks, certificates, ACL files, or secrets.
- Changing application configuration or adding a second Redis connection
  factory. Separate cache and limiter instances are recommended, but the current
  code uses one connection factory.
- Application-level metrics, dashboards, or alert rules. This repository has no
  Redis cache/limiter meters or scrape endpoint; use the Redis and log checks
  above.
- Load testing, capacity testing, or failover testing.
