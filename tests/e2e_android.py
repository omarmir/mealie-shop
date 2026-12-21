#!/usr/bin/env python3
"""Drive the installed debug UI against a disposable Mealie API fixture."""

import argparse
from datetime import datetime, timezone
import json
import os
import re
import socket
import subprocess
import threading
import time
import xml.etree.ElementTree as ET
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

PACKAGE = "com.mealie.shop"
ROOT = Path(__file__).resolve().parents[1]


def page(items):
    return {"items": items, "total_pages": 1}


class MealieFixture(BaseHTTPRequestHandler):
    labels = [
        {"id": "produce", "name": "Produce", "color": "#597E42"},
        {"id": "dairy", "name": "Dairy Products", "color": "#B0A0C4"},
    ]
    food = {"id": "skyr", "name": "Skyr", "label": labels[1]}
    items = [
        {"id": "tomatoes", "display": "Cherry tomatoes", "label": labels[0], "checked": False},
        {"id": "lemons", "display": "Lemons", "label": labels[0], "checked": True},
    ]

    def reply(self, data, status=200):
        body = json.dumps(data).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def signed_in(self):
        if self.headers.get("Authorization") == "Bearer e2e-session":
            return True
        self.reply({}, 401)
        return False

    def do_GET(self):
        if not self.signed_in():
            return
        path = urlsplit(self.path).path
        if path == "/api/households/shopping/lists/weekly":
            self.server.list_reads += 1
            if self.server.unreachable:
                self.connection.shutdown(socket.SHUT_RDWR)
                return
        for item in self.items:
            if path == "/api/households/shopping/items/" + item["id"]:
                self.reply(item)
                return
        routes = {
            "/api/households/shopping/lists": page([{"id": "weekly", "name": "Weekly Shopping"}]),
            "/api/households/shopping/lists/weekly": {
                "id": "weekly",
                "name": "Weekly Shopping",
                "listItems": self.items,
                "labelSettings": [
                    {"labelId": label["id"], "label": label, "position": index}
                    for index, label in enumerate(self.labels)
                ],
            },
            "/api/foods": page([self.food]),
            "/api/units": page([{"id": "tub", "name": "Tub"}]),
            "/api/groups/labels": page(self.labels),
        }
        if path in routes:
            self.reply(routes[path])
        else:
            self.reply({}, 404)

    def do_PUT(self):
        if not self.signed_in():
            return
        data = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        for item in self.items:
            if self.path == "/api/households/shopping/items/" + item["id"]:
                item["checked"] = data["checked"]
                self.reply(item)
                return
        self.reply({}, 404)

    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        if self.path == "/api/auth/token":
            credentials = parse_qs(body.decode("utf-8"))
            if credentials.get("username") == ["shopper@example.test"] and (
                credentials.get("password") == ["fixture-password"]
            ):
                self.reply({"access_token": "e2e-session"})
            else:
                self.reply({}, 401)
            return

        if not self.signed_in():
            return
        expected = {
            "shoppingListId": "weekly",
            "quantity": 3,
            "foodId": "skyr",
            "unitId": "tub",
            "note": "Plain",
            "labelId": "dairy",
        }
        if self.path != "/api/households/shopping/items" or json.loads(body) != expected:
            self.reply({"detail": "Unexpected shopping item payload"}, 422)
            return
        item = {"id": "added", "display": "3 tubs Skyr (Plain)", "label": self.labels[1], "checked": False}
        self.items.append(item)
        self.reply({"createdItems": [item], "updatedItems": [], "deletedItems": []}, 201)


