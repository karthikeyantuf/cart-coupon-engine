# Engineering Decisions & Architecture Notes

## 1. System Invariants & Enforcement

| Invariant | Enforcement Layers |
|-----------|--------------------|
| Product prices and inventory are never negative | DB `CHECK (unit_price >= 0)`, `CHECK (available_inventory >= 0)` + service validation under row lock |
| Cart and order item quantities are strictly positive | Request DTO `@Min(1)` + DB `CHECK (quantity > 0)` |
| A product appears at most once per cart | DB `UNIQUE(cart_id, product_id)` + upsert/increment in `CartService` |
| A cart can produce at most one order | DB `UNIQUE(cart_id)` on `orders` + `PESSIMISTIC_WRITE` lock on `carts` + `status == OPEN` check |
| Order totals never go negative | DB `CHECK (final_total >= 0)` + `BigDecimal` clamping at `0.00` |
| Each milestone order number earns at most one coupon | DB `UNIQUE(milestone_order_number)` + `DataIntegrityViolationException` mapped to `409 NO_ELIGIBLE_MILESTONE` |
| A coupon can be redeemed at most once | `PESSIMISTIC_WRITE` lock on `coupons` + `status == AVAILABLE` check inside checkout transaction |
| Idempotency keys cannot be reused across different carts | DB `PRIMARY KEY (idempotency_key)` + `cartId` comparison returning `409 IDEMPOTENCY_KEY_CONFLICT` |
| Historical orders are immutable after catalog price changes | `order_items` snapshots (`product_name_snapshot`, `unit_price_snapshot`, `line_total`) |
| Admin report always reconciles with persisted orders | Single read-only SQL aggregation over `PLACED` orders (`grossRevenue - totalDiscountsGranted == netRevenue`) |

## 2. Ambiguities & Chosen Semantics

- **Store-wide vs per-customer milestones**: Milestones (`n, 2n, 3n...`) are evaluated **store-wide** across all `PLACED` orders, as no user/customer identity exists in this service scope.
- **Live re-pricing**: `GET /api/carts/{cartId}` and `POST /api/checkout` always compute line totals and subtotals from live `products.unit_price`. Carts do not lock in stale prices. Once an order is placed, `order_items` stores immutable price/name snapshots.
- **Simulated payment**: Checkout treats order placement as synchronous and immediately `PLACED` inside one database transaction. No external payment gateway call is modeled.
- **Coupon matching**: Coupon codes are trimmed and matched case-insensitively (`UPPER(code)`).
- **Empty milestone catch-up**: If order count reaches `2n` before `n` was generated, `POST /api/admin/coupons/generate` issues the lowest unrewarded milestone first (`n`), then `2n` on the next call.

## 3. Five Material Decisions

### Decision 1: Pessimistic Write Locking with Deterministic Sort Order
- **Context**: Concurrent checkouts can oversell limited stock (e.g., 4K Monitor stock = 2) or double-redeem a single-use coupon. Multi-item carts locking products in arbitrary order can deadlock.
- **Options considered**:
  1. Optimistic locking (`@Version`) with retry loops
  2. Pessimistic write locking (`SELECT ... FOR UPDATE`) with deterministic `productId ASC` ordering
  3. `SERIALIZABLE` isolation level with retry on serialization failures
- **Choice**: Pessimistic write locking (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) locking `Cart` -> `Product` rows sorted by `productId ASC` -> `Coupon`.
- **Why**: High-contention flash-sale rows (e.g., last 2 monitors) behave predictably with zero wasted retry storms, and deterministic `productId ASC` ordering eliminates lock-order deadlocks.
- **Consequences**: Slightly longer lock hold times on hot product rows; well-suited for single-database OLTP throughput.

### Decision 2: Client-Supplied `Idempotency-Key` Stored in DB
- **Context**: Network timeouts can cause clients to retry `POST /api/checkout`, risking duplicate orders or double stock deductions.
- **Options considered**:
  1. Rely only on cart status checks (fails to distinguish retry from double-checkout)
  2. In-memory cache (lost on restart, fails across instances)
  3. Persistent `idempotency_keys` table bound to `(idempotency_key, cart_id, order_id)`
- **Choice**: Required `Idempotency-Key` header persisted in `idempotency_keys` inside the same checkout transaction.
- **Why**: Same key + same cart replays the original `OrderResponse` with `200 OK`; same key + different cart fails explicitly with `409 IDEMPOTENCY_KEY_CONFLICT`.
- **Consequences**: Clients must generate a unique key per distinct checkout attempt. Key retention/TTL cleanup is deferred.

