# Live Paper/Folia integration

## 2.0.0-BETA

Run on 2026-12-22 with Temurin 25.0.4.1 on Windows 11, all with the same plugin jar. Each server
was new, listened on localhost only and stopped cleanly.

| Server | PacketEvents 2.15.1 | Without |
|---|---:|---:|
| Paper 26.3 build 277 | 39 passed | 36 passed |
| Folia 26.3 build 31 | 43 passed | 40 passed |
| Paper 26.4.1 build 81 | 39 passed | 36 passed |

The numbers are the same on the interpreter and the bytecode backend; Paper 26.3 without
PacketEvents ran on the interpreter only. New since 1.1.0: items, blocks, mobs and server
functions of 2.0 run by the script itself, plus the error an older server gives for 26.4 API.

`player.py` joins with a small protocol client and runs `player.tys`: Tab suggestions, `/tys eval`,
own world border, hidden entities, breaking a block with changed drops, chunk changes, death and
respawn, quit reason, and on Paper a WorldGuard 7.0.22 region (enter, leave, lookup, build right).
Paper 26.3 passed 17 checks, Folia 14 and Paper 26.4.1 18, on both backends. GriefPrevention
18.0.0 was tried once by hand on Paper 26.3: the claim, its owner and the build right were right.
Residence has not run on a server. No test used a graphical client.

```sh
./gradlew build :tachyon-integration:jar
python tachyon-integration/run.py --project paper --packetevents --eula-file <eula.txt>
python tachyon-integration/run.py --project paper --servers tachyon-integration/servers-26.4.json --eula-file <eula.txt>
python tachyon-integration/player.py --project folia --eula-file <eula.txt>
```

## Minecraft 26.3

TachyonScript 1.1.0 passed the isolated server probe on 2026-12-16 with Temurin
25.0.4.1 on Windows 11. Each run used a fresh world and a localhost port. All five
runs verified script activation, reload and rollback, SQLite persistence and clean
shutdown. With PacketEvents installed, the probe also checked all 31 metadata
indices, independent IDs for a hologram and an interaction entity, packet listener
registration and cleanup on reload.

| Server | PacketEvents | Interpreter | Bytecode |
|---|---|---:|---:|
| Paper 26.3 build 277 | 2.15.1 | 33 passed | 33 passed |
| Folia 26.3 build 31 | 2.15.1 | 37 passed | 37 passed |
| Paper 26.3 build 277 | absent | 30 passed | not run |

A separate local protocol 777 client connected to Paper and Folia with the same
plugin jar and PacketEvents 2.15.1. It received spawn and metadata for the two
virtual entities, sent main-hand and off-hand interactions and a left click,
and checked the script callbacks, target IDs, hand, sneaking and cancellation
in the server logs. This checks protocol handling. Visual rendering was outside
the test.

The test runner and its fixture live in [tachyon-integration](../tachyon-integration/).
The [manifest](../tachyon-integration/servers.json) pins the server and PacketEvents
artifacts by SHA-256.

## Historical results for Minecraft 1.21.11

The 0.7.0-SNAPSHOT core integration probe passed locally on 2026-10-07 with
Microsoft JDK 21.0.12.1 on Windows 11, once with each execution backend, all four runs
on the same plugin jar (SHA-256 `2f5c0fa3d7f2024827073b8eeedf44123d655c749b53f7cc2808581ac43042d6`).
These are real servers running the production plugin, a separate test plugin and a
compiled `.tys` fixture.

| Server | Pinned build | Backend | Checks | Shutdown |
|---|---|---|---:|---|
| Paper 1.21.11 | 132 | interpreter | 28 passed | Exit 0, unload hook, SQLite flushed, no error log |
| Paper 1.21.11 | 132 | bytecode | 28 passed | Exit 0, unload hook, SQLite flushed, no error log |
| Folia 1.21.11 | 14 | interpreter | 32 passed | Exit 0, unload hook, SQLite flushed, no error log |
| Folia 1.21.11 | 14 | bytecode | 32 passed | Exit 0, unload hook, SQLite flushed, no error log |

One check more than in 0.6.0 (27 Paper, 31 Folia) confirms from the startup line that
the requested backend really runs the scripts. A fifth Paper run started with a
`security/` folder damaged by the old storage code (a forked journal and an empty
report): the plugin started, logged both recoveries, kept the damaged journal and passed
29 checks. Evidence: `validation/integration/runs/20261007T0024*`, `…T0025*`, `…T0026*`
and `…T002938229077Z-paper`; summary in `validation/claude-probes-0.7.0-20261007.log`.

