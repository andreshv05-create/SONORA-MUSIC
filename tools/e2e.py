"""Prueba de extremo a extremo en un emulador.

Actualiza desde la versión instalada (con un servidor ya guardado), agrega repositorios por URL,
reproduce, descarga, apaga los servidores y reproduce sin conexión, y prueba archivos locales.
"""
import hashlib
import urllib.request
import json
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


def scroll_top():
    for _ in range(3):
        shell("input swipe 500 900 500 2000 150")
    time.sleep(1)


def analyze(url, http=True):
    """Abre «Agregar repositorio», pega la dirección y pulsa Analizar."""
    tap(any_case("Sources"))
    tap(text("+ Add repository", scroll=True))
    tap(text("URL or invite"))
    shell(f"input text {url}")
    shell("input keyevent 111")
    if http:
        allow_http()
    tap(text("Analyze", scroll=True))


def expect_and_close(message, name):
    containing(message, scroll=True)
    screenshot(name)
    alive()
    # El botón «Back» de la pantalla: el atrás del sistema puede gastarse en ocultar el teclado.
    scroll_top()
    tap(text("Back"))
    time.sleep(2)


def confirm(kind, name):
    text(f"Type: {kind}", scroll=True)
    screenshot(f"vista-previa-{name}")
    tap(text("Add repository", scroll=True))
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


def download_queue():
    analyze("http://10.0.2.2:8800/lenta")
    confirm("Lista XSPF", "lenta")
    search("Lenta")
    tap(text("Download all (2)", scroll=True))
    tap(any_case("Sources"))
    scroll_top()
    tap(containing("Download manager (", scroll=True))
    containing("In progress", scroll=True)
    screenshot("cola-descargando")
    scroll_top()
    tap(text("Pause all", scroll=True))
    containing("Paused", scroll=True)
    screenshot("cola-en-pausa")
    scroll_top()
    tap(text("Resume all", scroll=True))
    wanted = set()
    with open("/tmp/music/tono.flac", "rb") as file:
        data = file.read()
    for padding in (9_000_000, 9_500_000):
        wanted.add(hashlib.sha256(data + bytes(padding)).hexdigest())
    end = time.time() + 240
    while True:
        found = set()
        for name in shell(f"run-as {APP} ls files/downloads").split():
            if not name.endswith(".part"):
                content = adb("exec-out", f"run-as {APP} cat files/downloads/{name}")
                found.add(hashlib.sha256(content).hexdigest())
        if wanted <= found:
            break
        assert time.time() < end, "La cola no terminó o los archivos no son idénticos"
        time.sleep(5)
    with urllib.request.urlopen("http://127.0.0.1:8800/lento-estado") as response:
        resumed = json.load(response)
    assert resumed, "No se continuó desde donde se pausó"
    print(f"Continuadas desde: {resumed}")
    containing("Completed downloads", scroll=True)
    screenshot("cola-completada")
    alive()
    # Salir del administrador: la pestaña Fuentes recuerda la pantalla abierta.
    scroll_top()
    tap(text("Back", scroll=True))
    time.sleep(2)


