#!/usr/bin/env python3
"""Stands in for api.spoteez.cc: remembers the status and prints every request as a JSON line."""
import json
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

now_playing = None
polls = []
lastfm = {"connected": True, "enabled": False}


class Handler(BaseHTTPRequestHandler):
    def handle_any(self):
        global now_playing
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
        data = json.loads(body) if body else None
        print(json.dumps({"t": round(time.time(), 1), "m": self.command, "p": self.path, "b": data}, ensure_ascii=False), flush=True)
        code, reply = 200, {"ok": True}
        if self.path.endswith("/presence/pair"):
            polls.clear()
            reply = {"code": "ABCDEFGH", "secret": "s", "url": "https://t.me/SpoTEEZbot?start=pc_ABCDEFGH", "interval": 2}
        elif self.path.endswith("/pair/poll"):
            polls.append(1)
            code, reply = (202, {"status": "pending"}) if len(polls) < 5 else (200, {"status": "approved", "token": "spd_test", "user": {"id": 1, "first_name": "Вася"}})
        elif self.headers.get("Authorization") not in ("Bearer stu_test", "Bearer spd_test"):
            code, reply = 401, {"error": "unauthorized"}
        elif self.command == "GET":
            reply = {"user_id": 1, "first_name": "Вася", "subscribed": True, "now_playing": now_playing, "lastfm": lastfm}
        elif self.path.endswith("/me/lastfm"):
            lastfm["enabled"] = data["enabled"]
            reply = {"lastfm": lastfm}
        elif self.path.endswith("/presence/heartbeat"):
            reply = {"ok": True, "interval": 30}
        elif self.command == "DELETE":
            now_playing = None
        elif self.path.endswith("/now-playing"):
            now_playing = {"artist": data["artist"], "track": data["track"]}
            reply["phone_lastfm"] = lastfm
        else:
            reply = {"accepted": len(data["listens"]), "subscription_required": False, "phone_lastfm": lastfm}
        out = json.dumps(reply).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(out)))
        self.end_headers()
        self.wfile.write(out)

    do_GET = do_POST = do_DELETE = handle_any

    def log_message(self, *args):
        pass


ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 8099), Handler).serve_forever()
