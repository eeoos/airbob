---
paths:
  - "**/src/**/domain/coupon/**/*"
  - "**/src/**/controller/v1/coupon/**/*"
---

# Coupon issuance

Operations: `docs/operations/coupon-issuance-operations.md` and
`docs/operations/coupon-time-contract.md`.

"Campaign" here, in class names and in the Redis keys is one 회차 (a `coupon` row). Documents and API text say 회차.

## Quantity and time

- Historical nullable quantity remains readable.
- Moments, such as a campaign's issue and use times, are stored/compared as UTC and sent as `Instant` values with `Z`;
  the frontend formats them in `Asia/Seoul`. Calendar dates and times of day that repeat every day are not moments:
  keep them as Korean local values in the database and the API, and never convert them to UTC.
- Each decision has one clock. Issuance uses Redis `TIME`; the event list, the event detail and admin changes use the database
  clock; only the status of owned coupons and their use in a reservation use the application clock. The event detail adds the
  time elapsed since it read the database clock, measured with the monotonic clock and never with the application's calendar clock.

## Issuance

- The only issuance endpoint is `/api/v1/coupons/{couponId}/issue`. There is no strategy lookup, stock-row table,
  `SKIP LOCKED` or conditional-UPDATE issuance, or experiment endpoint; do not reintroduce them.
- Keep the judgment and confirmation in one Lua script. Do not split it into several commands or fall back to
  another Redis.
- A confirmed, sold-out, duplicate, not-started, or ended answer runs no MySQL query. MySQL is read only when the campaign
  has no issuance information in Redis, or is closed before its start while not suspended.
- 201 means the broker acked the issue. An issue confirmed after a `CP015` answer is still published. Do not block
  the request thread on the result.
- Answer 503 `CP012` only when the issue certainly did not happen (rejected before sending, an error reply, or MySQL down
  while reading a rejection reason). Anything unclear, unexpected exceptions included, is 503 `CP015`: a member told
  `CP012` must not receive a coupon.
- `GET /api/v1/coupons/{couponId}/issue` answers 503 `CP015`, never `NOT_ISSUED`, whenever it cannot tell.
- Without `ready` in Redis every campaign is stopped. The app never rebuilds by itself, because it cannot tell lost records
  from a wrong address; an admin calls `POST /api/v1/admin/coupon-issuance/rebuild`.

## Quarantined issues

- The rebuild locks the coupon row, then the quarantine rows. Do not lock the coupon row while holding quarantine rows.

## Campaign changes

- Turning the event off stops all of its campaigns and can be undone. An earlier `issue_end_at` stops one started
  campaign for good.
- Close the campaign in Redis before changing MySQL, then reopen it from the stored values. Do not change MySQL
  first: an unfavorable change could commit after issuance started. Turning an event on or off follows the same order,
  so no issue is confirmed after the admin receives 200.
- Lock the event row, then the campaign rows in ID order, then the quarantine rows. Turning an event on or off takes the
  event `FOR UPDATE`; preparing, changing, reopening and rebuilding a campaign take it `FOR SHARE`, because an event read
  without a lock could reopen a campaign after the event was turned off. The 5-second job skips locked rows. Saving
  issues never touches the event row.
- A transaction that waits for these locks and then reads issues without locking runs in `READ_COMMITTED`; otherwise it
  misses issues saved while it waited.
- In the campaign hash, `closed` means "being changed" and `suspended` means "the event is off". Turning an event off
  keeps the issuance records: removing them would need a rebuild to turn it on again.
- Every close writes a new value to `closed`, and an open or a removal works only on the value it read under the row locks.
  A timed-out command can run after another app closed the campaign again, so do not open or remove one without that check.
- A campaign of a turned-off event still needs its issuance records, so a rebuild restores it as suspended, but it is
  not visible to members: without records its issue request is 404 `CP001` and leaves no alert.

## Daily event

- The app never opens a day late by itself. A campaign not prepared by its issue start stays closed until an admin moves
  its `issue_start_at` later on the same day.
- Deleting today's campaign while the event is on recreates it, until the event's issue start. A rest day is an
  inactive campaign on that date.

## Lists

- `member_coupon.created_at` is nonnull (V32). When repairing data, reconcile it from trusted
  issuance evidence; never invent dates.
- The event detail shows a campaign as sold out from `coupon_saved_count`, which the saving transaction increases. Do not count
  `member_coupon` rows per request, and do not read Redis: the event list, the event detail, the
  member coupon list and the admin campaign list answer while the coupon Redis is down. The count lags
  behind issuance, so the issue script decides the real availability.
- The event detail reuses what it read for one second in each app. Cache the data it read, never the finished response: a
  cached response would show an issue start or end late. Do not evict it on admin changes: that reaches only one app, and
  the specs already allow one second.
