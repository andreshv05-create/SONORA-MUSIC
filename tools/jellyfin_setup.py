#!/usr/bin/env python3
"""Deja listo un Jellyfin recién arrancado: asistente inicial, usuario admin y biblioteca de música.

Uso: SONORA_TEST_PASSWORD=... python3 tools/jellyfin_setup.py http://127.0.0.1:8096
La carpeta de música debe estar montada en /music dentro del contenedor. Solo para pruebas.
"""
import json
import os
import sys
import time
import urllib.error
import urllib.request

server = sys.argv[1].rstrip("/")
password = os.environ["SONORA_TEST_PASSWORD"]
client = 'MediaBrowser Client="Pruebas", Device="CI", DeviceId="ci", Version="1"'


def call(method, path, body=None, token=None):
    header = client + (f', Token="{token}"' if token else "")
    request = urllib.request.Request(
        server + path,
        data=None if body is None else json.dumps(body).encode(),
        method=method,
        headers={"Authorization": header, "Content-Type": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=30) as response:
        data = response.read()
    return json.loads(data) if data else None


def retry(action, attempts=90):
    for attempt in range(attempts):
        try:
            return action()
        except (urllib.error.URLError, ConnectionError, TimeoutError, ValueError) as error:
            if attempt == attempts - 1:
                raise
            print("esperando:", error, flush=True)
            time.sleep(2)


def ready():
    # Mientras migra su base de datos, Jellyfin contesta con un aviso provisional sin versión.
    info = call("GET", "/System/Info/Public")
    if not isinstance(info, dict) or "Version" not in info:
        raise ConnectionError("arrancando")
    return info


print("Jellyfin", retry(ready)["Version"])
retry(lambda: call("GET", "/Startup/Configuration"))
call("POST", "/Startup/Configuration",
     {"UICulture": "en-US", "MetadataCountryCode": "US", "PreferredMetadataLanguage": "en"})
retry(lambda: call("GET", "/Startup/User"))
call("POST", "/Startup/User", {"Name": "admin", "Password": password})
call("POST", "/Startup/RemoteAccess", {"EnableRemoteAccess": True, "EnableAutomaticPortMapping": False})
call("POST", "/Startup/Complete")
session = retry(lambda: call("POST", "/Users/AuthenticateByName", {"Username": "admin", "Pw": password}))
token, user = session["AccessToken"], session["User"]["Id"]
call("POST", "/Library/VirtualFolders?name=Music&collectionType=music&paths=%2Fmusic&refreshLibrary=true",
     {"LibraryOptions": {"PathInfos": [{"Path": "/music"}]}}, token)
print("bibliotecas:", call("GET", "/Library/VirtualFolders", token=token), flush=True)
call("POST", "/Library/Refresh", token=token)
query = f"/Items?IncludeItemTypes=Audio&Recursive=true&userId={user}"
for _ in range(90):
    found = call("GET", query, token=token)["TotalRecordCount"]
    if found >= 3:
        print("canciones:", found)
        sys.exit(0)
    time.sleep(2)
print("tareas:", [(t["Name"], t["State"]) for t in call("GET", "/ScheduledTasks", token=token)])
print("elementos:", call("GET", f"/Items?Recursive=true&userId={user}", token=token))
sys.exit("Jellyfin no encontró la música")
