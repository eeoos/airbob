---
paths:
  - "**/src/**/search/**/*"
  - "docker/elasticsearch/**/*"
  - "docker/logstash/**/*"
  - "scripts/reindex-accommodations.sh"
---

# Search indexing

Operations: `docs/operations/accommodation-indexing-operations.md` and
`docs/operations/logstash-reindex.md`.

- `AccommodationSearchRefreshRequestedV1` carries only the accommodation UID.
- `AccommodationSearchSnapshotReader` rebuilds the current document from MySQL in its own read-only
  transaction. `AccommodationIndexingService` writes to Elasticsearch after that transaction ends.
- `AccommodationIndexingService` saves a full document when the accommodation is currently `PUBLISHED` and a
  hidden document (`id` and `status` only) otherwise; search filters on `status = PUBLISHED`. It never deletes a
  document, because a delete tombstone lasts only `index.gc_deletes` (60 s by default) and a later stale save
  could resurrect it. A UID with no accommodation row writes nothing.
- The write carries the accommodation's search version (`accommodation_search_version`, V43) as the Elasticsearch
  external version (`external_gte`), read in the same snapshot transaction as the document. A write that meets a
  newer document is skipped, not retried. The Logstash full reindex writes every accommodation the same way.
- `OutboxAccommodationSearchRefreshPublisher` registers the version increment for just before commit
  (`AccommodationSearchVersionWriter`) and appends the event only on the transaction's first request for that
  UID, so one transaction leaves one event per accommodation. The version row is the transaction's last lock.
  Do not increment it earlier or add a foreign key to it: either makes a transaction that waits for the
  accommodation row deadlock with one that holds it.
- The `accommodations` alias must point to exactly one versioned write index. Alias bootstrap gates
  consumer startup; full reindex builds a new version index and atomically swaps the alias.
