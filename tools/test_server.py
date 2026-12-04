#!/usr/bin/env python3
"""Servidor de pruebas: archivos, una redirección, una página web y una API REST con token.

Uso: SONORA_TEST_TOKEN=... python3 tools/test_server.py CARPETA PUERTO
La carpeta debe tener tono.{flac,mp3,opus}, cover.jpg y feed.json (tools/make_feed.py). Solo para pruebas.
"""
import functools
import io
import http.server
import json
import os
import sys
import zipfile
import time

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


# Archivos lentos para probar pausar y continuar: el FLAC de prueba con relleno.
SLOW = {"/lento1.flac": 9_000_000, "/lento2.flac": 9_500_000}
RESUMED = []
DOCUMENTS["/lenta"] = ("application/xspf+xml", """<?xml version="1.0"?><playlist version="1" xmlns="http://xspf.org/ns/0/">
<title>Lista lenta</title>
<license>https://creativecommons.org/publicdomain/zero/1.0/</license><trackList>
<track><location>/lento1.flac</location><title>Lenta uno</title></track>
<track><location>/lento2.flac</location><title>Lenta dos</title></track>
</trackList></playlist>""")


# Repositorio de archivos: un tipo desconocido, un ZIP, uno que no existe y uno que debe excluirse.
_zip = io.BytesIO()
with zipfile.ZipFile(_zip, "w") as archive:
    archive.writestr("a.txt", "hola")
    archive.writestr("dentro/b.py", "print(1)")
ZIP_BYTES = _zip.getvalue()
FILES = {"/extra/raro.xyz": b"formato desconocido", "/extra/paquete.zip": ZIP_BYTES, "/extra/tidal.sflx": b"no"}
DOCUMENTS["/archivos.json"] = ("application/json", json.dumps({"name": "Archivos de prueba", "items": [
    {"id": "raro", "file": "extra/raro.xyz"}, {"id": "paquete", "file": "extra/paquete.zip"},
    {"id": "falta", "file": "extra/falta.bin"},
    {"id": "tidal-web", "description": "Download from Tidal", "file": "extra/tidal.sflx"}]}))


class Handler(http.server.SimpleHTTPRequestHandler):
    def send(self, status, body=b"", kind="application/json", location=None):
        self.send_response(status)
        if location:
            self.send_header("Location", location)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def slow(self, path):
        with open(os.path.join(self.directory, "tono.flac"), "rb") as file:
            data = file.read() + bytes(SLOW[path])
        etag = f'"{len(data)}"'
        start = 0
        asked = self.headers.get("Range", "")
        if asked.startswith("bytes=") and self.headers.get("If-Range", etag) == etag:
            start = int(asked[6:].split("-")[0] or 0)
        self.send_response(206 if start else 200)
        self.send_header("Content-Type", "audio/flac")
        self.send_header("Content-Length", str(len(data) - start))
        self.send_header("ETag", etag)
        if start:
            self.send_header("Content-Range", f"bytes {start}-{len(data) - 1}/{len(data)}")
            if self.headers.get("If-Range"):
                RESUMED.append(start)
        self.end_headers()
        try:
            for position in range(start, len(data), 15_000):
                self.wfile.write(data[position:position + 15_000])
                time.sleep(0.1)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def do_GET(self):
        path = self.path.split("?")[0]
        if path in FILES:
            self.send(200, FILES[path], "application/octet-stream")
        elif path in SLOW:
            self.slow(path)
        elif path == "/lento-estado":
            self.send(200, json.dumps(RESUMED).encode())
        elif path in DOCUMENTS:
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
