# Reliable Checkout and Rewards Service

A Spring Boot 3 (Java 21, Maven) backend implementing transactional cart management, idempotent and race-condition-safe checkout, nth-order milestone single-use reward coupons, and reconciled admin reporting backed by PostgreSQL 16 and Flyway.

## Architecture Summary

- **API Layer (`controller/`)**: REST endpoints for catalog (`ProductController`), carts (`CartController`), checkout (`CheckoutController`), orders (`OrderController`), and admin operations (`AdminController`).
- **Service Layer (`service/`)**: Transactional business logic with PostgreSQL pessimistic row locking (`SELECT ... FOR UPDATE`), deterministic lock ordering (`productId ASC`), live DB re-pricing, and immutable order snapshots.
- **Persistence Layer (`entity/`, `repository/`, `db/migration/`)**: Spring Data JPA with `hibernate.ddl-auto: validate` and Flyway migrations defining strict `CHECK` and `UNIQUE` constraints.
- **Configuration (`config/RewardsProperties.java`)**: Externalized milestone interval (`REWARDS_NTH_ORDER`, default `5`) and discount percentage (`REWARDS_DISCOUNT_PERCENT`, default `10`).
- **Error Handling (`exception/GlobalExceptionHandler.java`)**: Uniform JSON error payload across validation, missing headers, 404s, 409 conflicts, and unexpected errors.

## Prerequisites

- Java 21
- Maven 3.9+
- Docker & Docker Compose (for local PostgreSQL 16 and Testcontainers tests)

## Setup & Run

1. **Start PostgreSQL 16**:
   ```bash
   docker compose up -d
   ```

2. **Run the application** (Flyway runs automatically on startup and seeds 5 products):
   ```bash
   mvn spring-boot:run
   ```

   Optional environment variables:
   - `DB_URL` (default: `jdbc:postgresql://localhost:5432/checkout_db`)
   - `DB_USERNAME` (default: `postgres`)
   - `DB_PASSWORD` (default: `postgres`)
   - `REWARDS_NTH_ORDER` (default: `5`)
   - `REWARDS_DISCOUNT_PERCENT` (default: `10`)
   - `SERVER_PORT` (default: `8080`)

3. **Run tests** (uses PostgreSQL Testcontainers to verify real row locks and constraints):
   ```bash
   mvn test
   ```

## Seeded Products

| ID | Name | Unit Price | Stock |
|----|------|-----------:|------:|
| 1 | Mechanical Keyboard | 120.00 | 10 |
| 2 | Wireless Mouse | 45.50 | 15 |
| 3 | USB-C Hub | 35.00 | 8 |
| 4 | 4K Monitor | 399.99 | 2 |
| 5 | Desk Mat | 25.00 | 20 |

## API Examples (`curl`)

### 1. List products (`200 OK`)
```bash
curl -i http://localhost:8080/api/products
```

### 2. Create cart (`201 Created`)
```bash
curl -i -X POST http://localhost:8080/api/carts
```

### 3. Get cart with live DB pricing (`200 OK` / `404 Not Found`)
```bash
curl -i http://localhost:8080/api/carts/<CART_ID>
```

### 4. Add item to cart (`200 OK` / `400` / `404` / `409`)
Increments quantity if the product is already in the cart.
```bash
curl -i -X POST http://localhost:8080/api/carts/<CART_ID>/items \
  -H "Content-Type: application/json" \
  -d '{"productId": 1, "quantity": 2}'
```
Negative/zero quantity (`400 Bad Request`):
```bash
curl -i -X POST http://localhost:8080/api/carts/<CART_ID>/items \
  -H "Content-Type: application/json" \
  -d '{"productId": 1, "quantity": 0}'
```

### 5. Update cart item quantity (`200 OK` / `400` / `404` / `409`)
Sets exact quantity.
```bash
curl -i -X PATCH http://localhost:8080/api/carts/<CART_ID>/items/1 \
  -H "Content-Type: application/json" \
  -d '{"quantity": 3}'
```

### 6. Remove cart item (`204 No Content` / `404` / `409`)
```bash
curl -i -X DELETE http://localhost:8080/api/carts/<CART_ID>/items/1
```

### 7. Checkout (`201 Created`, `200 OK` on idempotent retry, `400` / `404` / `409`)
```bash
curl -i -X POST http://localhost:8080/api/checkout \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: chk-12345" \
  -d '{"cartId": "<CART_ID>"}'
```
With reward coupon (case-insensitive trim):
```bash
curl -i -X POST http://localhost:8080/api/checkout \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: chk-67890" \
  -d '{"cartId": "<CART_ID>", "couponCode": "REWARD-ABCD1234"}'
```
Common error cases:
- Missing/blank `Idempotency-Key` -> `400` (`MISSING_IDEMPOTENCY_KEY`)
- Empty cart -> `400` (`EMPTY_CART`)
- Reuse `Idempotency-Key` with different `cartId` -> `409` (`IDEMPOTENCY_KEY_CONFLICT`)
- Double checkout of same cart with new key -> `409` (`CART_ALREADY_CHECKED_OUT`)
- Insufficient stock -> `409` (`INSUFFICIENT_INVENTORY`)
- Already-redeemed coupon -> `409` (`COUPON_NOT_AVAILABLE`)
- Unknown coupon -> `404` (`COUPON_NOT_FOUND`)

### 8. Get order (`200 OK` / `404 Not Found`)
```bash
curl -i http://localhost:8080/api/orders/<ORDER_ID>
```

### 9. Admin: Generate milestone coupon (`201 Created` / `409 Conflict`)
Issues one single-use coupon for the lowest unrewarded milestone (`n, 2n, 3n... <= placedOrders`).
```bash
curl -i -X POST http://localhost:8080/api/admin/coupons/generate
```
Returns `409` (`NO_ELIGIBLE_MILESTONE`) if no unrewarded milestone has been reached.

### 10. Admin: Reconciled report (`200 OK`, read-only)
```bash
curl -i http://localhost:8080/api/admin/report
```

## Uniform Error Contract

```json
{
  "code": "INSUFFICIENT_INVENTORY",
  "message": "Insufficient inventory for product 4 (4K Monitor): requested 3, available 2",
  "status": 409,
  "timestamp": "2026-12-19T16:20:00Z"
}
```