### Decision 3: Single ACID Transaction for Checkout
- **Context**: Checkout mutates `products`, `coupons`, `orders`, `order_items`, `carts`, and `idempotency_keys`.
- **Options considered**:
  1. Multi-step saga with compensating transactions
  2. Single `@Transactional` PostgreSQL transaction
- **Choice**: Single `@Transactional` block covering all reads, locks, validations, and writes.
- **Why**: All state lives in one PostgreSQL database, so ACID rollback guarantees that if stock fails (e.g., on item 3), inventory deductions and coupon redemptions are completely rolled back atomically.
- **Consequences**: Cannot keep external network calls inside the transaction if a real payment provider is later introduced.

### Decision 4: Live Re-Pricing in Carts + Immutable Snapshots in Orders
- **Context**: Product prices may change between add-to-cart, checkout, and post-purchase inspection.
- **Options considered**:
  1. Store unit price in `cart_items` and trust it at checkout
  2. Re-price from `products` during cart read and checkout, then snapshot into `order_items`
- **Choice**: Live DB re-pricing for carts/checkout and immutable snapshots on `order_items`.
- **Why**: Prevents charging stale or manipulated prices while preserving historically accurate receipts and financial reporting.
- **Consequences**: A customer may observe a price update between viewing a cart and checking out.

### Decision 5: Derived Milestones + `UNIQUE(milestone_order_number)`
- **Context**: Multiple concurrent admin requests could race to generate a coupon for the same nth-order milestone.
- **Options considered**:
  1. In-memory counter/flag tracking whether milestone was issued
  2. Database-persisted `milestone_order_number` with `UNIQUE` constraint derived from `COUNT(PLACED orders)`
- **Choice**: Derive the lowest unrewarded milestone (`n, 2n, 3n... <= placedOrders`) from DB state and enforce uniqueness with `UNIQUE(milestone_order_number)`.
- **Why**: Survives restarts, works across multiple app instances without distributed locks, and converts concurrent races cleanly into `409 NO_ELIGIBLE_MILESTONE`. Deriving milestones from `COUNT(PLACED orders)` instead of `order_number % n == 0` avoids skipping milestones when failed/rolled-back checkouts create gaps in PostgreSQL's `BIGSERIAL` sequence.
- **Consequences**: Deleting orders would break milestone monotonicity (mitigated here because orders are append-only `PLACED` records).

## 4. Transaction, Concurrency & Idempotency Strategy

1. `CheckoutService.checkout` runs inside a single `@Transactional` method with Spring's default `READ_COMMITTED` isolation.
2. Lock acquisition order is strict: `idempotency_keys` lookup -> `carts` row (`FOR UPDATE`) -> `products` rows (`FOR UPDATE`, `productId ASC`) -> `coupons` row (`FOR UPDATE`).
3. If any check fails (`CART_ALREADY_CHECKED_OUT`, `EMPTY_CART`, `INSUFFICIENT_INVENTORY`, `COUPON_NOT_AVAILABLE`), a runtime exception rolls back the entire transaction.
4. `AdminService.generateCoupon` relies on the `UNIQUE(milestone_order_number)` index to guarantee exactly-once milestone issuance under parallel calls.
5. `AdminService.getReport` runs with `@Transactional(readOnly = true)` and never mutates state.
6. Checkout loads cart line items via a scalar projection (`productId`, `quantity`) instead of `JOIN FETCH ci.product`, preventing Hibernate's L1 persistence context from serving stale `Product` inventory after `SELECT ... FOR UPDATE`.
7. Both concurrent same-key checkout races are handled: (a) same key + same cart re-checks `idempotency_keys` after acquiring the `carts` `PESSIMISTIC_WRITE` lock to replay `200 OK` instead of throwing `CART_ALREADY_CHECKED_OUT`, and (b) same key + different cart rolls back and maps the `idempotency_keys` primary key `DataIntegrityViolationException` (`idempotency_keys_pkey` / `idempotency_keys`) to `409 IDEMPOTENCY_KEY_CONFLICT`.

## 5. Money & Rounding Rules

