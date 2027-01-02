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

    def log_message(self, fmt, *args):
        print("%s - %s" % (self.log_date_time_string(), fmt % args), flush=True)


if __name__ == "__main__":
    if len(TOKEN) < 32:
        raise SystemExit("Set BROKER_BUDDY_SYNC_TOKEN to a random secret of at least 32 characters.")
    initialise()
    print(f"Broker Buddy sync listening on {HOST}:{PORT}; database={DB_PATH}", flush=True)
    ThreadingHTTPServer((HOST, PORT), Handler).serve_forever()
