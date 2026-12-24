---
paths:
  - "**/src/main/resources/db/migration/**/*"
  - "**/src/test/java/**/migration/**/*"
  - "scripts/preflight-reservation-inventory-cutover.sh"
---

# Database migrations

- MySQL 8 with Flyway migrations under `core/core-api/src/main/resources/db/migration/`.
- Roll forward only. Do not rewrite applied migrations, and do not automatically roll a V25+
  database back to a pre-inventory binary. CI (`scripts/ci/contracts.py`) rejects an edit, deletion,
  or rename of a migration that exists on the base side.
- Schema constraints are NOT NULL, unique keys, and foreign keys. Value rules (allowed values, ranges, and conditions
  across columns) stay in the code; do not add CHECK constraints. V45–V50 dropped the ones V35 and V39–V43 had added;
  the earlier ones (V17, V19, V20, V23–V26) are reviewed with the reservation and payment code.
- Common-code references (`accommodation.type`, `accommodation_amenity.amenity_code`) have no foreign key by design
  (user decision): `common_code`'s key is `(group_code, code)`, so a foreign key would add a fixed group column to every
  referencing table and a reference check to every write. `CommonCodeReader` checks the code before the write instead
  (active code of an active group): `isValidCode` through the cache outside the transaction, then
  `readActiveCodesForShare`, a shared-lock read of the group and code rows after the accommodation row lock; keep it
  that way and do not add those foreign keys.
- Earlier cutovers required stopping older readers/writers and passing guards before specific
  versions (V25, V28, V29, V30, V31, V32, V53). Their procedures live in
  `docs/operations/reservation-inventory-cutover.md`, `docs/operations/coupon-issuance-operations.md`,
  and `docs/operations/coupon-time-contract.md`; read them before touching data those migrations
  guard.

## Migration notes

- V25: zero-reservation hard-cutover guard. It is not a database-level writer fence.
- V28: removes only the quote expiry constraint and column; keeps quote snapshots and checkout links.
- V29: coupon issue units and an immutable `issue_strategy` (dropped in V31); renames
  `redis_stock_prepared_at` to `stock_prepared_at`; blocks unreconciled Redis coupon preparation.
- V30: normalizes coupon business timestamps to UTC (audit timestamps were already UTC).
- V31: finalizes surrogate-key REPEATABLE_READ issuance; drops the composite unit table and the
  `issued_quantity`/`issue_strategy` columns.
- V34: drops the settlement and statistics tables (`settlement`, `settlement_history`,
  `daily_revenue_stats`) with the features; their data was not backed up and will be reloaded when the
  features are rebuilt. A binary that still has those entities fails `ddl-auto: validate`, so roll forward.
- V35: makes `wishlist.member_id`/`created_at` and `wishlist_accommodation.wishlist_id`/`accommodation_id`/
  `created_at` NOT NULL and limits `wishlist.status` to `ACTIVE`/`DELETED` (`chk_wishlist_status`, dropped in V45). It
  first deletes, without backup, the rows that break these rules and the links of such wishlists (legacy data is
  reloaded after the refactoring), and drops and re-adds the three foreign keys under the same names because MySQL
  cannot change a column in a foreign key from NULL to NOT NULL in an ALTER that copies the table, such as one that
  adds a CHECK (V39 avoids this with separate ALTERs). Older binaries already obey the rules.
- V36: drops the unused denormalized `wishlist.accommodation_count` and `representative_accommodation_id` (from V3)
  with an explicit `ALGORITHM=INSTANT`, so the migration fails instead of rebuilding the table if MySQL cannot drop
  them instantly. Entities stopped mapping them in #300, so a binary from #300 on still passes `ddl-auto: validate`
  after V36 (the OCI deploy stops the app before Flyway, so no binary runs during the migration itself).