- All monetary columns use PostgreSQL `NUMERIC(12, 2)` and Java `BigDecimal` (never `float`/`double`).
- Discount percentages use `NUMERIC(5, 2)`.
- Rounding mode is consistently `RoundingMode.HALF_UP` to scale `2`.
- Example: `4K Monitor` (`399.99`) with `10%` discount:
  - `discount = 399.99 * 10 / 100 = 39.999` -> `40.00` (`HALF_UP`)
  - `finalTotal = 399.99 - 40.00 = 359.99`
- `finalTotal` is clamped at `0.00` as a defense-in-depth invariant.

## 6. Error Model

All errors return a uniform JSON body via `GlobalExceptionHandler`:

```json
{
  "code": "ERROR_CODE",
  "message": "Human-readable description",
  "status": 409,
  "timestamp": "2026-12-19T16:20:00Z"
}
```

- `400`: validation errors, missing/blank headers, malformed JSON, empty cart
- `404`: missing cart, product, cart item, order, or coupon
- `409`: insufficient inventory, non-open cart, redeemed coupon, idempotency key conflict, no eligible milestone
- `500`: unexpected server errors (logged server-side without leaking internals)

## 7. Implemented vs Deferred

**Implemented**:
- Full cart CRUD with live re-pricing
- Atomic, idempotent, deadlock-free checkout with pessimistic locking
- Immutable order item snapshots
- Configurable nth-order milestone coupon generation with DB-enforced uniqueness
- Read-only reconciled admin report
- PostgreSQL 16 + Flyway schema validation + Testcontainers integration & concurrency tests

**Deferred**:
- Authentication & RBAC (protecting `/api/admin/**`)
- Real payment provider integration (two-phase reserve/capture + outbox pattern)
- Idempotency key TTL cleanup / archival job
- Request correlation IDs, structured JSON logging, OpenTelemetry metrics/tracing
- Pagination on products/orders and coupon expiration policies

## 8. Multi-Instance & Production Scaling

- The service is stateless; multiple instances can run safely behind a load balancer because locking, idempotency, and milestone uniqueness are enforced in PostgreSQL.
- For higher scale:
  - Add connection pool tuning (HikariCP) and lock timeouts (`SET LOCAL lock_timeout`) to prevent tail-latency pileups on hot rows.
  - Introduce inventory reservation with TTL if external payment latency is added.
  - Add a read replica for `/api/admin/report` and `/api/products`.

## 9. AI Usage Reflection

- Used AI assistance to scaffold the Spring Boot 3 project structure, Flyway migrations, JPA entities, services, controllers, and Testcontainers suites consistently.
- **Key correction made during review**: Rejected an initial product-linked, multi-use "scratch-card" coupon design that deviated from the specification, and replaced it with strictly store-wide, nth-order milestone (`n, 2n, 3n...`), single-use coupons enforced via `UNIQUE(milestone_order_number)` and `PESSIMISTIC_WRITE` row locking.
- **Concurrency bug caught by real PostgreSQL tests**: `ConcurrencyTest.tenParallelCheckoutsForStockTwoAllowExactlyTwo` initially allowed all 10 parallel checkouts because `JOIN FETCH ci.product` pre-loaded `Product` into Hibernate's L1 cache before `findByIdForUpdate` ran, causing Hibernate to serve stale inventory under `PESSIMISTIC_WRITE`. Switching checkout line loading to a scalar projection (`productId`, `quantity`) fixed the bug immediately.
- Verified that Testcontainers tests exercise real PostgreSQL row locks, constraints, and `BigDecimal` rounding (`399.99 * 10% = 40.00 -> 359.99`) rather than mocking repositories or using H2.

## 10. What to Examine First with Two More Hours

1. **Idempotency payload hashing & TTL cleanup**: Store a SHA-256 request payload hash alongside `cart_id` on `idempotency_keys` (to reject same-key retries with a modified `couponCode`) and add TTL cleanup/archival of old keys.
2. **Lock timeout & retry ergonomics**: Add PostgreSQL `lock_timeout` / JPA timeout hints and test contention latency under higher thread counts.
3. **Security & observability**: Add Spring Security for `/api/admin/**`, Actuator health/readiness probes, and OpenAPI/Swagger documentation.
4. **Consistent snapshot reads for reporting**: Switch `AdminService.getReport` to `Isolation.REPEATABLE_READ` so the three aggregate queries (`orders`, `order_items`, `coupons`) observe one consistent MVCC snapshot if a checkout commits mid-report.
