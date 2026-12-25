"""Run player.tys against one connected protocol client in a new, disposable localhost-only server.

Build first: gradlew :tachyon-plugin:shadowJar
The client only knows the login, configuration and movement packets of the pinned versions.
"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import shutil
import socket
import struct
import subprocess
import sys
import threading
import time
import uuid

from run import HERE, OUTPUT, REPO, download, without_metrics

NAME = "TysLocalTest"


def varint(number: int) -> bytes:
    out = bytearray()
    while number > 127:
        out.append(number & 127 | 128)
        number >>= 7
    return bytes(out) + bytes([number])


def text(value: str) -> bytes:
    return varint(len(value.encode())) + value.encode()


def read_varint(data) -> int:
    number = 0
    for shift in range(0, 35, 7):
        byte = data.read(1)
        if not byte:
            raise EOFError
        number |= (byte[0] & 127) << shift
        if byte[0] < 128:
            return number
    raise ValueError("varint too long")


def client(port: int, manifest: dict, stop: threading.Event, heard: list[str]) -> None:
    """Joins and answers what the server waits for until it is kicked.

    Clientbound play packets have their 26.3 numbers here; 26.4.1 added one near the start.
    """
    with socket.create_connection(("127.0.0.1", port), timeout=30) as connection:
        stream = connection.makefile("rb")

        def send(packet: int, body: bytes = b"") -> None:
            content = varint(packet) + body
            connection.sendall(varint(len(content)) + content)

        send(0, varint(manifest["protocol"]) + text("localhost") + struct.pack(">H", port) + varint(2))
        send(0, text(NAME) + uuid.uuid4().bytes)
        state, loaded = "login", False
        while not stop.is_set():
            data = io.BytesIO(stream.read(read_varint(stream)))
            packet = read_varint(data)
            if state == "login":
                if packet != 2:
                    raise RuntimeError(f"login refused: {data.read(300)}")
                send(3)
                state = "configuration"
            elif state == "configuration":
                if packet == 2:
                    raise RuntimeError(f"disconnected: {data.read(300)}")
                if packet == 15:  # known packs: none
                    send(7, b"\0")
                if packet in (4, 5):  # keep alive, ping
                    send(packet, data.read())
                if packet == 20:  # code of conduct
                    send(9)
                if packet == 3:
                    send(3)
                    state = "play"
            else:
                packet -= manifest["play_packet_shift"]
                if packet == 32:
                    return  # kicked
                if packet == 45:  # keep alive
                    send(28, data.read())
                if packet in (15, 124):  # command suggestions, chat
                    heard.append(re.sub(rb"[^\x20-\x7e]+", b" ", data.read()).decode())
                if packet == 62:  # ping
                    send(45, data.read())
                if packet == 11:  # chunk batch
                    send(11, struct.pack(">f", 5.0))
                if packet == 73:  # position: accept it
                    teleport = read_varint(data)
                    position, _, rotation = data.read(24), data.read(24), data.read(8)
                    send(0, varint(teleport) + position + rotation)
                    if not loaded:
                        send(44)
                        send(15, varint(1) + text("/tswarp a"))
                        loaded = True
                    # A small step, as a real client reports after arriving.
                    # The server allows one position per client tick.
                    send(13)
                    x, y, z = struct.unpack(">3d", position)
                    send(30, struct.pack(">3d", x + 0.1, y, z) + b"\1")
                    send(13)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", choices=("paper", "folia"), required=True)
    parser.add_argument("--servers", type=Path, default=HERE / "servers.json")
    parser.add_argument("--java", default="java")
    parser.add_argument("--backend", choices=("interpreter", "bytecode"), default="interpreter")
    parser.add_argument("--eula-file", type=Path, required=True, help="an already accepted eula.txt")
    args = parser.parse_args()
    if not re.search(r"^\s*eula\s*=\s*true\s*$", args.eula_file.read_text(encoding="utf-8"), re.M | re.I):
        parser.error("the EULA is not accepted in --eula-file")
    manifest = json.loads(args.servers.read_text(encoding="utf-8"))
    version = re.search(r"^version=(.+)$", (REPO / "gradle.properties").read_text(), re.M).group(1)
    regions = args.project == "paper"  # WorldGuard does not run on Folia
    run = OUTPUT / "runs" / f"{time.strftime('%Y%m%dT%H%M%S')}-player-{args.project}-{manifest['minecraft']}-{args.backend}"
    scripts = run / "plugins/TachyonScript/scripts"
    scripts.mkdir(parents=True)
    shutil.copy2(REPO / f"tachyon-plugin/build/libs/TachyonScript-{version}.jar", run / "plugins")
    for plugin in ("worldedit", "worldguard") if regions else ():
        shutil.copy2(download(plugin, manifest, OUTPUT / "cache"), run / "plugins")
    shutil.copy2(HERE / "player.tys", scripts)
    without_metrics(run)
    (run / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    # Offline-mode ids are the MD5 of "OfflinePlayer:<name>"; the whitelist is on by default.
    offline = uuid.UUID(bytes=hashlib.md5(f"OfflinePlayer:{NAME}".encode()).digest(), version=3)
    (run / "whitelist.json").write_text(json.dumps([{"uuid": str(offline), "name": NAME}]), encoding="utf-8")
    with socket.socket() as available:
        available.bind(("127.0.0.1", 0))
        port = available.getsockname()[1]
    flat = {"layers": [{"block": "minecraft:bedrock", "height": 1}, {"block": "minecraft:stone", "height": 63},
                       {"block": "minecraft:grass_block", "height": 1}], "biome": "minecraft:plains"}
    (run / "server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nnetwork-compression-threshold=-1\n"
        "view-distance=2\nsimulation-distance=2\nmax-players=2\nspawn-protection=0\nlevel-type=minecraft:flat\n"
        "allow-nether=false\npause-when-empty-seconds=-1\ndifficulty=peaceful\n"
        "generator-settings=" + json.dumps(flat, separators=(",", ":")) + "\n", encoding="utf-8")
    (run / "tmp").mkdir()  # servers running at once would fight over SQLite's native library in the shared one
    (run / "config").mkdir()
    (run / "config/paper-global.yml").write_text(
        "_version: 31\nspark:\n  enabled: false\nthreaded-regions:\n  threads: 2\n", encoding="utf-8")
    (run / "plugins/TachyonScript/config.yml").write_text(
        f"storage:\n  type: sqlite\nruntime:\n  backend: {args.backend}\n"
        "security:\n  ai:\n    enabled: false\n  discord:\n    enabled: false\n", encoding="utf-8")
    flags = subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0
    process = subprocess.Popen([args.java, "-Xms512M", "-Xmx1536M", f"-Djava.io.tmpdir={run / 'tmp'}", "-jar",
                                str(download(args.project, manifest, OUTPUT / "cache")), "--nogui"],
                               cwd=run, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                               text=True, encoding="utf-8", errors="replace", creationflags=flags)
    log: list[str] = []
    changed = threading.Condition()

    def drain() -> None:
        with (run / "server.log").open("w", encoding="utf-8") as file:
            for line in process.stdout:
                file.write(line)
                with changed:
                    log.append(line.rstrip())
                    changed.notify_all()

    def wait(pattern: str, seconds: int) -> bool:
        with changed:
            return changed.wait_for(lambda: any(re.search(pattern, line) for line in log), seconds)

    def console(command: str) -> None:
        process.stdin.write(command + "\n")
        process.stdin.flush()

    threading.Thread(target=drain, daemon=True).start()
    stop = threading.Event()
    problems: list[str] = []
    heard: list[str] = []

    def play() -> None:
        try:
            client(port, manifest, stop, heard)
        except (OSError, EOFError, ValueError, RuntimeError) as error:
            problems.append(f"client: {error!r}")

    try:
        if not wait("PLAYER_READY", 120) or not wait(r"Done \(", 60):
            problems.append("the server or the script did not start")
        else:
            threading.Thread(target=play, daemon=True).start()
            if not wait(rf"{NAME}.* logged in", 40):
                problems.append("the client did not join")
            time.sleep(2)  # the client accepts its first position and chunks
            if regions:
                console(f"op {NAME}")
            console("tys eval 1 + 2")
            console('tys eval log("PLAYER_OK eval-statement {server.onlinePlayers.size}")')
            modern = manifest["minecraft"] != "26.3"
            if modern:
                console(f"tsmods {NAME}")
            console(f"tsplayer {NAME} {str(regions).lower()}")
            if not wait("PLAYER_DONE", 40):
                problems.append("the checks did not finish")
            wait("quit-reason", 10)
    finally:
        stop.set()
        if process.poll() is None:
            console("stop")
            try:
                process.wait(timeout=60)
            except subprocess.TimeoutExpired:
                process.kill()
                problems.append("the server did not stop")
    passed = sorted({m.group(1) for line in log if (m := re.search(r"PLAYER_OK (\S+)", line))})
    if not any("alpha" in line and "ax" in line and "beta" not in line for line in heard):
        problems.append("the client did not get the command suggestions alpha and ax")
    problems += [line for line in log if re.search(r"PLAYER_FAIL|\b(?:ERROR|SEVERE)\]|TachyonRuntimeError", line)]
    result = {"project": args.project, "minecraft": manifest["minecraft"], "backend": args.backend, "version": version,
              "passed": passed, "problems": problems, "client_heard": heard, "evidence": str(run)}
    (run / "result.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result, indent=2))
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
