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

- Use `core.support.messaging.event.IntegrationEvent` and `EventDescriptor`; encode/decode with
  `IntegrationEventCodec`.
- Append via `core.support.messaging.outbox.application.OutboxWriter` inside the business transaction. Its
  implementation (`JpaOutboxWriter`) uses mandatory transaction propagation.
- Outbox rows are insert-only. The Debezium connector treats any other operation on the table as
  fatal (`table.op.invalid.behavior: fatal`).
- Debezium publishes committed inserts with at-least-once delivery. Consumers must tolerate
  duplicate wake-up signals.
- The EventRouter transform is guarded by a `TopicNameMatches` predicate for
  `airbob_outbox.airbobdb.outbox`; heartbeat and connector metadata records bypass the transform.
- Coupon issuance is the one exception to the outbox: see "Coupon issuance" below.
- Outbox row count and oldest-row age describe retention footprint, not delivery backlog. Check
  Connect tasks, heartbeat freshness, topic ingress, and consumer lag for delivery health.

## Topics and listeners

- Topic auto-creation is disabled. `docker/kafka/init-topics.sh` creates every main, retry, and DLT
  topic with the same partition count (3) and asserts it (`COUPON_ISSUANCE.events` has no retry topic).
  `scripts/deploy-oci.sh` creates topics before Flyway and registers the Debezium connector after it (see
  `deploy-ci.md`).
- Adding a destination means changing `IntegrationEventDestination`, `init-topics.sh`, the
  listener's `autoCreateTopics = "false"`, and `MessagingDeploymentContractTest` together.
- Build listener container factories with `IntegrationEventKafkaListenerContainerFactoryBuilder`.
  It wires `PrimaryTopicHeaderSanitizingInterceptor`, which strips retry headers from primary topics.

## Coupon issuance

`COUPON_ISSUANCE.events` breaks two rules of this file on purpose. Do not copy it to another flow, and do not
"fix" it back.

- No outbox: the coupon Redis confirms an issue before MySQL knows about it, so there is no business transaction
  to append in. `CouponIssuePublisher` sends directly with its own producer, and the record carries the confirmed
  issue itself, not a wake-up signal. An issue whose publish failed stays in Redis `publish-due` and
  `CouponIssueRepublishService` publishes it again, so duplicates are normal and the consumer skips them.
- No retry topic: `CouponIssueListener` saves up to 500 records in one transaction and
  `CouponIssueBatchErrorHandler` retries the whole batch in place after 1, 2, 4, then every 5 seconds, without end.
  A transient failure (MySQL down, deadlock) never reaches the DLT.
- Only an issue that no retry can save goes to the DLT, that record alone: unreadable message, missing member,
  missing campaign, number owned by another member, number over the total. The listener names the record with
  `BatchListenerFailedException` and `UnsavableCouponIssueException`, which must stay without a cause because the
  error handler classifies by the innermost cause. Any other exception is treated as transient.
- The error handler overrides `handleBatch` because the framework treats every failure inside its batch retry
  loop as transient: a bad record first seen after MySQL recovers would block the partition forever.
- The DLT record carries the cause and the source coordinates in headers and no exception text. Its consumer writes
  the quarantine row and the alert in one transaction, then removes the issue from Redis `pending`, and acks
  only after both. The alert is appended only when the row becomes `QUARANTINED`. If even the issue ID header is
  unreadable, it only alerts.

## Durable operator alerts

- Payment manual-review transitions, manual-resolution actions, and payment/search/cache/coupon DLT
  incidents append an operator-alert event transactionally.
- DLT handlers record the incident in their own transaction (the alert append; for payment also the
  quarantined generation's redispatch, for coupons also the quarantine row) and ack the DLT record only after it
  commits (`DltIncidentAcknowledger`). When any part of that recording fails they nack the record for a
  retry interval instead of throwing: `FAIL_ON_ERROR` skips a DLT record whose handler throws, so
  the incident would be lost.
- An alert's source coordinates are the original topic, partition, and offset only when all three
  headers are present and the topic is the trusted one; otherwise they are the DLT record's own.
- Alerts contain closed kind/summary values and safe source coordinates. Do not include payloads,
  payment keys, provider responses, credentials, or exception messages.
- Slack delivery has its own main/retry/DLT stream and must never recursively alert from its DLT.
