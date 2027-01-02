# Broker Buddy

Android app for grain-brokerage order handling, customer and mill coordination, payments, dispatch tracking, WhatsApp messaging and offline synchronisation with a central PC.

## Core app

- Record and manage customer orders, grain, brands, mills, bag quantities and rates.
- Track customer receipts and mill payments against orders.
- Review pending orders and mill-wise pending quantities.
- Manage mill and truck dispatch workflows.
- Keep the existing English / Marathi interface, light / dark themes and data export tools.
- The phone remains usable when the central PC is offline or unreachable.

The app deliberately keeps the day-to-day brokerage workflow focused. The separate business-intelligence dashboard and the accounts, purchase-invoice and expense screens have been removed from the user interface.

## WhatsApp Business

- WhatsApp Business API configuration is available from the More tab.
- A focused WhatsApp workspace lets the operator queue approved Meta template messages.
- A message is queued only after explicit customer opt-in is recorded.
- Message queue changes synchronise to the PC backend.
- The PC backend sends templates through Meta's WhatsApp Cloud API and receives delivery/read/failure status webhooks.

Actual sending requires a deployed HTTPS backend, valid Meta credentials, approved templates, a configured webhook and real-number testing. Keep Meta access tokens on the PC server; do not place them in the Android app.

## Offline PC synchronisation

- Android stores business data locally using Room and remains usable without the PC.
- WorkManager retries synchronisation when a network connection is available.
- Local changes are queued and synchronised when the PC server becomes reachable.
- The PC service stores versioned records and an append-only event feed.
- Stale edits are detected as conflicts instead of silently overwriting the server copy.
- The Android sync token is encrypted with Android Keystore.

The PC service is in `server/broker_buddy_server.py`. It is a sync/API service, not a desktop management application. See [server/README.md](server/README.md) for setup, HTTPS reverse-proxy requirements and WhatsApp environment variables.

## Development notes

- Database schema version 8 uses a destructive migration fallback from older test schemas. Installing this development build can clear local test data.
- The sync protocol currently supports the existing order, payment and dispatch records, as well as WhatsApp queue/status records. Some previously prototyped business record types remain in the internal schema/protocol but are no longer exposed as app screens.
- Legacy order, payment and dispatch IDs are local auto-incrementing integers, not globally collision-proof across multiple phones. Do not enable concurrent production writes from multiple devices until stable cross-device ID mapping is implemented and tested.
- Conflict detection exists, but an owner-facing conflict-resolution workflow is not yet implemented.
- Full backup/restore coverage, automatic scheduled backups, physical-device QA and multi-device offline/conflict testing remain outstanding.
- Employee login and role-based permissions are not implemented.

## Build

GitHub Actions runs the Android build and server syntax validation. Check the latest workflow run for the current result.
