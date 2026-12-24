---
paths:
  - "**/src/**/domain/reservation/**/*"
  - "**/src/**/domain/payment/**/*"
  - "**/src/**/domain/accommodation/**/*"
  - "**/src/**/controller/v1/accommodation/**/*"
  - "**/src/**/controller/v1/reservation/**/*"
  - "**/src/**/controller/v1/payment/**/*"
---

# Reservation inventory

Reservation status is the business state; `accommodation_inventory_day` is the exclusive date-ownership
model.

## Quote and checkout

- The public write contract is V1-only. Do not restore direct-create or reservation V2 compatibility paths.
- Quote creation never locks or consumes inventory; checkout revalidates everything.
- Quotes have no elapsed-time validity deadline or `quote_expires_at` response field. Quote data retention is
  separate from checkout validity and HOLD expiry.
- Checkout takes a short published-accommodation `FOR SHARE NOWAIT` snapshot, then locks only the
  requested date rows in primary-key order with `FOR UPDATE NOWAIT` under `READ_COMMITTED`.

## Transitions and cleanup

- Every existing-reservation transition locks reservation before its date rows. Payment entry moves
  owned `HOLD` rows to `OCCUPIED`. Definitive confirmation decline, successful cancellation, eligible
  mark-not-paid, and a guest releasing their own hold (`ReservationHoldCommandService`) release them.
  Retry, unknown outcome, manual review, cancellation pending, and cancellation failure retain
  ownership.
- Expired cleanup releases only `HOLD` rows still owned by that reservation. A newer checkout may
  atomically reclaim an expired hold, and stale cleanup must never clear the new owner.
- The lock order is accommodation → reservation → date rows. Accommodation deletion and schedule or location
  changes lock the accommodation row and then its reservations, so no flow may lock an accommodation row
  after a reservation.
- Do not lock those reservations through an index that contains `status` (V21, V33): depending on the plan,
  it can miss a reservation whose payment entry is mid-flight or deadlock with that payment's status update.
