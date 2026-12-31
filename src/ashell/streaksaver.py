#!/usr/bin/env python3
"""Read-only Streak Saver for a-Shell. All resources live on this device."""
from __future__ import annotations

import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import secrets
import subprocess
import sys
import time
import threading
import webbrowser

import tiktok

ROOT = Path(__file__).resolve().parent
WEB = ROOT / "web"
ASSETS = {"": ("index.html", "text/html; charset=utf-8"),
          "style.css": ("style.css", "text/css; charset=utf-8"),
          "app.js": ("app.js", "text/javascript; charset=utf-8"),
          "reader.wasm": ("reader.wasm", "application/wasm")}
IDLE_SECONDS = 15 * 60


def varint(n):
    result = bytearray()
    while n >= 128:
        result.append((n & 127) | 128)
        n >>= 7
    result.append(n)
    return bytes(result)


def sample(now):
    """Synthetic protobuf input exercises the production reader, including dates."""
    people = [
        ("Mika Reyes", 247, 10, 2), ("Eli Chen", 143, 8, 1),
        ("Noa Cruz", 96, -2, 2), ("Jules Park", 81, 9, 2),
        ("Sofia Lim", 62, 11, 0), ("Theo Santos", 48, -4, 1),
        ("Ivy Tan", 31, 15, 2), ("Kai Lee", 12, -26, 1),
    ]
    body = bytearray()
    names = {}
    for n, (name, days, hours, remaining) in enumerate(people, start=101):
        names[str(n)] = name
        chat = f"0:1:10:{n}".encode()
        active = now + hours * 3600
        end = active + 86400
        fields = ((3, days), (5, end + 48 * 3600), (6, remaining),
                  (11, active), (12, end), (100, 1))
        record = b"".join(varint(tag * 8) + varint(v) for tag, v in fields)
        record += varint(101 * 8 + 2) + varint(len(chat)) + chat
        body.extend(b"\x0a" + varint(len(record)) + record)
    return bytes(body), names


class LocalServer(ThreadingHTTPServer):
    # Do not use HTTPServer.server_bind's hostname lookup.
    def server_bind(self):
        from socketserver import TCPServer
        TCPServer.server_bind(self)
        self.server_name, self.server_port = self.server_address

    def __init__(self):
        super().__init__(("127.0.0.1", 0), Request)
        self.origin = f"http://127.0.0.1:{self.server_port}"
        self.prefix = "/" + secrets.token_urlsafe(24) + "/"
        self.url = self.origin + self.prefix
        self.running = True
        self.lock = threading.Lock()
        self.session = None
        self.generation = 0
        self.reading = False
        self.touch()
        self.timeout = 0.5

    def touch(self):
        self.expiry = time.monotonic() + IDLE_SECONDS
        self.wall_expiry = time.time() + IDLE_SECONDS

    def expired(self):
        return time.monotonic() >= self.expiry or time.time() >= self.wall_expiry

    def disconnect(self):
        with self.lock:
            self.generation += 1
            self.session = None

    def run(self):
        try:
            while self.running and not self.expired():
                self.handle_request()
        finally:
            self.disconnect()

    def handle_error(self, request, client_address):
        # A window can close during a request. Never dump HTTP details to the console.
        print("The local request was interrupted.", file=sys.stderr)

    def read(self, supplied):
        with self.lock:
            if self.reading:
                raise tiktok.ImportProblem("A refresh is already running.")
            generation = self.generation
            current = self.session if supplied is None else supplied
            if not current:
                raise tiktok.ImportProblem("Connect your TikTok session first.")
            self.reading = True
        try:
            data = tiktok.streaks(current)
            with self.lock:
                if generation != self.generation or not self.running or self.expired():
                    raise tiktok.ImportProblem("Session ended.")
                self.session = current
            return data
        finally:
            with self.lock:
                self.reading = False


class Request(BaseHTTPRequestHandler):
    timeout = 8
    server_version = "StreakSaver"
    sys_version = ""

    def log_message(self, *args):
        pass  # Keep the private launch path out of access logs.

    def reply(self, status, body=b"", mime="text/plain; charset=utf-8"):
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Content-Security-Policy",
                         "default-src 'none'; style-src 'self'; script-src 'self' 'wasm-unsafe-eval'; "
                         "connect-src 'self'; img-src 'self' data:; base-uri 'none'; "
                         "form-action 'none'; frame-ancestors 'none'")
        self.end_headers()
        self.wfile.write(body)

    def json(self, obj, status=200):
        self.reply(status, json.dumps(obj).encode(), "application/json")

    def authorized(self):
        return (self.server.running and not self.server.expired()
                and self.headers.get("Host") == self.server.origin[7:]
                and self.path.startswith(self.server.prefix)
                and self.headers.get("Origin", self.server.origin) == self.server.origin
                and self.headers.get("Sec-Fetch-Site") in (None, "none", "same-origin"))

    def do_GET(self):
        if not self.authorized():
            return self.reply(404)
        path = self.path[len(self.server.prefix):]
        if path in ASSETS:
            name, mime = ASSETS[path]
            try:
                data = (WEB / name).read_bytes()
            except OSError:
                return self.reply(500, b"Missing file. Reinstall Streak Saver.")
            self.server.touch()
            return self.reply(200, data, mime)
        if path == "sample":
            self.server.touch()
            data, names = sample(int(time.time()))
            return self.json({"bytes": list(data), "names": names})
        self.reply(404)

    def do_POST(self):
        if not self.authorized() or self.headers.get("X-Streak-Saver") != "1":
            return self.reply(403)
        path = self.path[len(self.server.prefix):]
        if path in ("quit", "disconnect"):
            self.server.disconnect()
            if path == "quit":
                self.server.running = False
            return self.reply(204)
        if path not in ("connect", "refresh", "name"):
            return self.reply(404)
        if self.headers.get("Origin") != self.server.origin or self.headers.get("Transfer-Encoding"):
            return self.reply(403)
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if not 0 <= size <= 512:
                return self.reply(413)
            value = self.rfile.read(size).decode("ascii")
        except (ValueError, OSError):
            return self.reply(400)
        if path == "name":
            if not self.server.session:
                return self.reply(403)
            return self.json({"name":tiktok.username(value)})
        self.server.touch()
        try:
            data = self.server.read(value if path == "connect" else None)
        except tiktok.ImportProblem as error:
            return self.json({"error":str(error)}, 400)
        self.reply(200, data, "application/octet-stream")


def open_page(url):
    try:
        if subprocess.run(["internalbrowser", url], capture_output=True, timeout=8).returncode == 0:
            return
    except (OSError, subprocess.SubprocessError):
        pass
    if sys.platform not in ("ios", "darwin") and webbrowser.open(url):
        return
    print("Open this local address on this device only:", url)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--no-open", action="store_true", help="print the local address")
    args = parser.parse_args()
    with LocalServer() as server:
        if args.no_open:
            print(server.url, flush=True)
        else:
            open_page(server.url)
        try:
            server.run()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
