---
paths:
  - "**/src/**/domain/coupon/**/*"
  - "**/src/**/controller/v1/coupon/**/*"
---

# Coupon issuance

Operations: `docs/operations/coupon-issuance-operations.md` and
`docs/operations/coupon-time-contract.md`.

## Quantity and time

- New coupons have positive finite quantities, validated in the application. Historical nullable
  quantity remains readable.
- Coupon business timestamps are stored/compared as UTC. API dates are `Instant` values with `Z`;
  the frontend formats them in `Asia/Seoul`.
- A sent `max_discount_amount` is at least 1 for either discount type; 0 is `C001`.
- Issuance reads "now" from the database (`select utc_timestamp(6)`), not from the application clock.

## Issuance

- The only issuance endpoint is `/api/v1/coupons/{couponId}/issue`. There is no strategy lookup,
  conditional-UPDATE issuance, RC issuance, composite unit table, or experiment endpoint; do not
  reintroduce them.
- Issuance uses only surrogate-key `coupon_issue_unit` rows and `REPEATABLE_READ`. A unit DELETE and
  `member_coupon` INSERT commit in one transaction. Never update the shared coupon counter on a
  `SKIP LOCKED` path.
- Each attempt reads the coupon policy with `FOR SHARE NOWAIT`; admin changes lock it with
  `FOR UPDATE`.
- Empty `SKIP LOCKED` results require a fresh-snapshot check: `CP002` is sold out, `CP012` is
  retryable contention.
- MySQL errors 3572 (NOWAIT), 1213 (deadlock), and 1205 (lock wait timeout) are retried. By default
  issuance makes up to 3 attempts within 250 ms (`coupon.issue.max-attempts`,
  `coupon.issue.retry-budget-ms`), each in a new transaction with a 1-second timeout, then returns
  `CP012`.
- `UNIQUE(member_id, coupon_id)` and whole-transaction rollback prevent duplicates.

## Quarantined issues

- Retry and cancel accept only `QUARANTINED` (`CP018` otherwise, `CP017` for an unknown ID), decided under the row lock.
- Cancel commits `CANCELING` first, then undoes Redis, then commits `CANCELED`. Never change Redis first: the number could
  go to another member while the issue can still be retried. After `CANCELING` is committed the API answers 200 and
  `CouponIssueCancelService.finishCanceling` finishes what failed.
- Undo issues that share a number in one script call. One at a time, an interrupted cancellation returns the number twice
  or never. A number also held by a saved or an unsettled quarantined issue, or over the total, is not returned.
- The rebuild locks the coupon row, then the quarantine rows. Do not lock the coupon row while holding quarantine rows.

## Changes after start

- "Started" means `issue_start_at` has been reached or an issued coupon exists. After that
  `Coupon.canUpdateAfterIssuanceStart` accepts only name and description, discount and usable-period
  changes in the member's favor, and an earlier `issue_end_at` (the way to stop a campaign). Any other
  change in the request rejects all of it with `CP014`.
- A value equal to the stored one is not a change, also for a past `issue_start_at` and for the quantity
  endpoint, which returns 200 before checking the start.

## Stock preparation

- Before `issue_start_at` only, preparation, quantity changes, and discard lock the coupon first.
  After start, there are no quantity changes or restocking.
- Never regenerate consumed stock or auto-reseed an issued campaign. Never treat Redis timestamps as
  proof of MySQL stock.

## Lists and status

- `member_coupon.created_at` is nonnull (V32). When repairing data, reconcile it from trusted
  issuance evidence; never invent dates.
- Campaign availability uses a correlated QueryDSL `EXISTS` on remaining `coupon_issue_unit` rows,
  without counting issued member coupons or locking stock. The issuance transaction revalidates
  availability.
- Owned coupon status comes only from use and the usable period (`USED`, `EXPIRED`, `UPCOMING`,
  `AVAILABLE`), not from the campaign's `is_active`.
- Issuance status keeps `UPCOMING` precedence, then `SOLD_OUT` only when `totalQuantity != null` and
  no stock remains, otherwise `OPEN`. Historical nullable quantity is a read compatibility rule.
