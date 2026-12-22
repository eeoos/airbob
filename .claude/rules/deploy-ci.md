---
paths:
  - ".github/**/*"
  - "scripts/**/*"
  - "infra/**/*"
  - "docker/**/*"
  - "docker-compose*.yml"
  - "monitoring/**/*"
  - "load-test/**/*"
---

# Deployment, CI/CD, and the retired AWS performance lab

Comments in these files follow the comment rule of `docs/development/coding-convention.md` (the comment row of its
design table), as Java comments do.

## CI/CD

- PR CI and main CD reuse `ci.yml`. Keep the required `CI result` job unconditional and reject
  failed, cancelled, or unexpectedly skipped checks. CD must use the tested JAR from that exact
  main run and deploy the resulting image digest.
- `scripts/ci/scope.py` selects checks from the exact Git diff; `scripts/ci/test_scope.py` covers
  the classification.
- `scripts/README.md` identifies the deployment and CI tools. OCI CD and asset sync include only the
  five named deployment/operations scripts; any other script must not trigger an OCI deployment or
  be copied to its deployment directory.
- `bootJar` packages the REST Docs HTML as `/docs/index.html` and fails without it. Its AsciiDoc source
  (`core/core-api/src/docs/`) deploys like main code; a change to only REST Docs tests, snippet templates,
  or `tests/*` modules (build files included) does not deploy, and its documentation ships with the next deployment.
- `scripts/ci/contracts.py` runs in the `scope` job and fails CI when an applied Flyway migration is
  edited or deleted. `scripts/ci/test_workflows.py`, also in the `scope` job, keeps every GitHub Action
  pinned by a full commit SHA, `CI result` requiring every selected check, and CD deploying the tested
  JAR and the published image digest while the OCI job reads GHCR only with the workflow token.
- The `infrastructure` job runs `docker/mysql/tests/init-script-test.sh` against the MySQL init script.
  Keep that test outside `docker/mysql/init`: MySQL runs every script in that directory when it
  initializes a data directory.
- `scripts/ci/commit_messages.py` runs in the `scope` job on pull requests only and fails CI when a
  non-merge commit in `base..head` breaks the subject format of the commit message rule in
  `docs/development/coding-convention.md`.
- PR report: `ci.yml`'s `report` job collects deterministic facts read-only (`scripts/ci/pr_report.py`)
  and is not part of `CI result`; `pr-report.yml` (`workflow_run`, default-branch code) posts the one
  sticky comment. Never add `pull-requests: write` or `actions: read` to `ci.yml`: CD reuses it with
  `contents: read`, and a called workflow cannot request more than its caller grants.
- Claude review: `claude-review-request.yml` (`pull_request`, no permissions, runs nothing) marks
  same-repository, non-draft PRs only when the `claude-review` label is added, the first review included;
  opening, reopening, marking ready, or pushing does not request one. When it succeeds,
  `claude-review.yml` (`workflow_run`, default-branch code) runs `scripts/ci/claude_review.py` from main.
  The PR is fetched and read only as Git objects and
  API data, and the criteria and rules come from the default-branch commit the workflow runs, so a PR
  cannot change how it is reviewed; never check out, install from, or run anything from the PR head in
  that job. The criteria and rules go in the system prompt and the PR only in the user message, as
  material to review; the coding convention joins them only for a change to its checkers, its copies, or the convention itself
  (`CONVENTION_PATHS`). The job runs only when the event links exactly one PR. The run log, not the PR
  comment, is the review of record, because a PR's own workflow can post a look-alike comment. The script
  sends one review request to the Messages API with no tools (structured output; the SDK retries up to
  twice on connection errors and HTTP 408/409/429/5xx), logs the usage and then the
  review (or the unusable raw response, except a refused one) with workflow commands stopped around model
  output, and posts the result as a new PR comment; a usage footer it cannot read does not stop the post.
  Keep it tool-free and bounded by its size limits and `max_tokens`. It is informational, not part of
  `CI result`, and stays outside `ci.yml` for the same permission reason. Do not use
  `pull_request_target`: GitHub blocks it by default in public repositories from 2026-12-02. Do not switch
  to `anthropics/claude-code-action`: the monthly API credit does not cover runs that the action starts.
  The review job authenticates with workload identity federation. The rule accepts the subject
  `repo:eeoos/airbob:ref:refs/heads/main` only with `event_name` `workflow_run` and `workflow_ref`
  `eeoos/airbob/.github/workflows/claude-review.yml@refs/heads/main`; its IDs are repository variables.
  Do not add an API key secret, and keep `id-token: write` on that job only. Its Python packages are
  pinned by version and hash in `scripts/ci/claude-review-requirements.txt` and installed with
  `--require-hashes`; regenerate it with the `uv pip compile` command in `scripts/README.md`.
  Documentation-only PRs are skipped, but agent
  policy (`CLAUDE.md`, `AGENTS.md`, `.claude/`), the review criteria, and the coding convention are reviewed. Criteria and
  verdict records live in `docs/development/code-review.md` and `docs/development/ai-review-log.md`.

## OCI deployment

- The application base image is the `APP_BASE_IMAGE` default in `docker/app/Dockerfile`; CD passes no
  build argument. Every deployed Dockerfile pins its base images by digest through `ARG` defaults
  declared before the first `FROM` (`OciDeploymentContractTest`).
- `scripts/deploy-oci.sh` stops nginx and the app, starts infrastructure, runs the
  reservation-inventory preflight, creates topics (`kafka-topic-init` → `init-topics.sh`), stops
  Debezium, applies Flyway, restarts Debezium and registers the connector
  (`debezium-connector-init` → `register-connector.sh`), then starts the connector monitor, app, and
  nginx. Keep these gates and their order. Runbook: `docs/operations/oci-deployment-runbook.md`.

## Retired AWS performance lab

- App performance measurement ended on 2026-10-17. The AWS lab, the B dataset tools, and the
  `load-test/` scripts were retired on 2026-12-09 and live only in the tag `archive/aws-lab-20261209`
  (`fc1ed6a7`). Reproduce a result from that tag with the app, image, and dataset recorded in it. Do
  not restore experiment profiles, comparison APIs, archived runners, or their CI jobs.
- Exception: `load-test/` now holds only the local coupon issuance measurement, cut down from the tag for the
  `coupon-redis-kafka-issuance` change. It calls the public API with the production jar and has no CI job.
- `infra/aws/foundation` and `infra/aws/dns` stay frozen. The foundation state owns the public hosted
  zone of `airbob.cloud`, the production DNS, along with lab-era persistent resources. They have no CI
  checks, and their helper scripts are in the tag. Do not apply them or delete the hosted zone; replace
  them with a DNS-only root when the AWS account is cleaned up.
- Performance results stay in `docs/performance/`; links to the retired tools point at the tag commit.
