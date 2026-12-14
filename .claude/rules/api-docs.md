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

- The V1 API reference is Spring REST Docs. Controller documentation tests (`ControllerDocsTest`
  subclasses, run by `restDocsTest`) write snippets from real MVC requests, and
  `core/core-api/src/docs/asciidoc/index.adoc` turns them into HTML. Every `/api/v1` handler must be
  documented, every input table its documentation test writes must be included once and whole (`[]`, no
  `lines` or other options, on document includes too; the check accepts only snippet, common-snippet, and
  document includes, each document once), and the request inputs its handler reads (path, query, header, cookie, and file part names,
  and whether it takes a body) must match those tables, optional ones the test never sends included; only the
  session cookie, which `SessionAuthFilter` reads outside handlers, may be documented without the handler
  reading it (`ApiDocumentationCoverageTest`, run by `restDocsCoverageTest` after `restDocsTest`). When the check cannot
  classify a new kind of handler parameter, teach it the parameter in `readProjectInputs`; do not skip it.
  `CommonErrorsDocumentationTest` documents the shared session, admin, path and query, JSON body,
  Content-Type, and cursor errors of every API. The input gate (`InputGateInterceptor`) reads only the query
  string, so MockMvc tests send query parameters with `queryParam` or in the URI; `param` values skip its checks.
- Keep field descriptions, nullability (`optional()` with a `nullValue()` assertion), error tables, and the
  AsciiDoc text aligned with actual behavior. Do not infer authentication from `@CurrentMemberId` alone.
- Update `docs/api/` guides when authentication, pagination, time semantics, or workflows change.
  Use synthetic examples and keep API-facing payment states distinct from internal operation states.
- `bootJar` packages the HTML and fails without it; production serves it without login at
  `https://api.airbob.cloud/docs/index.html`. A change to `core/core-api/src/docs/` deploys; a change to
  only documentation tests, snippet templates, or `tests/*` modules ships with the next deployment.