- V36.1: adds `idx_payment_order_id`, a plain index on `payment.order_id`, so V37's self-join cleanup finds rows of
  the same order ID through the index. Without it MySQL rescans a range of smaller IDs for every payment row,
  so the time grows with the square of the row count. The 2026-12-12 production deploy ran V37 without it until
  GitHub cancelled the job after six hours. V37 was already on main and cannot be edited, and it never completed in
  production, so this version goes before it. A database that already applied V37 fails Flyway validation
  on V36.1 as an out-of-order pending migration. Recreate it if it can be thrown away; to keep its data, run
  Flyway once with `-outOfOrder=true`, which applies V36.1 and then V38, after which the default settings
  validate again.
- V37: adds `uk_payment_order_id`, a unique key on `payment.order_id`, with `ALGORITHM=INPLACE, LOCK=NONE`. The order ID
  is the payment's business identifier: one payment row per reservation, and the order ID is that reservation's UID,
  checked on confirmation. The order-ID payment lookup used to scan the whole table (21–30 s in production on
  2026-12-12). It first deletes, without backup, every legacy payment row that shares an order ID with a row of a
  smaller ID (current code cannot create such rows; legacy data is reloaded after the refactoring). No foreign key
  references `payment`; `payment_transaction.payment_id` is a logical reference, so ledger rows of deleted legacy
  payments stay. Older binaries keep running after V37 because they never write a duplicate order ID.
- V38: drops V36.1's `idx_payment_order_id`; `uk_payment_order_id` covers the same column.
- V39: moves the review rules that the code already keeps into the schema. `review.rating`/`content`/`member_id`/
  `accommodation_id`/`created_at` and `review_image.review_id`/`image_url`/`created_at` become NOT NULL, the rating is
  1–5 (`chk_review_rating`, dropped in V46), the status is `PUBLISHED`/`DELETE` (`chk_review_status`, dropped in V46;
  `HIDDEN` is gone from the code too), and a member has at most one published review per accommodation
  (`uk_review_member_accommodation_published`, whose last part is an expression that is NULL for deleted reviews, so
  those may repeat). That key starts with `member_id` and replaces the index `FK_review_member_id`; the foreign key
  keeps its name. It first deletes, without backup, the rows that break these rules (keeping the smallest ID of
  duplicated published reviews) and their image links, then rebuilds `accommodation_review_summary` from the remaining
  published reviews. The foreign keys are never dropped and everything that cannot run twice is in the last ALTER, so
  after a failure before that ALTER commits, `flyway repair` and another run are enough; if only the Flyway history
  write failed after it, compare the constraints with the history first. The unique key also serves the member foreign
  key, so deleting a review (`PUBLISHED` → `DELETE` changes the key) now takes a shared lock on the author's `member`
  row, after the write lock on the review; a key starting with `accommodation_id` would lock the accommodation row
  instead. V39 publishes no search refresh event: after it, run a full reindex
  (`docs/operations/logstash-reindex.md`), or search keeps the old review counts and averages. The detail cache
  expires by itself within 12 minutes. Older binaries already obey the rules.
