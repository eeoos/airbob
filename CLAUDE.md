# CLAUDE.md

Airbob is an accommodation booking platform. MySQL is authoritative for reservation inventory,
payment-operation state, and search projection input. Kafka records are wake-up signals, not domain
state. Write the README, `GLOSSARY.md`, `docs/`, `scripts/README.md`, and `openspec/` in Korean.

## Commands

- Do not change the formatter XML or the `eclipse-formatter` version; upgrading the formatter follows
  `docs/development/coding-convention.md` (a formatting-only commit).
- Do not narrow `./gradlew test`; CI runs it as the full test run.
- Before pushing code changes, run `./gradlew spotlessApply`, commit what it changes, and pass the full
  `./gradlew build` with no uncommitted changes. No hook formats, compiles, or tests for you.

## Module and package structure

The build follows team-dodn/spring-boot-java-template. Readiness-group membership stays in core-api's
`application*.yaml`, not in `support/monitoring`. `support/logging` selects `logback/logback-<profile>.xml`
by the single active profile, so a new profile needs its own logback file, and the `test` profile sets
`logging.config` in its test `application-test.yaml` because `@ActiveProfiles` does not change
`spring.profiles.active`. Its OpenTelemetry starter is for log trace correlation only; nothing is exported.
`clients/*` modules hold only HTTP transport (no Spring beans of their own); core-api owns their
properties, bean wiring, and the mapping of provider responses to domain outcomes.
Build outputs stay at the repository root (`build/libs/airbob.jar`) because deployment and CI read them there.
The layering rules and Business inputs and outputs (domain records) are in `docs/architecture/code-structure.md`;
follow it when adding or moving code. The finished migration and the decision on each template difference are
in `docs/architecture/migration-history.md`. JPA entities stay in core-api and are not split into
`core-enum`/`storage/db-core` (decided 2026-12-09); domain entities are domain models with their state-transition logic.

The ArchUnit store `core/core-api/src/test/resources/archunit_store` freezes legacy violations
(cross-domain repository use, domain cycles, entity → DTO/service). Never add entries to the store to make a
new violation pass; fixing a violation prunes it, so commit the shrunk store with the fix. Rules are written
only in `docs/development/coding-convention.md`; when you add or change one, update the places its
"규칙을 바꿀 때" section lists.

Do not recreate root `kafka/`, root `outbox/`, generic translator, or catch-all DLQ packages.
Domain Kafka adapters live beside their domain; reusable messaging contracts and infrastructure live under
`core/support/messaging/`.

## Cross-cutting rules

- Redis is never reservation authority: there is no external distributed reservation lock or
  best-effort Redis hold.
- Every mutation that can change an accommodation's search document publishes
  `AccommodationSearchRefreshRequestedV1`. A mutation that cannot does not: an edit to an unpublished
  accommodation, a non-thumbnail image, or a review change that keeps the review count and average.
- Integration events are appended through the transactional outbox (`OutboxWriter`) inside the
  business transaction. See `.claude/rules/messaging.md`.
- Coupon issuance is the only exception to both the outbox rule and "Kafka records are wake-up signals": its records
  are published directly and carry issues already confirmed in the coupon Redis but not yet saved in MySQL.
  Do not extend the exception to other flows.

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
- Kafka listeners that declare their own `autoStartup` ignore the `test` profile's global switch, so
  each needs its own flag set to `false` in `core/core-api/src/test/resources/application-test.yaml`.
- Do not weaken `test`-profile Kafka/scheduling isolation to make a focused test pass.

## Pull requests

Write PR titles and bodies with the `pr-description` skill; the format is `.github/pull_request_template.md`.
Write commit subjects by the "커밋 메시지" rule in
`docs/development/coding-convention.md`.

## AI code review

Before pushing a branch whose PR changes code (not only `docs/` or `*.md`; agent policy in `CLAUDE.md`,
`AGENTS.md`, `.claude/`, the review criteria `docs/development/code-review.md`, and the coding convention
`docs/development/coding-convention.md` count as code),
follow the `pr-ai-review` skill: a Codex review of the branch diff, then verify each finding, show the
verdicts to the user and wait for their confirmation before fixing, then fix and record. After the PR's
Claude review comment arrives, follow part B of the same skill.

## Agent skills

Specs and tasks live in OpenSpec (`openspec/`); there is no issue tracker or triage labels.

### Domain docs

Single-context: `GLOSSARY.md` at the repo root and `docs/adr/`. `/grill-with-docs` creates them when the
first term or decision is settled. If they exist, read them before exploring or writing an OpenSpec change,
use the glossary's terms, and point out any conflict with an ADR instead of silently overriding it.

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
