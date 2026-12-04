#!/usr/bin/env python3
"""Escribe un catálogo JSON Feed de prueba junto a unos archivos de audio.

Uso: python3 tools/make_feed.py CARPETA   (busca CARPETA/tono.{flac,mp3,opus} y cover.jpg)
Después: python3 -m http.server -d CARPETA 8800   y agregar http://.../feed.json en SONORA.
"""
import json
import pathlib
import sys

folder = pathlib.Path(sys.argv[1])
mime = {"flac": "audio/flac", "mp3": "audio/mpeg", "opus": "audio/ogg"}
items = []
for number, (extension, kind) in enumerate(mime.items(), 1):
    audio = folder / f"tono.{extension}"
    items.append({
        "id": f"feed-{extension}",
        "title": f"Feed {extension}",
        "image": "cover.jpg",
        "attachments": [{"url": audio.name, "mime_type": kind, "size_in_bytes": audio.stat().st_size,
                         "duration_in_seconds": 60}],
        "_sonora": {"artist": "Catalogo", "album": "Libre", "track": number, "genre": "Prueba",
                    "license": "CC0-1.0", "download": True},
    })
feed = {"version": "https://jsonfeed.org/version/1.1", "title": "Catalogo de prueba",
        "description": "Tonos generados para las pruebas.", "items": items}
(folder / "feed.json").write_text(json.dumps(feed, indent=2))
