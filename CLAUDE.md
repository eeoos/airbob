# CLAUDE.md

Airbob is an accommodation booking platform. MySQL is authoritative for reservation inventory,
payment-operation state, and search projection input. Kafka records are wake-up signals, not domain
state. The README, `docs/` and `scripts/README.md` are written in Korean.

## Commands

- Run `./gradlew compileJava` after entity changes to regenerate QueryDSL Q-classes.
- Java code follows the Naver convention through Spotless. The edit hook formats each edited file.
  `spotlessCheck`, part of `./gradlew build`, fails on unformatted code and on the lint bans listed in
  `docs/development/coding-convention.md`; each failure names the ban and what to use instead.
  `./gradlew spotlessApply` fixes formatting but not the lint bans; change those by hand. The Stop hook
  runs `spotlessCheck`; the edit hook does not. Do not change the formatter XML or the `eclipse-formatter`
  version; upgrading the formatter follows `docs/development/coding-convention.md` (a formatting-only commit).
- `./gradlew test` needs Docker running (Testcontainers). `./gradlew unitTest` runs only the tests that start
  neither a Spring context nor a container (no Docker); `contextTest` runs those that do (`context` tag). `test`
  stays the full run that CI uses.
- Datasource and AWS credentials come from environment variables (`SPRING_DATASOURCE_*`, `AWS_*`,
  `CLOUDFRONT_DOMAIN`) supplied by `.env`.

## Module and package structure

The build is a multi-module Gradle project following team-dodn/spring-boot-java-template.
`core/core-api` is the only executable module and still holds all application code and resources,
including Flyway migrations. `support/monitoring` (`monitoring.yml`: actuator exposure, probes, metric
tags) and `support/logging` (`logging.yml`: log levels, and the `logback/logback-<profile>.xml` it selects
by the single active profile; the OpenTelemetry starter for log trace correlation only, nothing exported)
are imported by core-api's `spring.config.import`; readiness-group membership stays in core-api's
`application*.yaml`. A new profile needs its own logback file, and the `test` profile sets `logging.config`
in its test `application-test.yaml` because `@ActiveProfiles` does not change `spring.profiles.active`.
`clients/*` modules hold only HTTP transport (no Spring beans of their own); core-api owns their
properties, bean wiring, and the mapping of provider responses to domain outcomes.
Versions live in `gradle/libs.versions.toml`. Build outputs stay at the
repository root (`build/libs/airbob.jar`) because deployment and CI read them there. The API documentation
(Spring REST Docs HTML) ships inside that JAR under `BOOT-INF/classes/static/docs` and is served at `/docs/index.html`.
All application code is in the template layout: `core.api` (`controller.v1.<domain>`, `config`,
`security`), `core.domain.<domain>`, and `core.support`. The layering rules and Business inputs and outputs
(domain records) are in `docs/architecture/code-structure.md`; follow it when adding or moving code. The finished
migration and the decision on each template difference are in `docs/architecture/migration-history.md`. JPA
entities stay in core-api as domain models with their state-transition logic; they are not split into
`core-enum`/`storage/db-core` (decided 2026-12-09).

ArchUnit tests in `core/core-api/src/test/java/kr/kro/airbob/architecture` enforce the layer rules
strictly for `kr.kro.airbob.core..` and freeze legacy violations (cross-domain repository use,
domain cycles, entity → DTO/service) in `core/core-api/src/test/resources/archunit_store`. Never add
entries to the store to make a new violation pass; fixing a violation prunes it, so commit the
shrunk store with the fix. `CodingRulesTest`, `NamingRulesTest`, `TestNamingRulesTest` and
`TestClassificationRulesTest` enforce the code, naming and test classification rules in
`docs/development/coding-convention.md`; a failure message describes the broken rule.
`.claude/rules/java-conventions.md` lists what only review checks. Rules are written only in the convention
document; when you add or change one, update the places its "규칙을 바꿀 때" section lists.

Do not recreate root `kafka/`, root `outbox/`, generic translator, or catch-all DLQ packages.
Domain Kafka adapters live beside their domain (`core/domain/payment/messaging/`,
`core/domain/accommodation/cache/messaging/`, `core/domain/search/messaging/`); reusable contracts and infrastructure
live under `core/support/messaging/`. Operator alerts are the `core/domain/operatoralert/` domain.

## Cross-cutting rules

- Redis is used for sessions, caches, recently viewed accommodations, and the settlement-generation
  lock (Redisson). It is never reservation authority: there is no external distributed reservation
  lock or best-effort Redis hold.
- Every accommodation-related mutation publishes `AccommodationSearchRefreshRequestedV1`.
- Integration events are appended through the transactional outbox (`OutboxWriter`) inside the
  business transaction. See `.claude/rules/messaging.md`.

## Area rules

