"""Prueba de extremo a extremo en un emulador.

Actualiza desde la versión instalada (con un servidor ya guardado), agrega repositorios por URL,
reproduce, descarga, apaga los servidores y reproduce sin conexión, y prueba archivos locales.
"""
import hashlib
import os
import re
import sqlite3
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APP = "app.sonora.player"
OUT = "e2e-out"
os.makedirs(OUT, exist_ok=True)


def adb(*args, check=True):
    result = subprocess.run(["adb", *args], capture_output=True, timeout=180)
    if check and result.returncode != 0:
        raise RuntimeError(f"adb {args[0]}: {result.stderr.decode(errors='replace')}")
    return result.stdout


def shell(command, check=True):
    return adb("shell", command, check=check).decode(errors="replace")


def screenshot(name):
    with open(f"{OUT}/{name}.png", "wb") as file:
        file.write(adb("exec-out", "screencap", "-p"))


def nodes():
    shell("uiautomator dump /sdcard/ui.xml", check=False)
    xml = shell("cat /sdcard/ui.xml", check=False)
    try:
        return list(ET.fromstring(xml).iter("node"))
    except ET.ParseError:
        return []


def middle(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    return (x1 + x2) // 2, (y1 + y2) // 2


def find(predicate, scroll=False, wait=30):
    end = time.time() + wait
    while time.time() < end:
        for node in nodes():
            if predicate(node):
                return middle(node)
        if scroll:
            shell("input swipe 500 1500 500 900 300")
        time.sleep(1)
    screenshot("fallo")
    visible = [n.get("text") for n in nodes() if n.get("text")]
    raise AssertionError(f"No apareció el elemento. En pantalla: {visible}")


def tap(point):
    shell(f"input tap {point[0]} {point[1]}")
    time.sleep(1)


def text(value, **options):
    return find(lambda n: n.get("text") == value, **options)


def launch():
    shell(f"monkey -p {APP} -c android.intent.category.LAUNCHER 1")
    time.sleep(8)


def alive():
    log = shell("logcat -d -b crash", check=False)
    assert APP not in log, "La app falló:\n" + log[-4000:]
    assert shell(f"pidof {APP}", check=False).strip(), "La app no está abierta"


def database_version():
    for suffix in ("", "-wal", "-shm"):
        data = adb("exec-out", f"run-as {APP} cat databases/sonora.db{suffix}", check=False)
        with open(f"{OUT}/copia.db{suffix}", "wb") as file:
            file.write(data)
    with sqlite3.connect(f"{OUT}/copia.db") as db:
        return db.execute("PRAGMA user_version").fetchone()[0]


def playing():
    for _ in range(20):
        state = shell("dumpsys media_session")
        if re.search(r"state=(PLAYING\(3\)|3,)", state):
            return
        time.sleep(1)
    screenshot("sin-reproduccion")
    print("En pantalla:", [n.get("text") for n in nodes() if n.get("text")])
    log = shell("logcat -d -t 400", check=False)
    print("\n".join(l for l in log.splitlines() if re.search("ExoPlayer|sonora|Exception", l))[-6000:])
    raise AssertionError("El reproductor no llegó a reproducir")


def step(name):
    print(f"--- {name}", flush=True)


def any_case(value, **options):
    wanted = value.lower()
    return find(
        lambda n: wanted in (n.get("text", "").lower(), n.get("content-desc", "").lower()), **options
    )


def local_formats():
    shell("mkdir -p /sdcard/Music/Prueba")
    for name in sorted(os.listdir("/tmp/local")):
        adb("push", f"/tmp/local/{name}", f"/sdcard/Music/Prueba/{name}")
    tap(any_case("Settings"))
    tap(text("Add folder", scroll=True))
    time.sleep(3)
    screenshot("7-selector")
    if not any(n.get("text") == "Music" for n in nodes()):
        tap(any_case("Show roots"))
        tap(find(lambda n: "sdk" in n.get("text", "").lower()))
    tap(text("Music", scroll=True))
    tap(text("Prueba"))
    tap(any_case("Use this folder"))
    tap(any_case("Allow"))
    time.sleep(10)
    alive()
    tap(any_case("Library"))
    tap(any_case("Songs"))
    results = {}
    for kind in ("flac", "wav", "mp3", "aac", "alac", "opus", "vorbis"):
        # Android no lee las etiquetas de WAV: la app muestra el nombre del archivo.
        title = "wav" if kind == "wav" else f"Local {kind}"
        shell("input swipe 500 1300 500 2000 100")
        shell("input swipe 500 1300 500 2000 100")
        time.sleep(1)
        tap(text(title, scroll=True))
        time.sleep(4)
        shown = [n.get("text", "") for n in nodes()]
        state = shell("dumpsys media_session")
        failed = any(t.startswith(("This device does not support", "Could not play")) for t in shown)
        ok = not failed and bool(re.search(r"state=(PLAYING\(3\)|3,)", state))
        results[kind] = "reproduce" if ok else "NO reproduce"
        screenshot(f"formato-{kind}")
        print(f"FORMATO {kind}: {results[kind]}", flush=True)
    alive()
    # ALAC depende de los decodificadores de cada dispositivo: se informa sin exigirlo.
    bad = [k for k, v in results.items() if v != "reproduce" and k != "alac"]
    assert not bad, f"Formatos que fallaron: {bad}"


def containing(value, **options):
    return find(lambda n: value in n.get("text", ""), **options)


def fill_password():
    tap(text("User", scroll=True))
    shell("input text admin")
    tap(text("Password", scroll=True))
    shell(f"input text {os.environ['SONORA_TEST_PASSWORD']}")
    shell("input keyevent 111")


def allow_http():
    label = text("Allow unencrypted HTTP", scroll=True)
    # El interruptor es el elemento marcable que está a la altura de su etiqueta.
    tap(find(lambda n: n.get("checkable") == "true" and abs(middle(n)[1] - label[1]) < 60))


def add_repository(url, kind, password, name):
    tap(any_case("Sources"))
    tap(text("+ Add repository", scroll=True))
    tap(text("URL or invite"))
    shell(f"input text {url}")
    shell("input keyevent 111")
    if password:
        fill_password()
    allow_http()
    tap(text("Test connection", scroll=True))
    text(f"Type: {kind}", scroll=True)
    screenshot(f"prueba-{name}")
    tap(text("Save repository", scroll=True))
    time.sleep(8)
    alive()


def search(query):
    tap(any_case("Search"))
    field = find(lambda n: n.get("class") == "android.widget.EditText")
    tap(field)
    shell("input keyevent 123")  # al final del texto
    shell("input keyevent " + " ".join(["67"] * 30))
    # En minúsculas para no confundir el campo con el título de la canción.
    shell("input text " + query.lower().replace(" ", "%s"))
    shell("input keyevent 111")
    time.sleep(2)


def open_player(title):
    # El último elemento con ese título es el mini reproductor.
    bars = [n for n in nodes() if n.get("text") == title]
    tap(middle(bars[-1]))


def download_current():
    tap(text("Download", scroll=True))
    text("Remove download", wait=90)


def downloads_match(originals):
    names = shell(f"run-as {APP} ls files/downloads").split()
    found = set()
    for name in names:
        data = adb("exec-out", f"run-as {APP} cat files/downloads/{name}")
        found.add(hashlib.sha256(data).hexdigest())
    wanted = set()
    for path in originals:
        with open(path, "rb") as file:
            wanted.add(hashlib.sha256(file.read()).hexdigest())
    assert found == wanted, f"Las descargas no son idénticas a los originales: {names}"


def main(old_apk, new_apk):
    shell("settings put secure show_ime_with_hard_keyboard 0", check=False)

    step("versión anterior con un servidor guardado")
    adb("install", old_apk)
    launch()
    alive()
    link = "sonora://invite?url=http%3A%2F%2F10.0.2.2%3A4533&name=Prueba&owner=CI"
    shell(f"am start -a android.intent.action.VIEW -d '{link}' {APP}")
    text("http://10.0.2.2:4533")
    fill_password()
    allow_http()
    tap(text("Test connection", scroll=True))
    text("Connection successful", scroll=True)
    tap(text("Save", scroll=True))
    time.sleep(8)
    assert database_version() == 2

    step("actualizar conserva el servidor")
    adb("install", "-r", new_apk)
    launch()
    text("Home")
    alive()
    tap(any_case("Sources"))
    containing("Songs: 3", scroll=True, wait=60)
    text("Connected", scroll=True)
    assert database_version() == 3, "La migración no se aplicó"
    screenshot("1-actualizada")

    step("la invitación solo rellena el formulario")
    shell(f"am start -a android.intent.action.VIEW -d '{link}' {APP}")
    text("http://10.0.2.2:4533")
    text("Add repository")
    shell("input keyevent 4")
    time.sleep(2)

    step("agregar catálogo JSON por URL")
    add_repository("http://10.0.2.2:8800/feed.json", "Catálogo JSON (JSON Feed)", False, "feed")
    text("2 active", wait=60)

    step("agregar Jellyfin por URL")
    add_repository("http://10.0.2.2:8096", "Jellyfin", True, "jellyfin")
    text("3 active", wait=90)
    screenshot("2-repositorios")

    step("streaming del catálogo y descarga")
    search("Feed mp3")
    tap(text("Feed mp3", scroll=True))
    playing()
    open_player("Feed mp3")
    containing("License: CC0-1.0")
    download_current()
    screenshot("3-feed")
    shell("input keyevent 4")
    time.sleep(2)

    step("búsqueda unificada, streaming y descarga de un servidor")
    search("Tono flac")
    containing("+1 sources", scroll=True)
    screenshot("4-busqueda")
    tap(text("Tono flac", scroll=True))
    playing()
    open_player("Tono flac")
    download_current()
    screenshot("5-descargada")
    downloads_match(["/tmp/music/tono.mp3", "/tmp/music/tono.flac"])
    shell("input keyevent 4")
    time.sleep(2)

    step("sin servidores, lo descargado sigue sonando")
    subprocess.run(["docker", "stop", "navidrome", "jellyfin"], check=True)
    subprocess.run(["pkill", "-f", "http.server"], check=True)
    for title in ("Feed mp3", "Tono flac"):
        shell(f"am force-stop {APP}")
        launch()
        search(title)
        tap(text(title, scroll=True))
        playing()
        alive()
    screenshot("6-sin-conexion")
    tap(any_case("Sources"))
    containing("Could not reach the server", scroll=True, wait=90)
    screenshot("7-servidores-apagados")

    step("favorito")
    search("Tono flac")
    open_player("Tono flac")
    tap(text("Add favorite", scroll=True))
    text("Remove favorite")
    shell("input keyevent 4")
    time.sleep(2)

    step("carpeta local y formatos")
    local_formats()

    step("la cola sobrevive al cierre")
    tap(any_case("Home"))
    tap(any_case("Library"))
    tap(any_case("Songs"))
    tap(text("Local mp3", scroll=True))
    playing()
    shell(f"am force-stop {APP}")
    launch()
    text("Local mp3")
    alive()
    screenshot("8-cola-restaurada")
    print("TODO CORRECTO")


if __name__ == "__main__":
    try:
        main(sys.argv[1], sys.argv[2])
    finally:
        with open(f"{OUT}/logcat.txt", "w") as file:
            file.write(shell("logcat -d -t 1500", check=False))