class Android:
    def __init__(self, serial):
        self.command = [os.environ.get("ADB", "adb"), "-s", serial]

    def adb(self, *args):
        return subprocess.check_output([*self.command, *args], timeout=30).decode()

    def shell(self, *args):
        return self.adb("shell", *args)

    def nodes(self):
        self.shell("uiautomator", "dump", "/sdcard/mealie-shop-e2e.xml")
        return list(ET.fromstring(self.adb("exec-out", "cat", "/sdcard/mealie-shop-e2e.xml")).iter("node"))

    def wait_for(self, label):
        deadline = time.monotonic() + 18
        while time.monotonic() < deadline:
            nodes = self.nodes()
            for node in nodes:
                if label in (node.get("text"), node.get("content-desc")):
                    return node
        visible = [node.get("text") for node in nodes if node.get("text")]
        raise AssertionError(f"Missing {label!r}. Visible text: {visible}")

    def tap(self, label):
        node = self.wait_for(label)
        left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
        self.shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))

    def enter(self, field, value):
        self.tap(field)
        self.shell("input", "text", value)
        self.shell("input", "keyevent", "KEYCODE_BACK")

    def assert_hidden(self, label):
        assert all(node.get("text") != label for node in self.nodes()), label


def test_shopping(android, port):
    android.shell("am", "start", "-W", "-n", f"{PACKAGE}/.ShopActivity")
    android.enter("https://your-mealie-server", f"http://10.0.2.2:{port}")
    android.enter("Mealie email", "shopper@example.test")
    android.enter("Password", "fixture-password")
    if any(n.get("text") == "Save login with device unlock" and n.get("checked") == "true"
           for n in android.nodes()):
        android.tap("Save login with device unlock")
    android.tap("SIGN IN")

    android.wait_for("Weekly Shopping  ▾")
    android.assert_hidden("Refresh")
    android.wait_for("Produce")
    android.wait_for("Cherry tomatoes")
    android.wait_for("Previously purchased (1)  ▾")
    android.assert_hidden("Lemons")
    android.tap("Previously purchased (1)  ▾")
    android.wait_for("Lemons")
    android.tap("Previously purchased (1)  ▴")
    android.assert_hidden("Lemons")

    # A bulk edit can touch every timestamp without changing a purchase.
    for item in MealieFixture.items:
        item["updatedAt"] = datetime.now(timezone.utc).isoformat()
    android.tap("Cherry tomatoes")
    android.wait_for("Purchased today (1)  ▾")
    android.wait_for("Previously purchased (1)  ▾")
    android.tap("Undo")
    android.wait_for("Cherry tomatoes")
    android.assert_hidden("Purchased today (1)  ▾")

    appearance = next(
        node.get("content-desc") for node in android.nodes()
        if node.get("content-desc") in {"Switch to dark mode", "Switch to light mode"}
    )
    android.tap(appearance)
    android.wait_for("Switch to light mode" if appearance == "Switch to dark mode" else "Switch to dark mode")
    toggle = android.wait_for("Keep screen on")
    assert toggle.get("checked") == "false"
    assert toggle.get("class") == "android.widget.ToggleButton"
    android.tap("Keep screen on")
    assert android.wait_for("Keep screen on").get("checked") == "true"
    assert "KEEP_SCREEN_ON" in android.shell("dumpsys", "window")

    android.tap("Add item")
    android.tap("Choose food  ▾")
    android.enter("Search foods", "Skyr")
    android.tap("SEARCH")
    android.tap("Skyr")
    android.enter("Quantity", "3")
    android.tap("Unit  ▾")
    android.tap("Tub")
    android.enter("Note", "Plain")
    android.tap("Label  ▾")
    android.tap("Dairy Products")
    android.tap("ADD")
    android.wait_for("Dairy Products")
    android.wait_for("3 tubs Skyr (Plain)")


