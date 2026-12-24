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

- Never delete a search document; overwrite it with the hidden document. A delete tombstone lasts only
  `index.gc_deletes` (60 s by default), and a later stale save could resurrect the document.
- The Logstash full reindex must write the same external version (`accommodation_search_version`) as event indexing.
- Do not increment `accommodation_search_version` earlier than just before commit, and do not add a foreign key to
  it: either makes a transaction that waits for the accommodation row deadlock with one that holds it.
- The `accommodations` alias must point to exactly one versioned write index.
