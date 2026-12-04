"""Prueba de extremo a extremo en un emulador: actualización, servidor, streaming y cola guardada."""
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


def main(old_apk, new_apk):
    shell("settings put secure show_ime_with_hard_keyboard 0", check=False)

    step("instalar versión anterior y actualizar")
    adb("install", old_apk)
    launch()
    alive()
    assert database_version() == 1
    adb("install", "-r", new_apk)
    launch()
    text("Home")
    alive()
    assert database_version() == 2, "La migración no se aplicó"
    screenshot("1-actualizada")

    step("invitación rellena el formulario")
    link = "sonora://invite?url=http%3A%2F%2F10.0.2.2%3A4533&name=Prueba&owner=CI"
    shell(f"am start -a android.intent.action.VIEW -d '{link}' {APP}")
    text("http://10.0.2.2:4533")
    tap(text("User"))
    shell("input text admin")
    tap(text("Password", scroll=True))
    shell(f"input text {os.environ['SONORA_TEST_PASSWORD']}")
    shell("input keyevent 111")
    label = text("Allow unencrypted HTTP", scroll=True)
    # El interruptor es el elemento marcable que está a la altura de su etiqueta.
    tap(find(lambda n: n.get("checkable") == "true" and abs(middle(n)[1] - label[1]) < 60))
    screenshot("2-formulario")
    tap(text("Test connection", scroll=True))
    text("Connection successful", scroll=True)
    tap(text("Save", scroll=True))
    time.sleep(8)
    alive()

    step("ajustes muestra el servidor")
    tap(text("Settings"))
    text("Songs: 3 · Artists: 1 · Albums: 1", scroll=True)
    screenshot("3-servidor")

    step("reproducir por streaming")
    tap(text("Library"))
    tap(text("Songs"))
    tap(text("Tono flac"))
    playing()
    screenshot("4-reproduciendo")
    alive()
    # Mini reproductor: abre la pantalla completa.
    bars = [n for n in nodes() if n.get("text") == "Tono flac"]
    tap(middle(bars[-1]))
    tap(text("Add favorite", scroll=True))
    text("Remove favorite")
    screenshot("5-reproductor")

    step("carpeta local y formatos")
    shell("input keyevent 4")  # sale del reproductor a pantalla completa
    time.sleep(2)
    local_formats()

    step("la cola sobrevive al cierre")
    tap(any_case("Home"))
    tap(any_case("Library"))
    tap(any_case("Songs"))
    tap(text("Tono mp3", scroll=True))
    playing()
    shell(f"am force-stop {APP}")
    launch()
    text("Tono mp3")
    alive()
    screenshot("6-cola-restaurada")
    print("TODO CORRECTO")


if __name__ == "__main__":
    try:
        main(sys.argv[1], sys.argv[2])
    finally:
        with open(f"{OUT}/logcat.txt", "w") as file:
            file.write(shell("logcat -d -t 1500", check=False))
