"""Synthetic, autonomous controller; never connects to real equipment."""

import json
import os
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from threading import Thread
import time

TELEMETRY = Path("/telemetry")


def run_controller():
    sequence = 0
    while True:
        sequence += 1
        snapshot = {"sequence": sequence, "updated_at": time.time(), "mode": "simulation"}
        temporary = TELEMETRY / "status.tmp"
        temporary.write_text(json.dumps(snapshot), encoding="utf-8")
        os.replace(temporary, TELEMETRY / "status.json")
        time.sleep(1)


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path != "/health":
            self.send_error(404)
            return
        self.send_response(200)
        self.end_headers()
        self.wfile.write(b"simulation running\n")


if __name__ == "__main__":
    Thread(target=run_controller, daemon=True).start()
    HTTPServer(("0.0.0.0", 8080), Handler).serve_forever()