def file_repository():
    tap(any_case("Sources"))
    scroll_top()
    tap(text("Repository files", scroll=True))
    tap(text("Repository or file address"))
    shell("input text http://10.0.2.2:8800/archivos.json")
    shell("input keyevent 111")
    label = text("Allow plain HTTP for this address", scroll=True)
    switch = min(
        (n for n in nodes() if n.get("checkable") == "true"),
        key=lambda n: abs(middle(n)[1] - label[1]),
    )
    tap(middle(switch))
    tap(text("Analyze files", scroll=True))
    text("Files: 5 · downloaded: 0 · excluded: 1", scroll=True, wait=60)
    tap(text("Download everything (4)", scroll=True))
    scroll_top()
    text("Files: 5 · downloaded: 3 · excluded: 1", wait=90)
    containing("Retry failed", scroll=True)
    screenshot("archivos")
    tap(text("Extract ZIP", scroll=True))
    time.sleep(3)
    scroll_top()
    containing("Extracted: 2", scroll=True)
    root = "files/file-repositories"
    listing = shell(f"run-as {APP} find {root} -type f")
    for expected in ("archivos/archivos.json", "archivos/extra/raro.xyz", "archivos/extra/paquete.zip",
                     "extraidos/extra/paquete.zip/dentro/b.py"):
        assert expected in listing, f"Falta {expected}: {listing}"
    assert "tidal" not in listing, "Se descargó un archivo excluido"
    alive()
    scroll_top()
    tap(text("Back", scroll=True))
    tap(text("Back", scroll=True))
    time.sleep(2)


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
    tap(text("Save repository", scroll=True))
    time.sleep(8)
    assert database_version() == 3

    step("actualizar conserva el servidor")
    adb("install", "-r", new_apk)
    launch()
    text("Home")
    alive()
    tap(any_case("Sources"))
    containing("Songs: 3", scroll=True, wait=60)
    text("Connected", scroll=True)
    assert database_version() == 5, "La migración no se aplicó"
    screenshot("1-actualizada")

    step("la invitación solo rellena el formulario")
    shell(f"am start -a android.intent.action.VIEW -d '{link}' {APP}")
    text("http://10.0.2.2:4533")
    text("New repository")
    shell("input keyevent 4")
    time.sleep(2)

    step("URL sin extensión y con redirección")
    analyze("http://10.0.2.2:8800/corto")
    confirm("Catálogo JSON (JSON Feed)", "feed")
    text("2 active", wait=60)

    step("repositorio duplicado")
    analyze("http://10.0.2.2:8800/corto")
    expect_and_close("You already added this repository", "duplicado")

    step("URL inválida, inaccesible e incompatible")
    analyze("file:///sdcard/x", http=False)
    expect_and_close("address is not valid", "invalida")
    analyze("http://10.0.2.2:9/nada")
    expect_and_close("Could not reach the server", "inaccesible")
    analyze("http://10.0.2.2:8800/web")
    expect_and_close("This is a web page", "pagina-web")

    step("API REST con manifiesto y token")
    analyze("http://10.0.2.2:8800/api/manifest")
    containing("asks for an account", scroll=True)
    scroll_top()
    tap(text("API key", scroll=True))
    # El primer «API key» es el selector; el último, el campo.
    fields = [n for n in nodes() if n.get("text") == "API key"]
    tap(middle(fields[-1]))
    shell(f"input text {os.environ['SONORA_TEST_PASSWORD']}")
    shell("input keyevent 111")
    tap(text("Analyze", scroll=True))
    confirm("API REST con manifiesto", "api")
    text("3 active", wait=60)

    step("servidor que pide cuenta (Jellyfin)")
    analyze("http://10.0.2.2:8096")
    containing("asks for an account", scroll=True)
    scroll_top()
    fill_password()
    tap(text("Analyze", scroll=True))
    confirm("Jellyfin", "jellyfin")
    text("4 active", wait=90)
    screenshot("2-repositorios")

    step("el buscador muestra calidad y disponibilidad")
    search("Api opus")
    containing("Play and download", scroll=True)
    tap(text("Api opus", scroll=True))
    playing()
    shell("input keyevent 4")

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

    step("RSS, XSPF y M3U por URL; la transmisión sigue una redirección")
    for path, kind, title in (
        ("rss", "Feed RSS con audio", "Rss redirigido"),
        ("xspf", "Lista XSPF", "Xspf opus"),
        ("m3u", "Lista M3U", "M3u flac"),
    ):
        analyze(f"http://10.0.2.2:8800/{path}")
        confirm(kind, path)
        search(title)
        tap(text(title, scroll=True))
        playing()
        alive()

    step("JSON desconocido y página con enlaces, solo con la URL")
    for path, kind, title in (
        ("raro", "JSON detectado automáticamente", "Deducida flac"),
        ("carpeta", "Página con enlaces de audio", "Pagina mp3"),
    ):
        analyze(f"http://10.0.2.2:8800/{path}")
        confirm(kind, path)
        search(title)
        tap(text(title, scroll=True))
        playing()
        alive()

    step("catálogo sin audio se rechaza")
    analyze("http://10.0.2.2:8800/mudo")
    expect_and_close("none of the first songs delivers audio", "sin-audio")

    step("descarga por lotes con pausa y reanudación")
    download_queue()

    step("repositorio de archivos: cualquier tipo, ZIP, fallos y exclusión")
    file_repository()

    step("índice de repositorios")
    analyze("http://10.0.2.2:8800/indice")
    # La única entrada ya está agregada: el índice se guarda y no la duplica.
    tap(text("Add 1 repositories", scroll=True))
    time.sleep(5)
    alive()
    # La lista va por nombre y el índice (nombre = host) queda arriba.
    scroll_top()
    containing("Index · ", scroll=True)
    text("Export repositories", scroll=True)
    screenshot("indice")

    step("sin servidores, lo descargado sigue sonando")
    subprocess.run(["docker", "stop", "navidrome", "jellyfin"], check=True)
    subprocess.run(["pkill", "-f", "test_server.py"], check=True)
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
