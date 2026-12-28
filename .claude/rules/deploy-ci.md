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
- Keep `docker/mysql/tests/init-script-test.sh` outside `docker/mysql/init`: MySQL runs every script in that
  directory when it initializes a data directory.
- Never add `pull-requests: write` or `actions: read` to `ci.yml`: CD reuses it with `contents: read`, and a called
  workflow cannot request more than its caller grants. The PR report and the Claude review therefore post from their
  own `workflow_run` workflows and are not part of `CI result`.
- Claude review (`claude-review.yml`, `scripts/ci/claude_review.py`): never check out, install from, or run anything
  from the PR head in that job, and keep the PR only in the user message, so a PR cannot change how it is reviewed.
  Keep the request tool-free and bounded by its size limits and `max_tokens`. Do not add an API key secret, and keep
  `id-token: write` on that job only. The run log, not the PR comment, is the review of record, because a PR's own
  workflow can post a look-alike comment.
- Do not use `pull_request_target`: GitHub blocks it by default in public repositories. Do not switch to
  `anthropics/claude-code-action`: the monthly API credit does not cover runs that the action starts.

## OCI deployment

- Keep the gates in `scripts/deploy-oci.sh` and their order. Runbook: `docs/operations/oci-deployment-runbook.md`.

## Retired AWS performance lab

- App performance measurement ended on 2026-10-17. The AWS lab, the B dataset tools, and the
  `load-test/` scripts were retired on 2026-12-09 and live only in the tag `archive/aws-lab-20261209`
  (`fc1ed6a7`). Reproduce a result from that tag with the app, image, and dataset recorded in it. Do
  not restore experiment profiles, comparison APIs, archived runners, or their CI jobs.
- Exception: `load-test/` now holds only local measurements: coupon issuance, cut down from the tag for the
  `coupon-redis-kafka-issuance` change, and the event detail, added for the `promotion-detail-cache` change. They call
  the public API with the production jar and have no CI job.
- `infra/aws/foundation` and `infra/aws/dns` stay frozen. The foundation state owns the public hosted
  zone of `airbob.cloud`, the production DNS, along with lab-era persistent resources. They have no CI
  checks, and their helper scripts are in the tag. Do not apply them or delete the hosted zone; replace
  them with a DNS-only root when the AWS account is cleaned up.
- Performance results stay in `docs/performance/`; links to the retired tools point at the tag commit.
