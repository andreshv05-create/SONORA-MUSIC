#!/usr/bin/env python3
"""Servidor de pruebas: archivos, una redirección, una página web y una API REST con token.

Uso: SONORA_TEST_TOKEN=... python3 tools/test_server.py CARPETA PUERTO
La carpeta debe tener tono.{flac,mp3,opus}, cover.jpg y feed.json (tools/make_feed.py). Solo para pruebas.
"""
import functools
import http.server
import json
import os
import sys

TOKEN = os.environ.get("SONORA_TEST_TOKEN", "")

MANIFEST = {
    "sonora_manifest": 1, "id": "pruebas.api", "name": "API de prueba", "version": "1.0",
    "auth": {"type": "bearer"},
    "catalog": {"url": "tracks", "items": "data.list",
                "fields": {"id": "key", "title": "name", "artist": "by.name", "url": "file",
                           "license": "lic", "download": "free", "duration_seconds": "seconds"}},
}
TRACKS = {"data": {"list": [{"key": "api-opus", "name": "Api opus", "by": {"name": "Interfaz"},
                             "file": "/tono.opus", "lic": "CC0-1.0", "free": True, "seconds": 60}]}}


class Handler(http.server.SimpleHTTPRequestHandler):
    def send(self, status, body=b"", kind="application/json", location=None):
        self.send_response(status)
        if location:
            self.send_header("Location", location)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path = self.path.split("?")[0]
        if path == "/corto":
            self.send(302, location="/feed.json")
        elif path == "/web":
            self.send(200, b"<!doctype html><html><body>Hola</body></html>", "text/html")
        elif path == "/api/manifest":
            self.send(200, json.dumps(MANIFEST).encode())
        elif path == "/api/tracks":
            if TOKEN and self.headers.get("Authorization") == f"Bearer {TOKEN}":
                self.send(200, json.dumps(TRACKS).encode())
            else:
                self.send(401)
        else:
            super().do_GET()


handler = functools.partial(Handler, directory=sys.argv[1])
http.server.ThreadingHTTPServer(("0.0.0.0", int(sys.argv[2])), handler).serve_forever()
