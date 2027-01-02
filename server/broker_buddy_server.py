#!/usr/bin/env python3
"""Broker Buddy LAN sync server. Python 3.10+, standard library only.

Run on the central PC:
  BROKER_BUDDY_SYNC_TOKEN='replace-with-a-long-random-secret' python server/broker_buddy_server.py
By default it listens on 0.0.0.0:8765. Put it behind HTTPS on a trusted LAN/VPN
reverse proxy before connecting phones. Never expose this port directly to the public internet.
"""
from __future__ import annotations
import hmac
import json
import os
import sqlite3
import time
import uuid
import urllib.request
import urllib.error
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent
DB_PATH = Path(os.environ.get("BROKER_BUDDY_DB", ROOT / "broker_buddy_sync.sqlite3"))
TOKEN = os.environ.get("BROKER_BUDDY_SYNC_TOKEN", "")
HOST = os.environ.get("BROKER_BUDDY_HOST", "0.0.0.0")
PORT = int(os.environ.get("BROKER_BUDDY_PORT", "8765"))
MAX_BODY = 2 * 1024 * 1024


def connect():
    db = sqlite3.connect(DB_PATH, timeout=30)
    db.row_factory = sqlite3.Row
    db.execute("PRAGMA journal_mode=WAL")
    db.execute("PRAGMA foreign_keys=ON")
    return db


def initialise():
    with connect() as db:
        db.executescript("""
        CREATE TABLE IF NOT EXISTS records (
          entity_type TEXT NOT NULL, entity_id TEXT NOT NULL,
          version INTEGER NOT NULL, payload_json TEXT NOT NULL,
          deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL,
          PRIMARY KEY(entity_type, entity_id)
        );
        CREATE TABLE IF NOT EXISTS events (
          sequence INTEGER PRIMARY KEY AUTOINCREMENT,
          event_id TEXT NOT NULL UNIQUE, device_id TEXT NOT NULL,
          entity_type TEXT NOT NULL, entity_id TEXT NOT NULL,
          operation TEXT NOT NULL, version INTEGER NOT NULL,
          payload_json TEXT NOT NULL, created_at INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_events_sequence ON events(sequence);
        CREATE TABLE IF NOT EXISTS devices (
          device_id TEXT PRIMARY KEY, last_seen INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS whatsapp_messages (
          message_id TEXT PRIMARY KEY, provider_message_id TEXT UNIQUE,
          status TEXT NOT NULL, updated_at INTEGER NOT NULL, payload_json TEXT NOT NULL
        );
        """)


