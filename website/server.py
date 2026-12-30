"""Local web server for the weather dashboard. Standard library only.

    python server.py [--host 127.0.0.1] [--port 8000]
"""
import argparse
import json
import re
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlsplit

import providers

STATIC = (Path(__file__).parent / "static").resolve()
# Explicit because Windows' registry can report the wrong type for .js.
TYPES = {".html": "text/html; charset=utf-8", ".css": "text/css; charset=utf-8",
         ".js": "text/javascript; charset=utf-8", ".png": "image/png", ".jpg": "image/jpeg"}
MINUTE = 60


class Cache:
    """Shares one upstream request between callers, and serves the last good copy if a refresh fails."""

    def __init__(self, max_entries=200):
        self._entries, self._locks = {}, {}
        self._guard, self._max = threading.Lock(), max_entries

    def get(self, key, ttl, load):
        with self._guard:
            lock = self._locks.setdefault(key, threading.Lock())
        with lock:
            entry = self._entries.get(key)
            if entry and time.time() - entry[0] < ttl:
                return {"data": entry[1], "updated": entry[0], "error": None}
            try:
                data = load()
            except providers.ProviderError as e:
                print(f"{key}: {e}", file=sys.stderr)
                if not entry:
                    raise
                return {"data": entry[1], "updated": entry[0], "error": str(e)}
            now = time.time()
            with self._guard:
                self._entries[key] = (now, data)
                while len(self._entries) > self._max:
                    oldest = min(self._entries, key=lambda k: self._entries[k][0])
                    del self._entries[oldest]
                    self._locks.pop(oldest, None)
            return {"data": data, "updated": now, "error": None}


cache = Cache()


def _number(query, name, low, high, kind=float):
    try:
        value = kind(query[name])
    except (KeyError, ValueError):
        raise ValueError(f"'{name}' must be a number") from None
    if not low <= value <= high:
        raise ValueError(f"'{name}' must be between {low} and {high}")
    return value


def _place(query):
    return round(_number(query, "lat", -90, 90), 4), round(_number(query, "lon", -180, 180), 4)


def api_weather(query):
    lat, lon = _place(query)
    days = _number(query, "days", 1, 16, int)
    return cache.get(("weather", lat, lon, days), 5 * MINUTE, lambda: providers.get_weather(lat, lon, days))


def api_lastyear(query):
    lat, lon = _place(query)
    day = time.strftime("%Y-%m-%d")
    return cache.get(("lastyear", lat, lon, day), 24 * 60 * MINUTE, lambda: providers.get_last_year_average(lat, lon))


def api_geocode(query):
    zip_code = query.get("zip", "")
    if not re.fullmatch(r"[0-9]{5}", zip_code):
        raise ValueError("Enter a 5-digit US zip code")
    return cache.get(("zip", zip_code), 24 * 60 * MINUTE, lambda: providers.geocode_zip(zip_code))


def api_gauges(query):
    lat, lon = _place(query)
    return cache.get(("gauges", lat, lon), 24 * 60 * MINUTE, lambda: providers.find_gauges(lat, lon))


def api_river(query):
    site = query.get("site", "")
    if not re.fullmatch(r"USGS-[0-9]{8,15}", site):
        raise ValueError("Unknown gauge id")
    return cache.get(("river", site), 15 * MINUTE, lambda: providers.get_river_history(site))


def api_news(query):
    return cache.get(("news",), 10 * MINUTE, providers.get_news)


API = {"/api/weather": api_weather, "/api/lastyear": api_lastyear, "/api/geocode": api_geocode,
       "/api/gauges": api_gauges, "/api/river": api_river, "/api/news": api_news}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"  # reuse connections: one page load needs dozens of files
    timeout = 30                   # drop idle connections

    def do_GET(self):
        url = urlsplit(self.path)
        if url.path in API:
            query = {k: v[0] for k, v in parse_qs(url.query).items()}
            try:
                self._json(200, API[url.path](query))
            except ValueError as e:
                self._json(400, {"error": str(e)})
            except providers.ProviderError as e:
                self._json(502, {"error": str(e)})
            except Exception as e:  # keep a clear reply for the page; details go to the console
                self.log_error("unexpected failure: %r", e)
                self._json(500, {"error": "Unexpected server error"})
        else:
            self._static(unquote(url.path))

    def _json(self, status, body):
        self._send(status, "application/json", json.dumps(body, separators=(",", ":")).encode(), "no-store")

    def _static(self, path):
        try:
            file = (STATIC / (path.lstrip("/") or "index.html")).resolve()
            ok = file.is_relative_to(STATIC) and file.suffix in TYPES and file.is_file()
        except (OSError, ValueError):
            ok = False
        if not ok:
            return self._send(404, "text/plain", b"Not found", "no-store")
        long_lived = file.suffix in (".png", ".jpg")
        self._send(200, TYPES[file.suffix], file.read_bytes(), "max-age=86400" if long_lived else "no-cache")

    def _send(self, status, content_type, body, cache_control):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache_control)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        if "/api/" in getattr(self, "path", "") or "unexpected" in fmt:
            super().log_message(fmt, *args)


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 128  # the default of 5 refuses connections when a page loads its icons
    # On Windows, address reuse would let two copies silently share one port.
    allow_reuse_address = sys.platform != "win32"


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--host", default="127.0.0.1", help="use 0.0.0.0 to allow other devices on your network")
    parser.add_argument("--port", type=int, default=8000)
    args = parser.parse_args()
    server = Server((args.host, args.port), Handler)
    print(f"Serving http://{args.host}:{args.port}/  (Ctrl+C to stop)", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
