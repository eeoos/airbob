---
paths:
  - "**/src/**/domain/accommodation/cache/**/*"
---

# Accommodation detail cache

- General Redis and the dedicated accommodation-cache Redis remain separate dependencies.
- Keep the permit comparison and the cache write in one Lua script (`AccommodationDetailRedisStore`).
  Otherwise a load that started before an invalidation can write stale data back.