class Handler(BaseHTTPRequestHandler):
    server_version = "BrokerBuddySync/1.0"

    def send_json(self, status, payload):
        body = json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def send_text(self, status, value):
        body = str(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def append_event(self, db, event_id, device, entity_type, entity_id, operation, version, payload):
        payload_json = json.dumps(payload, separators=(",", ":"), ensure_ascii=False)
        db.execute("INSERT INTO events(event_id,device_id,entity_type,entity_id,operation,version,payload_json,created_at) VALUES(?,?,?,?,?,?,?,?)", (event_id, device, entity_type, entity_id, operation, version, payload_json, int(time.time())))

    def authorised(self):
        supplied = self.headers.get("Authorization", "")
        expected = "Bearer " + TOKEN
        return bool(TOKEN) and hmac.compare_digest(supplied, expected)

    def read_json(self):
        size = int(self.headers.get("Content-Length", "0"))
        if size < 2 or size > MAX_BODY:
            raise ValueError("Invalid request size")
        return json.loads(self.rfile.read(size))

    def do_GET(self):
        if self.path == "/health":
            return self.send_json(200, {"ok": True, "service": "Broker Buddy Sync", "time": int(time.time())})
        if self.path.startswith("/webhook/whatsapp"):
            from urllib.parse import urlparse, parse_qs
            q = parse_qs(urlparse(self.path).query)
            verify_token = os.environ.get("WHATSAPP_VERIFY_TOKEN", "")
            if verify_token and q.get("hub.mode", [""])[0] == "subscribe" and hmac.compare_digest(q.get("hub.verify_token", [""])[0], verify_token):
                return self.send_text(200, q.get("hub.challenge", [""])[0])
            return self.send_json(403, {"error": "webhook_verification_failed"})
        if not self.authorised():
            return self.send_json(401, {"error": "unauthorised"})
        if self.path.startswith("/v1/sync/pull"):
            from urllib.parse import urlparse, parse_qs
            q = parse_qs(urlparse(self.path).query)
            cursor = max(0, int(q.get("cursor", ["0"])[0]))
            limit = min(500, max(1, int(q.get("limit", ["200"])[0])))
            with connect() as db:
                rows = db.execute("SELECT sequence,event_id,device_id,entity_type,entity_id,operation,version,payload_json,created_at FROM events WHERE sequence>? ORDER BY sequence LIMIT ?", (cursor, limit)).fetchall()
            events = [dict(row) | {"payload": json.loads(row["payload_json"])} for row in rows]
            next_cursor = rows[-1]["sequence"] if rows else cursor
            return self.send_json(200, {"events": events, "cursor": next_cursor, "has_more": len(rows) == limit})
        return self.send_json(404, {"error": "not_found"})

    def do_POST(self):
        if self.path == "/webhook/whatsapp":
            return self.handle_whatsapp_webhook()
        if self.path == "/v1/whatsapp/send":
            if not self.authorised():
                return self.send_json(401, {"error": "unauthorised"})
            return self.handle_whatsapp_send()
        if self.path != "/v1/sync/push":
            return self.send_json(404, {"error": "not_found"})
        if not self.authorised():
            return self.send_json(401, {"error": "unauthorised"})
        try:
            body = self.read_json()
            device = str(body.get("device_id", "")).strip()
            events = body.get("events", [])
            if not device or not isinstance(events, list) or len(events) > 100:
                raise ValueError("device_id and up to 100 events are required")
            accepted, conflicts, rejected = [], [], []
            with connect() as db:
                db.execute("BEGIN IMMEDIATE")
                db.execute("INSERT INTO devices(device_id,last_seen) VALUES(?,?) ON CONFLICT(device_id) DO UPDATE SET last_seen=excluded.last_seen", (device, int(time.time())))
                for event in events:
                    try:
                        event_id = str(event["id"])
                        entity_type = str(event["entity_type"])
                        entity_id = str(event["entity_id"])
                        operation = str(event.get("operation", "UPSERT")).upper()
                        base_version = int(event.get("base_version", 0))
                        payload = event.get("payload", {})
                        if not event_id or not entity_type or not entity_id or operation not in ("UPSERT", "DELETE") or not isinstance(payload, dict):
                            raise ValueError("invalid event fields")
                        duplicate = db.execute("SELECT version FROM events WHERE event_id=?", (event_id,)).fetchone()
                        if duplicate:
                            accepted.append({"id": event_id, "version": duplicate["version"], "duplicate": True})
                            continue
                        current = db.execute("SELECT version,payload_json FROM records WHERE entity_type=? AND entity_id=?", (entity_type, entity_id)).fetchone()
                        current_version = current["version"] if current else 0
                        if current_version != base_version:
                            conflicts.append({"id": event_id, "entity_type": entity_type, "entity_id": entity_id, "expected_version": base_version, "current_version": current_version, "current_payload": json.loads(current["payload_json"]) if current else None})
                            continue
                        version = current_version + 1
                        payload_json = json.dumps(payload, separators=(",", ":"), ensure_ascii=False)
                        db.execute("INSERT INTO records(entity_type,entity_id,version,payload_json,deleted,updated_at) VALUES(?,?,?,?,?,?) ON CONFLICT(entity_type,entity_id) DO UPDATE SET version=excluded.version,payload_json=excluded.payload_json,deleted=excluded.deleted,updated_at=excluded.updated_at", (entity_type, entity_id, version, payload_json, 1 if operation == "DELETE" else 0, int(time.time())))
                        db.execute("INSERT INTO events(event_id,device_id,entity_type,entity_id,operation,version,payload_json,created_at) VALUES(?,?,?,?,?,?,?,?)", (event_id, device, entity_type, entity_id, operation, version, payload_json, int(time.time())))
                        accepted.append({"id": event_id, "version": version})
                    except (KeyError, TypeError, ValueError, json.JSONDecodeError) as exc:
                        rejected.append({"id": event.get("id", ""), "error": str(exc)})
                db.commit()
            return self.send_json(200, {"accepted": accepted, "conflicts": conflicts, "rejected": rejected})
        except (ValueError, json.JSONDecodeError) as exc:
            return self.send_json(400, {"error": str(exc)})

    def handle_whatsapp_send(self):
        access_token = os.environ.get("WHATSAPP_ACCESS_TOKEN", "")
        phone_id = os.environ.get("WHATSAPP_PHONE_NUMBER_ID", "")
        api_version = os.environ.get("WHATSAPP_GRAPH_API_VERSION", "v23.0")
        if not access_token or not phone_id:
            return self.send_json(503, {"error": "Meta WhatsApp credentials are not configured on the PC server"})
        try:
            body = self.read_json()
            message_id = str(body.get("message_id", "")).strip()
            recipient = str(body.get("recipient", "")).strip().replace("+", "")
            template = str(body.get("template_name", "")).strip()
            language = str(body.get("language_code", "en")).strip()
            parameters = body.get("parameters", [])
            opted_in = body.get("opt_in_recorded") is True
            if not opted_in:
                return self.send_json(403, {"error": "customer opt-in is required"})
            if not message_id or not recipient.isdigit() or not template or not isinstance(parameters, list):
                raise ValueError("message_id, international-format recipient, template_name and parameters are required")
            with connect() as db:
                previous = db.execute("SELECT provider_message_id,status FROM whatsapp_messages WHERE message_id=?", (message_id,)).fetchone()
            if previous and previous["provider_message_id"]:
                return self.send_json(200, {"provider_message_id": previous["provider_message_id"], "status": previous["status"], "duplicate": True})
            components = []
            if parameters:
                components.append({"type": "body", "parameters": parameters})
            graph_payload = {"messaging_product": "whatsapp", "to": recipient, "type": "template",
                "template": {"name": template, "language": {"code": language}, "components": components}}
            url = "https://graph.facebook.com/" + api_version + "/" + phone_id + "/messages"
            request = urllib.request.Request(url, data=json.dumps(graph_payload).encode(), headers={
                "Authorization": "Bearer " + access_token, "Content-Type": "application/json"}, method="POST")
            try:
                with urllib.request.urlopen(request, timeout=20) as response:
                    result = json.loads(response.read())
            except urllib.error.HTTPError as exc:
                details = exc.read().decode(errors="replace")
                return self.send_json(502, {"error": "Meta API rejected the message", "details": details[:1500]})
            provider_id = result.get("messages", [{}])[0].get("id", "")
            if not provider_id:
                return self.send_json(502, {"error": "Meta response did not contain a message ID"})
            payload = {"provider_message_id": provider_id, "status": "sent", "error": ""}
            with connect() as db:
                db.execute("INSERT OR REPLACE INTO whatsapp_messages(message_id,provider_message_id,status,updated_at,payload_json) VALUES(?,?,?,?,?)",
                    (message_id, provider_id, "sent", int(time.time()), json.dumps(payload)))
                self.append_event(db, str(uuid.uuid4()), "pc-server", "whatsapp_status", provider_id, "UPSERT", 1, payload)
            return self.send_json(200, {"provider_message_id": provider_id, "status": "sent"})
        except (ValueError, json.JSONDecodeError) as exc:
            return self.send_json(400, {"error": str(exc)})

    def handle_whatsapp_webhook(self):
        app_secret = os.environ.get("WHATSAPP_APP_SECRET", "")
        if not app_secret:
            return self.send_json(503, {"error": "WHATSAPP_APP_SECRET is not configured"})
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if size < 2 or size > MAX_BODY:
                raise ValueError("Invalid webhook body size")
            raw = self.rfile.read(size)
            supplied = self.headers.get("X-Hub-Signature-256", "")
            expected = "sha256=" + hmac.new(app_secret.encode(), raw, "sha256").hexdigest()
            if not hmac.compare_digest(supplied, expected):
                return self.send_json(401, {"error": "invalid_webhook_signature"})
            body = json.loads(raw)
            updates = []
            for entry in body.get("entry", []):
                for change in entry.get("changes", []):
                    for status in change.get("value", {}).get("statuses", []):
                        provider_id = str(status.get("id", ""))
                        state = str(status.get("status", "unknown"))
                        errors = status.get("errors", [])
                        error_text = json.dumps(errors, ensure_ascii=False)[:1000] if errors else ""
                        if provider_id:
                            updates.append((provider_id, state, error_text))
            with connect() as db:
                for provider_id, state, error_text in updates:
                    payload = {"provider_message_id": provider_id, "status": state, "error": error_text}
                    db.execute("UPDATE whatsapp_messages SET status=?,updated_at=?,payload_json=? WHERE provider_message_id=?",
                        (state, int(time.time()), json.dumps(payload), provider_id))
                    self.append_event(db, str(uuid.uuid4()), "pc-server", "whatsapp_status", provider_id, "UPSERT", 1, payload)
            return self.send_json(200, {"ok": True, "statuses_processed": len(updates)})
        except (ValueError, json.JSONDecodeError) as exc:
            return self.send_json(400, {"error": str(exc)})

    def log_message(self, fmt, *args):
        print("%s - %s" % (self.log_date_time_string(), fmt % args), flush=True)


if __name__ == "__main__":
    if len(TOKEN) < 32:
        raise SystemExit("Set BROKER_BUDDY_SYNC_TOKEN to a random secret of at least 32 characters.")
    initialise()
    print(f"Broker Buddy sync listening on {HOST}:{PORT}; database={DB_PATH}", flush=True)
    ThreadingHTTPServer((HOST, PORT), Handler).serve_forever()
