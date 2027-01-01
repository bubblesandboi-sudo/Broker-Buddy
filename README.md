# Broker Buddy

A clean, offline-first Android application for grain brokerage operations.

## Product direction

Broker Buddy starts as a standalone Android app using Room as its local database. It is deliberately structured for a future **local PC server** that will become the shared source of truth for multiple employee devices. No cloud provider is required.

## Architecture rules

- Compose UI must call repository interfaces, never Room DAOs directly.
- Room is the first storage implementation; a PC-synchronised implementation will be introduced behind the same repository contracts.
- Every business record uses a stable UUID string rather than an auto-incrementing integer.
- Mutable records carry `createdAt`, `updatedAt`, and (where relevant) `deletedAt` fields.
- The `sync_outbox` table is reserved from the first schema so offline mutations can later be replayed to the PC server.
- Pending mill tonnage and truck planning must include **only orders whose status is PENDING**. A DISPATCHED order means the truck has left the mill and must not be counted as pending.
- Currency is stored as integer paise to avoid floating-point rounding errors.
- Grain, brand and mill relationships are scoped: brand suggestions are keyed by mill + grain, not globally.
- Business data is never translated. Only interface labels are localised.

## Initial feature map

- Overview dashboard
- Orders with multiple grain/brand lines per order
- Customer payments and outstanding balances
- Mills and mill-scoped master data
- Pending-only truck planning and dispatch register
- Master-data management
- English / Marathi interface
- Light / dark themes
- JSON backup and restore
- Date-range reports and statistics

## Future PC server

The planned server is a local-network service hosted on the broker's PC. It will provide employee authentication, role-based permissions, central persistence, audit history, sync APIs and scheduled backups. Android devices will keep working offline and use the outbox to submit changes after reconnecting. The server will use record IDs and version metadata to detect concurrent edits instead of silently overwriting data.

## Build

The GitHub Actions workflow builds `app-debug.apk` on pushes to `main` and manual workflow dispatches.

## Current development status

This is the clean foundation stage. Navigation, the Room schema, indexes, offline-sync outbox, settings controls and CI workflow are present. The full business workflows are being implemented in stages; placeholder screens are not yet production features.