The Folia probe requires two independently owned regions, 2,048 blocks apart; it
fails if both entities belong to the executing region. The Paper branch checks its
shared owner behavior. Tests cover:

- Plugin/script activation, actual spawn events and console command dispatch.
- Entity/block reads and writes on the owner, deferred writes to a remote owner,
  and rejection of foreign-region health/name/location reads and entity creation.
- Spawn/drop on an owned region, async entity reads, global-thread read rejection,
  teleport to another region and entity scheduling after the move.
- Entity timers and async → global → entity handoff.
- Transactional reload, saved values, failed-compile rollback, retired callback
  suppression and cancellation of scheduled work from the previous generation.
- A bounded but deliberately slow loop hitting the watchdog and a subsequent call
  recovering correctly. The fixture does not disable or bypass static security.
- Actual server stop with active scripts: unload hooks and persisted unload counter
  are checked after Java exits. SQLite is opened read-only by the runner; `saved=5`
  and `unloads=2` prove reload plus shutdown writes reached the database.

## Reproduce

Build the production plugin and the test-only probe with JDK 25. Use Python 3.11 or later.

```sh
./gradlew :tachyon-plugin:shadowJar :tachyon-integration:jar
python tachyon-integration/run.py --project folia --packetevents --eula-file /path/to/accepted/eula.txt
python tachyon-integration/run.py --project paper --packetevents --eula-file /path/to/accepted/eula.txt
```

Omit `--packetevents` to test the standalone plugin.
`--backend bytecode` runs the same probe on the bytecode backend (the default is
`interpreter`). `--seed-security <folder>` copies a security folder into the server first
and adds a check that it was recovered, for example one damaged by an older version.

`--ai-stub` enables the AI reviewer against a loopback stand-in configured like Groq's free
plan (`provider: gpt-oss`, `max-request-bytes: 14336`, `max-output-tokens: 3072`). The
stand-in refuses the first request with HTTP 429 and `Retry-After: 61`, the second with
`Retry-After: 2`, and approves the rest. The server stays up until a review is approved after
the long pause, and the run checks that the provider name only warns, that the alert
announces the resume, that the short pause was waited out and that the deferred review
resumed without a reload (`ai_stub_requests` in `result.json` lists every request). While AI
review is enabled the engine refuses loads on the tick thread, so the probe checks that
refusal and then reloads off the tick thread, as `/tys reload` does.

On Windows use `gradlew.bat`; `--java` accepts an explicit Java executable. An
existing EULA file must contain `eula=true`. `--accept-eula` is also available for
an operator or CI environment that explicitly accepts the Minecraft EULA.

Downloads use the [PaperMC downloads service](https://docs.papermc.io/misc/downloads-service/)
and [PacketEvents releases](https://github.com/retrooper/packetevents/releases).
The runner checks SHA-256 even for cached jars. It creates a new directory under
`tachyon-integration/build/runs/`, binds to localhost on an available port, installs
the test artifacts, fixture and optional PacketEvents plugin, and disables external AI/Discord services.
It never loads a live server's configuration. The normal timeout is 300 seconds;
the runner sends `stop` and allows up to 60 seconds for shutdown before termination.

Each run writes `probe-result.json`, `result.json` and the full `server.log`, with
artifact/fixture hashes and platform information. An exit code of zero alone is
insufficient: probe checks, unload, saved data and error-free logs must all pass.
Results from failed attempts are retained in their own directories.

The [CI matrix](../.github/workflows/integration.yml) builds and runs both servers
on pull requests, pushes to main and manual dispatch, and uploads evidence even
when a check fails. It has been added locally; no remote CI run is claimed here.

## Findings and limits

The first Folia attempt correctly quarantined an infinite-loop fixture. The fixture
was changed to a long finite loop, keeping security policy intact. The next attempt
revealed two production problems: legacy entity getters accessed Bukkit state
before ownership checks, and plugin shutdown tried to schedule onto Folia's stopped
global scheduler. Both now have regression tests and passing live coverage. Failed
attempts are evidence of those findings, not successful validation.

The automated CI probe runs without a player client. It does not verify menus,
player disconnection, inventories during disable, PlaceholderAPI/Vault, external
MySQL, multi-world travel, or prolonged load/reload stress. Existing Paper GUI
results do not establish Folia GUI coverage. The scheduler model follows the
[PaperMC Folia guidance](https://docs.papermc.io/paper/dev/folia-support/), but a
`folia-supported` marker is not a claim that every binding and addon is verified.

The historical 2026-10-06 snapshot was recorded in `validation/integration/evidence-20261006.json`.
