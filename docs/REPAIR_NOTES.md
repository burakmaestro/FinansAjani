# Repair checkpoint

This branch is a non-destructive repair proposal based on `checkpoint-2026-12-01`.

The strategy simulator now emits one monthly detail per debt, attributes extra payments to the receiving debt, and accepts an explicit simulation start month. The advisor projection aggregates all debt rows and falls back to the contractual cash forecast when debts are excluded or explicit recurring debt-payment rules are present.

No database schema or migration was changed. The original checkpoint and main branch remain untouched.

Validation is performed by the Android verification workflow and must be completed before this branch is considered ready to merge. A local Android Studio build and device smoke test are still required.
