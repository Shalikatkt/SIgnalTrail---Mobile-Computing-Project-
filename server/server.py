#!/usr/bin/env python3
"""
Measurement server for the CS4473 network-measurement app (Python 3.9+, standard library only).

  GET /probe     -> tiny response (2 bytes)
  GET /download  -> fixed 1 MiB payload, byte-identical on every request and every run

Run behind an HTTPS tunnel (simplest - the tunnel supplies the certificate):
    python3 server.py --port 8000
    cloudflared tunnel --url http://localhost:8000        # or: ngrok http 8000
Or serve HTTPS directly with your own certificate:
    python3 server.py --port 8443 --cert cert.pem --key key.pem

Caching and compression are disabled so every request really hits the network.
"""
import argparse
import random
import ssl
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PAYLOAD = random.Random(5).randbytes(1024 * 1024)   # fixed seed -> identical 1 MiB, incompressible


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "NetMeasure/1.0"

    def _send(self, code, body, ctype):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store, no-cache, must-revalidate")
        self.send_header("Pragma", "no-cache")
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path = self.path.split("?", 1)[0]
        if path == "/probe":
            self._send(200, b"ok", "text/plain")
        elif path == "/download":
            self._send(200, PAYLOAD, "application/octet-stream")
        elif path == "/":
            self._send(200, b"netmeasure server running\n", "text/plain")
        else:
            self._send(404, b"not found", "text/plain")

    def log_message(self, fmt, *args):
        print(time.strftime("%H:%M:%S"), self.client_address[0], fmt % args, flush=True)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8000)
    ap.add_argument("--cert")
    ap.add_argument("--key")
    a = ap.parse_args()
    srv = ThreadingHTTPServer((a.host, a.port), Handler)
    scheme = "http"
    if a.cert and a.key:
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(a.cert, a.key)
        srv.socket = ctx.wrap_socket(srv.socket, server_side=True)
        scheme = "https"
    print("serving %s on %s:%d  (/probe, /download = %d bytes)" % (scheme, a.host, a.port, len(PAYLOAD)), flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
