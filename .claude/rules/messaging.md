---
paths:
  - "**/src/**/messaging/**/*"
  - "**/src/**/domain/operatoralert/**/*"
  - "**/src/**/domain/payment/**/*"
  - "docker/kafka/**/*"
  - "docker/debezium/**/*"
  - "clients/client-slack/**/*"
---

# Messaging, outbox, and operator alerts

Operations: `docs/operations/outbox-operations.md` and
`docs/operations/operator-alert-operations.md`.

## Events and outbox

- Outbox rows are insert-only. The Debezium connector treats any other operation on the table as
  fatal (`table.op.invalid.behavior: fatal`).
- Debezium publishes committed inserts with at-least-once delivery. Consumers must tolerate
  duplicate wake-up signals.

## Topics and listeners

- Adding a destination means changing `IntegrationEventDestination`, `init-topics.sh`, the
  listener's `autoCreateTopics = "false"`, and `MessagingDeploymentContractTest` together.
- Build listener container factories with `IntegrationEventKafkaListenerContainerFactoryBuilder`.

## Coupon issuance

`COUPON_ISSUANCE.events` breaks two rules of this file on purpose. Do not copy it to another flow, and do not
"fix" it back.

- No outbox: the coupon Redis confirms an issue before MySQL knows about it, so there is no business transaction
  to append in. Duplicates are normal and the consumer skips them.
- No retry topic: the whole batch is retried in place without end. A transient failure (MySQL down, deadlock) never
  reaches the DLT; only an issue that no retry can save does.
- Quarantine stays on the saving consumer; do not move it to a DLT consumer. Copies of one issue share a partition, so
  a separate consumer could quarantine an issue that was saved or retried in between.
- The saving group's committed offset means "saved or quarantined", and the rebuild relies on it. Never commit an offset
  before the save or the quarantine finishes, and keep both on the same `SAVING_GROUP`.

## Durable operator alerts

- A DLT handler that fails to record its incident nacks the record (`DltIncidentAcknowledger`) and never throws:
  `FAIL_ON_ERROR` skips a DLT record whose handler throws.
- Alerts contain closed kind/summary values and safe source coordinates. Do not include payloads,
  payment keys, provider responses, credentials, or exception messages.
- Slack delivery has its own main/retry/DLT stream and must never recursively alert from its DLT.
