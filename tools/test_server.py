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


BASE = "http://10.0.2.2:8800"
DOCUMENTS = {
    "/rss": ("application/rss+xml", f"""<?xml version="1.0"?><rss version="2.0"><channel><title>Radio libre</title>
<item><title>Rss redirigido</title><guid>r1</guid><enclosure url="{BASE}/salto.mp3" type="audio/mpeg" length="1"/></item>
</channel></rss>"""),
    "/xspf": ("application/xspf+xml", """<?xml version="1.0"?><playlist version="1" xmlns="http://xspf.org/ns/0/">
<title>Lista abierta</title><trackList><track><location>/tono.opus</location><title>Xspf opus</title></track></trackList></playlist>"""),
    "/m3u": ("audio/x-mpegurl", "#EXTM3U\n#PLAYLIST:Lista simple\n#EXTINF:60,M3u flac\n/tono.flac\n"),
    "/raro": ("application/json", json.dumps({"datos": {"lista": [
        {"trackName": "Deducida flac", "artist": {"name": "Auto"}, "archivo": "/tono.flac"}]}})),
    "/carpeta": ("text/html", "<!doctype html><html><title>Carpeta</title><a href='/tono.mp3'>Pagina mp3</a></html>"),
    "/mudo": ("audio/x-mpegurl", "#EXTM3U\n#EXTINF:60,No existe\n/no-existe.mp3\n"),
    "/indice": ("application/json", json.dumps({"sonora_repositories": 1, "repositories": [
        {"url": f"{BASE}/rss", "type": "rss", "name": "Del indice"}]})),
}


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
        if path in DOCUMENTS:
            kind, text = DOCUMENTS[path]
            self.send(200, text.encode(), kind)
        elif path == "/salto.mp3":
            self.send(302, location="/tono.mp3")
        elif path == "/corto":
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
