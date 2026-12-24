---
paths:
  - "**/src/main/resources/db/migration/**/*"
  - "**/src/test/java/**/migration/**/*"
  - "scripts/preflight-reservation-inventory-cutover.sh"
---

# Database migrations

- Roll forward only. Do not rewrite applied migrations, and do not automatically roll a V25+ database back to a
  pre-inventory binary.
- Schema constraints are NOT NULL, unique keys, and foreign keys. Value rules (allowed values, ranges, and conditions
  across columns) stay in the code; do not add CHECK constraints. The remaining ones (V17, V19, V20, V23–V26) are
  reviewed with the reservation and payment code.
- Common-code references (`accommodation.type`, `accommodation_amenity.amenity_code`) have no foreign key by design
  (user decision). `CommonCodeReader` checks the code before the write instead; do not add those foreign keys.
- Earlier cutovers required stopping older readers/writers and passing guards before specific
  versions (V25, V28, V29, V30, V31, V32, V53). Their procedures live in
  `docs/operations/reservation-inventory-cutover.md`, `docs/operations/coupon-issuance-operations.md`,
  and `docs/operations/coupon-time-contract.md`; read them before touching data those migrations
  guard.
- Write a migration's reason, failure recovery, and effect on older binaries in the SQL file's header comment. Add a
  note below only for a fact that the SQL file cannot show.

## Migration notes

- V39: deleting a review takes a shared lock on the author's `member` row, after the write lock on the review, because
  the unique key that serves the member foreign key changes. After V39 first runs, run a full reindex
  (`docs/operations/oci-deployment-runbook.md`).
- V40–V43 took about 85 s in total with production row counts (local container, 2026-12-17), and the deploy keeps public
  admission closed while they run.
- V43 ships together with the data reload that rebuilds the search index; do not deploy it alone onto an existing index
  (`docs/operations/accommodation-indexing-operations.md`).
- V44 fails with `Data too long` on legacy data: the 2026-12-18 local copy of production had 5,523 nicknames longer than
  20 characters. It ships with the data reload, after those rows are removed.
