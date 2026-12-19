"""Read-only public view of synthetic telemetry."""

import json
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
import time

STATUS = Path("/telemetry/status.json")
MAX_AGE_SECONDS = 5


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path != "/status":
            self.send_error(404)
            return
        try:
            snapshot = json.loads(STATUS.read_text(encoding="utf-8"))
            age = time.time() - snapshot["updated_at"]
            if not 0 <= age <= MAX_AGE_SECONDS:
                raise ValueError("stale telemetry")
        except (OSError, ValueError, KeyError, TypeError):
            self.send_error(503, "telemetry unavailable or stale")
            return
        body = json.dumps(snapshot).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    HTTPServer(("0.0.0.0", 8080), Handler).serve_forever()
