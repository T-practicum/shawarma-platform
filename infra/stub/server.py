"""Deadline 1 infrastructure stub; contains no business API."""
import json
import os
import socket
import struct
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        status = 200
        if self.path == "/":
            body = {"service": "shawarma-infrastructure-stub", "businessApi": False}
        elif self.path == "/actuator/health/liveness":
            body = {"status": "UP"}
        elif self.path in ("/actuator/health", "/actuator/health/readiness"):
            try:
                with socket.create_connection(
                    (os.environ.get("DB_HOST", "db"), int(os.environ.get("DB_PORT", "5432"))),
                    timeout=2,
                ) as connection:
                    # PostgreSQL SSLRequest: require a server reply, not just an open TCP socket.
                    connection.sendall(struct.pack("!II", 8, 80877103))
                    if connection.recv(1) not in (b"S", b"N"):
                        raise OSError("invalid PostgreSQL response")
                body = {"status": "UP", "databaseCheck": "postgres-handshake"}
            except OSError:
                status = 503
                body = {"status": "DOWN", "databaseCheck": "postgres-handshake"}
        else:
            status = 404
            body = {"error": "not_found"}
        payload = json.dumps(body).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8080), Handler).serve_forever()
