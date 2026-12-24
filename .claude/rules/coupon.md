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
- Issuance reads "now" from Redis `TIME` inside the issue script, so the period and the stock are judged at one moment. The
  campaign list and admin changes read it from the database (`select utc_timestamp(6)`). None of them uses the
  application clock.

## Issuance

- The only issuance endpoint is `/api/v1/coupons/{couponId}/issue`. There is no strategy lookup, stock-row table,
  `SKIP LOCKED` or conditional-UPDATE issuance, or experiment endpoint; do not reintroduce them.
- The dedicated coupon Redis judges and confirms an issue in one Lua script (`CouponIssuanceScripts`): it gives the
  number (the smallest returned one, else `last + 1`), writes the member record, and adds the issue to `pending` and
  `publish-due` together. Do not split the judgment into several commands or fall back to another Redis.
- A confirmed, sold-out, duplicate, not-started, or ended answer runs no MySQL query. MySQL is read only when the campaign
  has no issuance information in Redis, or is closed before its start.
- `CouponIssueService` runs the judgment, the MySQL read for a rejection reason, and the publish on one virtual thread per
  request, and answers 201 only after the broker's ack, or `CP015` 2 seconds after the start. The controller returns the
  `CompletableFuture`, so no request thread waits; do not block on it. An issue confirmed after the answer is still published.
- Answer 503 `CP012` only when the issue certainly did not happen (rejected before sending, an error reply, or MySQL down
  while reading a rejection reason). Anything unclear, unexpected exceptions included, is 503 `CP015`: a member told
  `CP012` must not receive a coupon.
- `GET /api/v1/coupons/{couponId}/issue` (`CouponIssueStatusService`) answers from the Redis member record. It reads MySQL only
  when the campaign has no issuance information, or is closed and the member has no record. When it cannot tell, answer
  503 `CP015`, never `NOT_ISSUED`: no `ready`, any Redis failure, MySQL down, or missing information before the campaign's
  end. It never records a stop cause and has no time limit of its own beyond the Redis client's.
- Without `ready` in Redis every campaign is stopped. The app never rebuilds by itself, because it cannot tell lost records
  from a wrong address; an admin calls `POST /api/v1/admin/coupon-issuance/rebuild`.
- MySQL is the last guard: `UNIQUE(member_id, coupon_id)`, `UNIQUE(coupon_id, issue_number)`, and the check of the number
  against the total before saving. A number that conflicts or is over the total quarantines that issue; an issue of a
  member who already holds the campaign's coupon is a duplicate delivery and is skipped as saved.
- `CouponIssuanceScheduler` runs republishing, reopening, stop monitoring, and cleanup on its own two-thread scheduler. A
  republish can wait 10 seconds for the broker, so do not merge the tasks into one or move them to a shared scheduler.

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

## Stock preparation and changes

- Preparation, every change to a prepared campaign before its start, discard, and an earlier `issue_end_at` after the start
  follow one order (`CouponCampaignChanger`): lock the coupon row, close the campaign in Redis, judge "started" and "issued"
  from what the close returned, change and commit MySQL, then lock the row again and reopen from the stored values
  (`CouponCampaignSynchronizer`). Do not change MySQL first: an unfavorable change could commit after issuance started.
- If the close fails, answer 503 `CP012` and change nothing. If the reopen fails, the change already succeeded: answer 200
  and leave the campaign in Redis `closed`; the 5-second task reopens it. A change rejected after the close reopens only an
  active campaign; an inactive one stays closed until that task removes it.
- Preparation, quantity changes, and discard are allowed only before `issue_start_at` and without an issued coupon, one not
  saved yet included. After the start there are no quantity changes or restocking.
- Call Redis while holding the coupon row lock, so the last committed values are what Redis keeps.

## Lists and status

- `member_coupon.created_at` is nonnull (V32). When repairing data, reconcile it from trusted
  issuance evidence; never invent dates.
- The list shows a campaign as sold out from `coupon_saved_count`, which the saving transaction increases. Do not count
  `member_coupon` rows per request, and do not read Redis: both lists answer while the coupon Redis is down. The count lags
  behind issuance, so the issue script decides the real availability.
- Owned coupon status comes only from use and the usable period (`USED`, `EXPIRED`, `UPCOMING`,
  `AVAILABLE`), not from the campaign's `is_active`.
- Issuance status keeps `UPCOMING` precedence, then `SOLD_OUT` only when `totalQuantity != null` and the saved count has
  reached it, otherwise `OPEN`. V53 made campaigns with a null quantity unprepared, so the list no longer shows them.
