"""Smoke test on a fresh CI emulator, at 320 dp and increased font size."""
import re
import subprocess
import time
from pathlib import Path
from xml.etree import ElementTree

folder = Path("screens")
folder.mkdir(exist_ok=True)


def shell(*args):
    subprocess.run(["adb", "shell", *map(str, args)], check=True)


def snap(name):
    time.sleep(.65)
    (folder / f"{name}.png").write_bytes(subprocess.check_output(
        ["adb", "exec-out", "screencap", "-p"]))


def tap(label):
    for _ in range(3):
        time.sleep(.6)
        shell("uiautomator", "dump", "/sdcard/window.xml")
        tree = ElementTree.fromstring(subprocess.check_output(
            ["adb", "exec-out", "cat", "/sdcard/window.xml"]))
        for node in tree.iter("node"):
            if any(label in node.get(field, "") for field in ("text", "content-desc")):
                x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
                shell("input", "tap", (x+right)//2, (y+bottom)//2)
                return
    snap("failure")
    (folder / "missing.xml").write_bytes(ElementTree.tostring(tree, encoding="utf-8"))
    raise AssertionError(label)


shell("wm", "size", "640x1280")
shell("wm", "density", 320)
shell("settings", "put", "system", "font_scale", "1.2")
subprocess.run(["adb", "install", "apk/app-debug.apk"], check=True)
shell("am", "start", "-W", "-n", "ru.kilotonna.app/.MainActivity")
snap("plan")
tap("Добавить")
snap("editor")
shell("input", "swipe", 320, 920, 320, 380, 450)
snap("sets")
tap("Отмена")
tap("Начать тренировку")
tap("Отметить подход 1")
snap("timer")
tap("Добавить 15")
tap("Изменить подход 2")
snap("log")
tap("Записать")
tap("Пропустить отдых")
snap("workout")
tap("Готово")
tap("Завершить")
snap("history")
shell("input", "swipe", 320, 1030, 320, 250, 400)
snap("chart")
tap("Профиль")
snap("profile")
tap("Настройки")
snap("settings")
