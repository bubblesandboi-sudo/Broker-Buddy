# Broker Buddy central PC sync server

This is the initial LAN sync service for the Broker Buddy offline-first architecture.
It uses Python 3.10+ and SQLite; no Python packages are required.

## Start on the central PC

1. Install Python 3.10 or newer.
2. Create a long random secret (at least 32 characters).
3. Start the service:

PowerShell:
```powershell
$env:BROKER_BUDDY_SYNC_TOKEN = "replace-with-a-long-random-secret"
python .\server\broker_buddy_server.py
```

Linux:
```bash
export BROKER_BUDDY_SYNC_TOKEN="$(python -c 'import secrets; print(secrets.token_urlsafe(48))')"
python server/broker_buddy_server.py
```

The server listens on port 8765 and stores its database in `server/broker_buddy_sync.sqlite3`.
The database can be moved with `BROKER_BUDDY_DB`.

## API

- `GET /health`: liveness probe (no authentication).
- `POST /v1/sync/push`: bearer-authenticated batch of up to 100 events.
- `GET /v1/sync/pull?cursor=0&limit=200`: bearer-authenticated event feed.

Every event has a stable id, entity type/id, operation, base version and complete JSON payload.
The server is idempotent for event IDs and uses optimistic concurrency. A stale base version is
returned as a conflict with the current server payload; the server never silently overwrites it.
Clients should retain the local event, show the conflict and let an authorised owner resolve it.
The PC server's event sequence is the pull cursor.

## Network/security

Use a trusted private LAN or VPN. Do not expose port 8765 directly to the public internet.
For phone access, place the service behind an HTTPS reverse proxy, restrict inbound firewall rules
to the LAN/VPN, and use a unique high-entropy bearer token. The simple shared bearer token is a
bootstrap mechanism, not per-employee identity. Production deployment should add device enrolment,
per-device revocation, TLS certificate management, backups and server monitoring.

## Current boundary

This server is implemented and can accept/persist versioned events. The Android client still needs
to be connected to this protocol before phone changes will synchronise automatically. Until that
client is installed, the Android app continues to operate locally; do not treat the presence of
this server as proof that live synchronisation is active.

## WhatsApp Business API

The Android app can queue approved template messages only when customer opt-in is recorded.
The central PC server sends them through Meta's Cloud API; the Meta access token remains on the PC,
never in the APK.

Configure these additional environment variables on the PC:

- `WHATSAPP_ACCESS_TOKEN`: long-lived Meta system-user access token.
- `WHATSAPP_PHONE_NUMBER_ID`: the sending phone-number ID.
- `WHATSAPP_GRAPH_API_VERSION`: Graph API version enabled for your Meta app (default `v23.0`).
- `WHATSAPP_APP_SECRET`: Meta app secret used to verify webhook signatures.
- `WHATSAPP_VERIFY_TOKEN`: private string used for webhook subscription verification.

The Android worker posts queued messages to `POST /v1/whatsapp/send`. Configure the Meta webhook
callback as `https://your-host/webhook/whatsapp`, subscribe to message status updates, and use
the same verify token. The webhook validates `X-Hub-Signature-256` using the app secret and
publishes sent/delivered/read/failed status events back into the sync feed. Message sends are
idempotent by the app's local message ID. Meta template approval and the correct customer consent
remain mandatory; the app does not bypass the 24-hour customer-service window or template rules.

This backend is a starter integration. Complete Meta app verification, business verification,
template approval, production secret rotation, webhook availability monitoring and real-device
end-to-end testing before using it for live customer communications.
