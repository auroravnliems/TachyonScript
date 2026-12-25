"""Record what a real Paper server knows and says, for tachyon-playground (see docs/playground.md).

--export-profile writes the constants of the server's registries. --cases loads every script of a
corpus the way /tys reload does and writes the outcome to --result. Both use a new, disposable
localhost-only server with the plugin's default configuration.
Build first: gradlew :tachyon-plugin:shadowJar :tachyon-integration:jar
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import time

from run import HERE, OUTPUT, REPO, digest, download, without_metrics


def write(target: Path, result: dict, rows: str) -> None:
    """One line per row, so a new recording gives a readable diff."""
    entries = result.pop(rows)
    pairs = entries.items() if isinstance(entries, dict) else [(None, entry) for entry in entries]
    lines = [(f"{json.dumps(name)}: " if name else "") + json.dumps(value, ensure_ascii=False) for name, value in pairs]
    opening, closing = "{}" if isinstance(entries, dict) else "[]"
    head = json.dumps(result, ensure_ascii=False)[:-1]
    target.write_text(f'{head}, "{rows}": {opening}\n' + ",\n".join(lines) + f"\n{closing}}}\n", encoding="utf-8", newline="\n")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--servers", type=Path, default=HERE / "servers.json")
    parser.add_argument("--java", default="java")
    parser.add_argument("--eula-file", type=Path, required=True, help="an already accepted eula.txt")
    parser.add_argument("--timeout", type=int, default=900)
    parser.add_argument("--export-profile", type=Path)
    parser.add_argument("--cases", type=Path)
    parser.add_argument("--result", type=Path)
    args = parser.parse_args()
    if bool(args.export_profile) == bool(args.cases) or bool(args.cases) != bool(args.result):
        parser.error("use either --export-profile, or --cases with --result")
    if not re.search(r"^\s*eula\s*=\s*true\s*$", args.eula_file.read_text(encoding="utf-8"), re.M | re.I):
        parser.error("the EULA is not accepted in --eula-file")
    manifest = json.loads(args.servers.read_text(encoding="utf-8"))
    version = re.search(r"^version=(.+)$", (REPO / "gradle.properties").read_text(), re.M).group(1)
    plugin = REPO / f"tachyon-plugin/build/libs/TachyonScript-{version}.jar"
    run = OUTPUT / "runs" / f"{time.strftime('%Y%m%dT%H%M%S')}-parity-{manifest['minecraft']}"
    (run / "plugins/TachyonScript/scripts").mkdir(parents=True)  # keeps the plugin from adding example.tys
    shutil.copy2(plugin, run / "plugins")
    shutil.copy2(REPO / f"tachyon-integration/build/libs/TachyonIntegrationProbe-{version}.jar", run / "plugins")
    without_metrics(run)
    (run / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    with socket.socket() as available:
        available.bind(("127.0.0.1", 0))
        port = available.getsockname()[1]
    (run / "server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nview-distance=2\nsimulation-distance=2\n"
        "max-players=1\nlevel-type=minecraft:flat\nallow-nether=false\npause-when-empty-seconds=-1\n", encoding="utf-8")
    (run / "tmp").mkdir()  # servers running at once would fight over SQLite's native library in the shared one
    (run / "config").mkdir()
    (run / "config/paper-global.yml").write_text("_version: 31\nspark:\n  enabled: false\n", encoding="utf-8")
    command = [args.java, "-Xms512M", "-Xmx1536M", f"-Djava.io.tmpdir={run / 'tmp'}",
               "-Dtachyon.integration.parity.output=parity.json",
               f"-Dtachyon.integration.parity.build={manifest['paper']['build']}"]
    if args.cases:
        command.append(f"-Dtachyon.integration.parity.cases={args.cases.resolve()}")
    command += ["-jar", str(download("paper", manifest, OUTPUT / "cache")), "--nogui"]
    print(f"Starting {run}", flush=True)
    with (run / "server.log").open("w", encoding="utf-8") as log:
        process = subprocess.Popen(command, cwd=run, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                   creationflags=subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0)
        try:
            process.wait(timeout=args.timeout)
        except subprocess.TimeoutExpired:
            process.kill()
    output = run / "parity.json"
    if not output.is_file():
        print("\n".join((run / "server.log").read_text(encoding="utf-8", errors="replace").splitlines()[-40:]))
        return 1
    result = json.loads(output.read_text(encoding="utf-8"))
    if args.export_profile:
        write(args.export_profile, result, "keys")
        print(f"{len(result)} fields, wrote {args.export_profile}")
        return 0
    result["plugin_sha256"], result["cases_sha256"] = digest(plugin), digest(args.cases)
    loaded = sum(case["loads"] for case in result["cases"])
    print(f"{len(result['cases'])} cases, {loaded} loaded")
    write(args.result, result, "cases")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
