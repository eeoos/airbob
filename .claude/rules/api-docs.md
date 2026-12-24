---
paths:
  - "**/src/**/api/**/*"
  - "**/src/**/dto/**/*"
  - "**/src/**/core/support/response/**/*"
  - "core/core-api/src/docs/**/*"
  - "**/src/test/resources/org/springframework/restdocs/**/*"
  - "tests/api-docs/**/*"
  - "docs/api/**/*"
---

# API documentation

- `ApiDocumentationCoverageTest` checks that every `/api/v1` handler and its request inputs are documented. When it
  cannot classify a new kind of handler parameter, teach it the parameter in `readProjectInputs`; do not skip it.
- Keep field descriptions, nullability (`optional()` with a `nullValue()` assertion), error tables, and the
  AsciiDoc text aligned with actual behavior. Do not infer authentication from `@CurrentMemberId` alone.
- Update `docs/api/` guides when authentication, pagination, time semantics, or workflows change.
  Use synthetic examples and keep API-facing payment states distinct from internal operation states.
- Production serves the HTML without login at `https://api.airbob.cloud/docs/index.html`. A change to
  `core/core-api/src/docs/` deploys; a change to only documentation tests, snippet templates, or `tests/*` modules
  ships with the next deployment.