Area-specific invariants live in `.claude/rules/`. Each file loads automatically when you read or
edit a file that matches its `paths`. Before planning a change in an area, read its rule file
directly, even if you have not opened a matching file yet.

| Rule file | Covers |
|---|---|
| `reservation.md` | Date inventory, quote and checkout, transitions, expiry cleanup, host list query |
| `payment.md` | PaymentOperation workflow, execution fence, manual resolution |
| `coupon.md` | Coupon issuance, time contract, stock preparation, lists and status |
| `messaging.md` | Outbox, Debezium, Kafka topics and listeners, DLT, operator alerts |
| `search.md` | Search snapshot rebuild, indexing, alias |
| `cache.md` | Accommodation detail cache and its dedicated Redis |
| `deploy-ci.md` | CI/CD, OCI deployment gates, the retired AWS performance lab and the frozen DNS Terraform |
| `database.md` | Flyway migrations, roll-forward rules, migration notes |
| `api-docs.md` | REST Docs tests and AsciiDoc, API guides, the published `/docs/index.html` |
| `java-conventions.md` | Java naming, design and test rules that only review checks (any Java source) |

## Testing expectations

- Use real MySQL tests for date-row lock ordering, NOWAIT classification, expired-hold takeover,
  cleanup/checkout races, transaction rollback, and migration constraints.
- Use Embedded Kafka for main → retry → DLT behavior and header sanitation.
- The `test` profile disables scheduled execution, Kafka listener auto-startup, inventory startup
  seeding and retention, and search index bootstrap. Listeners that declare their own `autoStartup`
  ignore the global switch, so each needs its own flag set to `false` in
  `core/core-api/src/test/resources/application-test.yaml`.
- Do not weaken `test`-profile Kafka/scheduling isolation to make a focused test pass.

## Pull requests

Write PR titles and bodies with the `pr-description` skill; the format is `.github/pull_request_template.md`.
Write commit subjects as `<type>: <Korean summary>` by the "커밋 메시지" rule in
`docs/development/coding-convention.md`; CI checks every non-merge commit of a PR (`scripts/ci/commit_messages.py`).

## AI code review

Before pushing a branch whose PR changes code (not only `docs/` or `*.md`; agent policy in `CLAUDE.md`,
`AGENTS.md`, `.claude/`, the review criteria `docs/development/code-review.md`, and the coding convention
`docs/development/coding-convention.md` count as code),
follow the `pr-ai-review` skill: a Codex review of the branch diff, then verify each finding, show the
verdicts to the user and wait for their confirmation before fixing, then fix and record. After the PR's
Claude review comment arrives, follow part B of the same skill.

## Behavioral guidelines

Behavioral guidelines to reduce common LLM coding mistakes. Merge with project-specific instructions as needed.

**Tradeoff:** These guidelines bias toward caution over speed. For trivial tasks, use judgment.

### 1. Think Before Coding

**Don't assume. Don't hide confusion. Surface tradeoffs.**

Before implementing:
- State your assumptions explicitly. If uncertain, ask.
- If multiple interpretations exist, present them - don't pick silently.
- If a simpler approach exists, say so. Push back when warranted.
- If something is unclear, stop. Name what's confusing. Ask.

### 2. Simplicity First

**Minimum code that solves the problem. Nothing speculative.**

- No features beyond what was asked.
- No abstractions for single-use code.
- No "flexibility" or "configurability" that wasn't requested.
- No error handling for impossible scenarios.
- If you write 200 lines and it could be 50, rewrite it.

Ask yourself: "Would a senior engineer say this is overcomplicated?" If yes, simplify.

### 3. Surgical Changes

**Touch only what you must. Clean up only your own mess.**

When editing existing code:
- Don't "improve" adjacent code, comments, or formatting.
- Don't refactor things that aren't broken.
- Match existing style, even if you'd do it differently.
- If you notice unrelated dead code, mention it - don't delete it.

When your changes create orphans:
- Remove imports/variables/functions that YOUR changes made unused.
- Don't remove pre-existing dead code unless asked.

The test: Every changed line should trace directly to the user's request.

### 4. Goal-Driven Execution

**Define success criteria. Loop until verified.**

Transform tasks into verifiable goals:
- "Add validation" → "Write tests for invalid inputs, then make them pass"
- "Fix the bug" → "Write a test that reproduces it, then make it pass"
- "Refactor X" → "Ensure tests pass before and after"

For multi-step tasks, state a brief plan:
```
1. [Step] → verify: [check]
2. [Step] → verify: [check]
3. [Step] → verify: [check]
```

Strong success criteria let you loop independently. Weak criteria ("make it work") require constant clarification.

---

**These guidelines are working if:** fewer unnecessary changes in diffs, fewer rewrites due to overcomplication, and clarifying questions come before implementation rather than after mistakes.