def test_polling(android, fixture, screenshot):
    MealieFixture.items.append({
        "id": "pears", "display": "Pears", "label": MealieFixture.labels[0], "checked": False,
    })
    android.wait_for("Pears")
    fixture.unreachable = True
    android.wait_for("Connection error")
    android.wait_for("Pears")
    if screenshot:
        screenshot.parent.mkdir(parents=True, exist_ok=True)
        screenshot.write_bytes(subprocess.check_output(
            [*android.command, "exec-out", "screencap", "-p"], timeout=30
        ))
    android.tap("Connection error")
    android.wait_for("Connection error")
    assert any(node.get("text", "").startswith("Could not sync.") for node in android.nodes())
    android.tap("SETTINGS")
    android.wait_for("Sign in to Mealie")
    android.tap("CANCEL")
    fixture.unreachable = False
    deadline = time.monotonic() + 18
    while any(node.get("content-desc") == "Connection error" for node in android.nodes()):
        assert time.monotonic() < deadline, "Sync indicator stayed visible after recovery"

    for key in ("KEYCODE_HOME", "KEYCODE_SLEEP"):
        android.shell("input", "keyevent", key)
        reads = fixture.list_reads
        time.sleep(6)
        assert fixture.list_reads == reads, f"List polled after {key}"
        if key == "KEYCODE_SLEEP":
            android.shell("input", "keyevent", "KEYCODE_WAKEUP")
            android.shell("wm", "dismiss-keyguard")
        android.shell("am", "start", "-W", "-n", f"{PACKAGE}/.ShopActivity")
        deadline = time.monotonic() + 18
        while fixture.list_reads == reads:
            assert time.monotonic() < deadline, f"Polling did not resume after {key}"
            time.sleep(0.25)


def test_scrolling(android):
    MealieFixture.items.extend(
        {"id": f"extra-{i}", "display": f"Groceries {i}", "checked": False}
        for i in range(40)
    )
    android.wait_for("Groceries 0")
    width, height = map(int, re.findall(r"(\d+)x(\d+)", android.shell("wm", "size"))[-1])
    x = str(width // 2)
    top, bottom = str(height // 6), str(height * 4 // 5)
    android.shell("input", "swipe", x, bottom, x, top, "300")
    android.assert_hidden("Weekly Shopping  ▾")
    assert all(n.get("content-desc") != "Keep screen on" for n in android.nodes())
    android.shell("input", "swipe", x, top, x, str(height // 3), "500")
    android.assert_hidden("Cherry tomatoes")
    android.wait_for("Weekly Shopping  ▾")
    android.wait_for("Connection")
    android.tap("Add item")
    android.wait_for("Item name")
    android.tap("CANCEL")
    appearance = next(n.get("content-desc") for n in android.nodes()
                      if n.get("content-desc") in {"Switch to light mode", "Switch to dark mode"})
    android.tap(appearance)
    android.wait_for("Add item")
    assert android.wait_for("Keep screen on").get("checked") == "true"
    android.tap("Keep screen on")
    assert android.wait_for("Keep screen on").get("checked") == "false"
    android.assert_hidden("Mealie Shop")
    assert any(n.get("text", "").startswith("Groceries ") for n in android.nodes())
    android.shell("input", "swipe", x, top, x, bottom, "100")
    android.wait_for("Cherry tomatoes")
    android.wait_for("Weekly Shopping  ▾")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="Serial of a disposable, unlocked Android emulator")
    parser.add_argument("--apk", type=Path, default=ROOT / "app/build/outputs/apk/debug/app-debug.apk")
    parser.add_argument("--screenshot", type=Path, help="Save the sync outage screenshot as a PNG")
    args = parser.parse_args()
    android = Android(args.serial)
    if not args.serial.startswith("emulator-") or android.shell("getprop", "ro.kernel.qemu").strip() != "1":
        parser.error("Use a disposable Android emulator. This test resets Mealie Shop app data.")
    android.adb("install", "-r", str(args.apk))
    android.shell("pm", "clear", PACKAGE)
    with ThreadingHTTPServer(("127.0.0.1", 0), MealieFixture) as fixture:
        fixture.list_reads = 0
        fixture.unreachable = False
        worker = threading.Thread(target=fixture.serve_forever, daemon=True)
        worker.start()
        try:
            test_shopping(android, fixture.server_port)
            test_polling(android, fixture, args.screenshot)
            test_scrolling(android)
        finally:
            fixture.shutdown()
            worker.join()
            android.shell("pm", "clear", PACKAGE)
            android.shell("rm", "-f", "/sdcard/mealie-shop-e2e.xml")
    print("Android E2E passed")


if __name__ == "__main__":
    main()
