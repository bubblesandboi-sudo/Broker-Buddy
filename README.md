# Broker Buddy

Android application for grain brokerage operations, with an offline-first local database and a central-PC synchronisation service.

## Current architecture

- Android uses Jetpack Compose and Room. The phone remains usable without the PC.
- Room schema version 8 includes order, payment, dispatch and the new business-accounting/operations tables.
- The version 8 database intentionally uses destructive migration from older test schemas. Installing this development build can clear local test data.
- Existing order and payment screens still use legacy rupee-valued `Double` fields. New purchase, expense, party ledger and brokerage tables use integer paise. A full money-type unification remains a follow-up task.
- Main order, payment and dispatch writes enqueue full JSON events transactionally through the Room DAO.
- Business records have a local sync outbox, audit entries and optimistic server version tracking.
- The PC sync service stores versioned entity records and an append-only event feed. Stale edits are reported as conflicts instead of silently replacing the server copy.
- Android WorkManager attempts sync on connected networks, and keeps working locally when the PC is unavailable.
- Sync access tokens are encrypted with Android Keystore.
- Only pending / partially dispatched quantities are used by the new partial-dispatch planner. Dispatched orders are not counted as pending mill tonnage.

## Implemented business screens

- Business intelligence: sales, receipts, receivables, recorded mill purchases/payments, expenses, brokerage and contribution on orders with linked purchase invoices.
- Party records for customers, mills and transporters, including credit limit and payment terms.
- Mill purchase invoices and supplier payable estimates.
- Operating expenses with category, date, payee, payment method and reference.
- Vehicle profiles with payload limits and driver details.
- Partial dispatch allocation, with remaining order quantity retained.
- Mill quote register with validity, stock and minimum-order details.
- Brokerage calculations by bag, quintal, tonne, percentage or manual amount.
- Party ledger entries and receipt allocation across multiple orders.
- Delivery confirmation with received, short and damaged bag quantities.
- WhatsApp template-message queue with explicit customer opt-in.
- Audit trail for the new business record operations.
- English / Marathi UI, light / dark themes, existing order/payment workflows and current exports.

## PC sync server

The server is in `server/broker_buddy_server.py` and uses Python 3.10+ standard library plus SQLite.

See [server/README.md](server/README.md) for setup, HTTPS reverse-proxy requirements, sync protocol and WhatsApp Cloud API environment variables.

The Android sync client currently supports orders, payments, dispatches, parties, purchase invoices, expenses, vehicles, mill quotes, brokerage, ledger entries, receipt allocations, delivery confirmations and WhatsApp message/status records.

## Important boundaries before live business use

- Employee records exist in the schema, but employee login and enforced role-based permissions are not yet implemented. Do not use this build as a staff access-control system.
- The PC service is an event/version store; it does not yet provide a full desktop accounting UI.
- Conflicts are detected and surfaced, but an owner-facing conflict-resolution workflow is still required.
- Legacy order, payment and dispatch primary keys are local auto-incrementing integers. They are not yet globally collision-proof across multiple phones. Do not connect multiple active devices for concurrent production writes until a stable cross-device ID mapping is implemented and tested.
- The current JSON backup/restore flow has not yet been expanded to include every new business table, audit event, sync state and WhatsApp record.
- Automatic scheduled backups and full restore verification are still required.
- Customer ageing, mill performance and retention analytics have calculation foundations but need complete UI/reporting.
- WhatsApp Cloud API sending requires valid Meta credentials, approved templates, customer opt-in and a publicly reachable HTTPS webhook. The app must be tested against a real Meta test number before production use.
- No end-to-end multi-device conflict test or physical-device QA is claimed until those tests are run.

## Build and tests

GitHub Actions validates the Python server syntax, runs Android unit tests and builds the signed release APK. See the Actions run attached to the current pull request for the latest result.
