---
paths:
  - "**/src/**/domain/payment/**/*"
  - "**/src/**/controller/v1/payment/**/*"
  - "clients/client-toss-payments/**/*"
---

# Payment confirmation and cancellation

Read `docs/operations/payment-operation-runbook.md` before changing failure or rollback behavior.

## Workflow

- API transactions lock the reservation row before its inventory date rows (cancellation also locks
  the payment row).
- Call Toss Payments outside a DB transaction, while holding the operation's execution fence.
- Inquire about an unknown provider outcome before considering another command.

## Execution fence

- Invoke the fence only when no transaction is active.
- `P007` means fence-protected work never started. Post-action lock/connection cleanup failures are
  logged with stable metadata and must not replace a committed result.

## Manual resolution

- Manual reconciliation is inquiry-only. There is no mark-paid endpoint; mark-not-paid is allowed
  only for an eligible confirmation with closed reason/evidence validation, and its transaction
  must commit while holding the same execution fence.