- V40–V42: move the accommodation rules that the code already keeps into the schema, one table group per version so
  that each file has a single statement that cannot run twice, as its last. V40 (`accommodation`): `currency` and
  `created_at` become NOT NULL, the status is one of the four values compared in binary collation
  (`chk_accommodation_status`), the base price is 1–10,000,000 when present (`chk_accommodation_base_price`), the
  check-out time is not later than the check-in time (`chk_accommodation_stay_times`), a `PUBLISHED` row has a name,
  description, type, price, address, occupancy policy, and time zone (`chk_accommodation_published`), and an address
  or occupancy policy belongs to one accommodation (`uk_accommodation_address`, `uk_accommodation_occupancy_policy`,
  which replace the foreign keys' indexes). V41 (`accommodation_amenity`): accommodation, code, and count NOT NULL,
  count at least 1, one row per code (`uk_accommodation_amenity_code`, which replaces the foreign key's index). V42:
  image accommodation, URL, and creation time, the address's country, city, street, postal code, and coordinates, and
  all three occupancy counts become NOT NULL; the maximum is at least 1 and the infant and pet counts at least 0
  (`chk_occupancy_policy_counts`). They delete nothing; they fill a missing currency with `KRW` and a missing
  accommodation or image `created_at` with `updated_at` (on the 2026-12-17 local copy of production only one currency
  was missing and nothing else broke the rules). Name and description lengths stay out of the schema because Java and
  MySQL count emoji differently. Everything that cannot run twice is in each file's last ALTER, so after a failure
  before that ALTER commits, `flyway repair` and another run are enough; if only the Flyway history write failed after
  it, compare the constraints with the history first. Older binaries already obey the rules. Measured on 2026-12-17 in
  a separate local `mysql:8.4.11` container with the production compose options and production row counts (730,530
  accommodations, 4.5 million images, 11.1 million amenities): V40 took 25 s, V41 46 s, V42 13 s, and V43 0.1 s, about
  85 s in total. The last ALTER of each file copies its table (CHECK constraints need the COPY algorithm), and the
  deploy keeps public admission closed while it runs. V47–V49 dropped their CHECK constraints again.
- V43: adds `accommodation_search_version` (accommodation UID → search version, no foreign key, so that the
  increment never takes a shared lock on the accommodation row). Every transaction that requests a search refresh
  increments its accommodations' versions just before commit, once per accommodation and in UID order, after
  flushing pending JPA changes, so the version row is the transaction's last lock. Indexing reads the version with
  the document in one read-only transaction and writes or deletes with it as the Elasticsearch external version
  (`external_gte`). Documents written before V43 carry Elasticsearch internal versions that can exceed the new
  versions, so run a full reindex (`docs/operations/logstash-reindex.md`) after deploying it. Older binaries ignore
  the table but still write with Elasticsearch internal versions, which add one to a document's version on every
  write and can raise it past its number, so later event indexing of that accommodation may be skipped; if an older
  binary ran after V43, run a full reindex again once the new binary is back.
- V44: makes `member.email`/`password`/`nickname`/`role`/`created_at` and `member_history.role` NOT NULL (both
  `status` columns already were), limits `member.nickname` to `varchar(20)` like sign-up validation (MySQL counts code
  points and Java counts UTF-16 units, so every nickname the API accepts fits), and gives `member.email` the collation
  `utf8mb4_0900_as_ci`, which ignores differences in letter form such as case, character width, and circled or
  superscript forms (`user1`, full-width `user１`, and `user①` are the same member) but not accents: addresses that
  differ by an accent or `ß` are different members for sign-up and login. It treats fewer strings as equal than the
  old `utf8mb4_0900_ai_ci`, so existing emails cannot newly collide on `uk_member_email`. It deletes and fills
  nothing, so a legacy row that breaks these rules fails the ALTER (legacy data is deleted before the reload, not
  repaired). On the 2026-12-18 local copy of production (3,000,131 members and as many history rows) no required
  column was NULL, but 5,523 nicknames were longer than 20 characters, so V44 fails there with `Data too long` (strict
  mode) until those legacy rows are removed; it ships with the data reload. Both ALTERs copy their tables and can run
  twice. Measured on 2026-12-18 in a separate local `mysql:8.4.11` container with the production compose options and 3
  million members and history rows each: 15 s for `member` and 6 s for `member_history`. Older binaries already obey
  the rules; after V44 their login lookup also tells accented addresses apart.
- V45–V50: drop the ten CHECK constraints that V35 and V39–V43 added, one table per version: `wishlist` (V45),
  `review` (V46), `accommodation` (V47), `accommodation_amenity` (V48), `occupancy_policy` (V49), and
  `accommodation_search_version` (V50). Each file is a single `ALTER TABLE ... ALGORITHM=INSTANT`, a metadata change
  whose time does not depend on row counts; if MySQL cannot drop a constraint instantly the migration fails instead of
  copying the table, and after a failure before the ALTER commits, `flyway repair` and another run are enough; if only
  the Flyway history write failed after it, compare the constraints with the history first. The code keeps every rule
  they enforced (request validation, the status enums, the accommodation's check-in and check-out time validation and
  publish validation, and the search version write, which starts at 1 and adds 1), and no code reacts to a CHECK
  violation, so older binaries keep running after them. NOT NULL columns, unique keys, and foreign keys stay.
- V51: gives `common_code_group.group_code` and `common_code.group_code`/`code` the collation `utf8mb4_0900_bin`, so
  identifiers are equal only when every character is (case, accents, width, and trailing spaces all count;
  `utf8mb4_bin` is PAD SPACE and ignores trailing spaces), and makes both tables' `created_at` NOT NULL, keeping its
  default. The server stores and looks up identifiers in upper case, so case sensitivity changes no lookup of a stored
  upper-case value; a path value with an accent, a full-width letter, or a trailing space no longer finds a row (404).
  The comparison is stricter than `utf8mb4_0900_ai_ci`, so existing keys cannot newly collide. List order changes with
  it: `group_code` and, among codes with the same `sort_order`, `code` now sort by code point, which puts `_` after
  digits and letters (the old collation put it before them); the V6 seed has no equal `sort_order` within a group. MySQL cannot change the collation of a column in a foreign
  key (ERROR 3780), so V51 drops `fk_common_code_group` first and re-adds it under the same name in its last ALTER; the
  last two ALTERs copy their tables. Each statement commits on its own, so after a failure return to the state before
  V51, then run `flyway repair` and the migration again: if the second ALTER (the group table) failed, only the foreign
  key is missing, so re-add it under the same name; if the last ALTER (the code table) failed, the two columns' collations
  differ and the key cannot be added, so first change `common_code_group.group_code` back to `utf8mb4_0900_ai_ci`
  (`created_at` can stay NOT NULL; the rerun sets it again). It deletes and fills nothing, so a legacy row whose
  `created_at` is NULL, or a code whose group differs from its group row under the new comparison (an accented or
  full-width group the old comparison matched), fails an ALTER. The local copy of production data (2 groups, 46 codes,
  checked 2026-12-19 at V38) had no NULL `created_at` and every identifier matched `^[A-Z][A-Z0-9_]*$`. Older binaries
  keep running after it.
- V52: adds the schema of the batched coupon saving. `member_coupon` gets `issue_number` and `issued_at`
  (`ALGORITHM=INSTANT`) and `uk_member_coupon_issue_number (coupon_id, issue_number)` (`ALGORITHM=INPLACE, LOCK=NONE`).
  Both columns stay NULL-able because the old issuance path inserts without them until the switch; NULLs never collide
  in the unique key, and NOT NULL comes with the backfill (V53). New tables: `coupon_issue_quarantine` (one row per
  issue, keyed by member, campaign, and confirmation time; no foreign key, because it also holds issues of missing
  members and campaigns), `coupon_saved_count` (kept off the `coupon` row, where the INSERT's foreign key check takes
  a shared lock and two consumers updating the same row would deadlock), and `coupon_issue_outage` (one row, `id` 1).
  Each statement commits on its own, so after a failure drop the columns, key, and tables that the earlier statements
  created, then run `flyway repair` and the migration again. Older binaries ignore the new columns and tables.
- V53: switches issuance to the coupon Redis. It numbers existing `member_coupon` rows per campaign from 1 in
  `created_at, id` order, sets `issued_at` to `created_at`, makes both columns NOT NULL, fills `coupon_saved_count`, clears
  `stock_prepared_at` of campaigns whose `total_quantity` is NULL (they leave the list and issuance; owned coupons stay
  usable), drops `idx_member_coupon_coupon_id` (the foreign key uses `uk_member_coupon_issue_number`), and drops
  `coupon_issue_unit`. The UPDATE and the NOT NULL change grow with the row count (1,000,000 rows took about 22 seconds in
  a disposable `mysql:8.4.11` container, 2026-12-24). It cannot be rolled back: an older binary has no stock rows. Stop
  every older app first, and call the rebuild API after the new app starts, because issuance stays stopped until then; the
  order is in `docs/operations/coupon-issuance-operations.md`. Each statement commits on its own, and every statement but
  the last gives the same result when run again, so after a failure run `flyway repair` and the migration again. If only
  recording the history after the last statement (the index drop) failed, compare the schema with the history first.
