# TachyonScript

A compiled, statically typed scripting language for Paper and Folia Minecraft
servers, with compile-time checks, transactional reloads and a typed server API.

```tys
const PREFIX = "<gold>[Server]</gold> "

playerdata var coins: int = 100

event player.join {
    player.send("{PREFIX}<green>Welcome, {player.name}! You have {player.coins} coins.")
    if player.health < 10.0 {
        player.health = player.maxHealth
    }
}

event block.break {
    if !player.hasPermission("build.bypass") {
        event.cancel()
        player.send("<red>You cannot break {block.type} here.")
    }
}

@playerOnly
@cooldown(10 seconds)
command shop {
    let menu = Menu(3, "<dark_green>Shop")
    menu.set(13, ItemStack(Material.DIAMOND, 1, "<aqua>Diamond", ["<gray>100 coins"]), click => {
        if click.player.coins >= 100 {
            click.player.coins -= 100
            click.player.give(ItemStack(Material.DIAMOND))
        }
    })
    menu.open(player)
}
```

> **Status: 2.0.0.** The language, the standard library (menus, items,
> databases, saved data, boss bars, sidebars, Vault, PlaceholderAPI, ...), the
> Paper/Folia platform and the plugin are covered by tests. The core integration
> probe passes on Paper and Folia 26.3 and on Paper 26.4.1, on both execution backends.
> Download it from the [releases](https://github.com/auroravnliems/TachyonScript/releases); the
> [release notes](https://github.com/auroravnliems/TachyonScript/wiki/Release-Notes) list what changed.

## Why

* **Mistakes are found before anything runs.** Scripts are type-checked when they
  load. Errors name the file, line and column, show the code, and suggest fixes:

  ```text
  ERROR scripts/welcome.tys:4:12 [TYS0201]

    4 |     player.sned("{PREFIX}<green>Welcome, {player.name}!")
      |            ^^^^

  Unknown member 'sned' on Player.

  Did you mean:
      send
  ```

* **Everything is built in.** Commands with typed arguments and cooldowns, timers,
  variables saved per server or per player, SQL databases, menus, items, inventories,
  worlds, boss bars, sidebars, holograms, web requests, JSON, Vault and PlaceholderAPI —
  more than 1,700 functions and properties and 266 events, no addons required.
* **Reloads never break a working server.** `/tys reload` compiles in the background
  and switches atomically; a script with errors keeps its previous working version, and
  everything a reloaded script started (timers, menus, boss bars) is cleaned up.

* **Scripts pass security review before activation.** Compiler-backed static and taint
  checks report exact source locations and quarantine dangerous code, including active
  versions and dependents. Optional Qwen review and Discord alerts use configured
  credentials. AI outages warn by default without holding otherwise eligible scripts;
  deterministic enforcement remains active. See [security configuration and administration](https://github.com/auroravnliems/TachyonScript/wiki/Security).
* **Safe by construction.** Values inserted into messages are plain text, so players
  cannot inject formatting; SQL can only be written in the script, so SQL injection is a
  compile error; `null` must be handled before a value is used.
* **Folia is supported, not emulated.** Handlers run on the region thread that owns
  the event; changes to entities and blocks owned elsewhere are scheduled on their owners.
* **No work that could be done in advance happens at run time.** Names, types,
  overloads, constants (`Material.DIAMOND`) and bindings are resolved when a script
  loads. The interpreter runs a compact register code with no reflection, no text
  parsing and no allocation per call.
* **Runaway scripts cannot hang the server.** Recursion depth and execution time
  are limited; errors are rate-limited and point at the script line.

## Performance

Measured with JMH on a shared 4-vCPU cloud VM (more results are in
[Performance and Folia](https://github.com/auroravnliems/TachyonScript/wiki/Performance-and-Folia)):

| | Time |
|---|---|
| Send a message with two values (pre-parsed template) | ~0.26 µs |
| Same message parsed with MiniMessage per send | ~6.6–8.2 µs |
| Run a small event handler through the engine | ~44 ns |
| Event that no script handles | no listener registered |

The interpreter is much slower than JIT-compiled Java for tight arithmetic loops
(20–80×); scripts mostly call into the server, where that matters less. The opt-in
bytecode backend (`runtime.backend: bytecode`) runs such loops about 11 times faster.

## Getting started

### Server owners

Put `TachyonScript-2.0.0.jar` from the
[releases](https://github.com/auroravnliems/TachyonScript/releases) into `plugins/`
on a Paper or Folia 26.3 or Paper 26.4.1 server (Java 25), start it, and edit scripts in
`plugins/TachyonScript/scripts/`. The wiki has pages on [installation](https://github.com/auroravnliems/TachyonScript/wiki/Installation),
[commands and permissions](https://github.com/auroravnliems/TachyonScript/wiki/Admin-Commands) and [configuration](https://github.com/auroravnliems/TachyonScript/wiki/Configuration).
The plugin reports usage numbers to bStats; see
[what it sends and how to turn it off](https://github.com/auroravnliems/TachyonScript/wiki/FAQ#does-tachyonscript-send-anything-about-my-server).

For `packets.*` and virtual entities, install [PacketEvents 2.15.1](https://github.com/retrooper/packetevents/releases/tag/v2.15.1)
as a separate plugin. Use the Spigot jar for both Paper and Folia.

### Checking scripts without a server

```sh
./gradlew :tachyon-cli:installDist
tachyon-cli/build/install/tys/bin/tys check plugins/TachyonScript/scripts
tachyon-cli/build/install/tys/bin/tys dump code my-script.tys
tachyon-cli/build/install/tys/bin/tys dump passes my-script.tys
tachyon-cli/build/install/tys/bin/tys security plugins/TachyonScript/scripts
tachyon-cli/build/install/tys/bin/tys fmt plugins/TachyonScript/scripts
```

`tys security` reports what the plugin's security checks would block or warn about, with
the rule of every finding (exit status 3 when a script would be blocked). `tys fmt`
re-indents scripts without changing a single token. `tys lsp` is a language server; the
VS Code extension in [editors/vscode](editors/vscode) starts it and adds highlighting.

`tys check` exits with status 1 when a script has errors, so it can run in CI.
Use `--no-optimize` or repeat `--disable-pass=<name>` with `check`/`dump` to
diagnose optimizer problems. `dump passes` verifies and prints every intermediate
IR snapshot.

### Writing addons

An addon is a Paper plugin that gives scripts new functions, types and events. It compiles
against the library on `repo.asgmc.net`:

```kotlin
repositories {
    maven("https://repo.asgmc.net/releases")
}

dependencies {
    compileOnly("net.asgmc.tachyonscript:tachyon-stdlib:2.0.0")
}
```

[Writing addons](https://github.com/auroravnliems/TachyonScript/wiki/Writing-Addons) has the same for Gradle Groovy and Maven, and a complete addon.

## Documentation

Everything is in the [wiki](https://github.com/auroravnliems/TachyonScript/wiki), which is also on [wiki.asgmc.net](https://wiki.asgmc.net/tachyonscript/):

* [Your first script](https://github.com/auroravnliems/TachyonScript/wiki/Your-First-Script), [language basics](https://github.com/auroravnliems/TachyonScript/wiki/Language-Basics) and
  [complete recipes](https://github.com/auroravnliems/TachyonScript/wiki/Recipes)
* [Coming from Skript](https://github.com/auroravnliems/TachyonScript/wiki/Coming-from-Skript), with both languages side by side
* [API reference](https://github.com/auroravnliems/TachyonScript/wiki/API-Reference): every event, function, property and type
* [Release notes](https://github.com/auroravnliems/TachyonScript/wiki/Release-Notes)

[learnscript.asgmc.net](https://learnscript.asgmc.net/en/) has lessons with an editor that checks
your script as a server would.

## How it works

```text
.tys ─► lexer ─► parser ─► type checker ─► typed register IR ─► verifier ─► optimizer ─► verifier
      ─► assembler (packed int[] code) ─► linker (natives, templates, constants) ─► interpreter
```

Everything up to the interpreter is independent of Bukkit: the compiler, CLI and
tests run without a server. The platform module implements the standard library's
declarations on the Paper API.

| Module | Contents |
|--------|----------|
| `tachyon-api` | Type model, declarations, native function interfaces, addon API |
| `tachyon-language` | Source files, diagnostics, lexer, parser, type checker |
| `tachyon-ir` | Typed register IR, verifier, optimizer |
| `tachyon-compiler` | Lowering to IR and the compilation driver (module graph) |
| `tachyon-runtime` | Assembler, linker, interpreter, runtime values |
| `tachyon-engine` | Transactional loading, dispatch, commands, scheduling, saved data, databases |
| `tachyon-stdlib` | Standard library declarations (mostly generated) and server-independent implementations |
| `tachyon-security` | Security scan, AI review, quarantine, approvals and the audit log |
| `tachyon-platform-paper` | Paper/Folia bindings (mostly generated), event bridge, menus, text service |
| `tachyon-plugin` | The plugin: `/tys`, configuration, reload, PlaceholderAPI expansion |
| `tachyon-cli` | The `tys` command-line tool |
| `tachyon-playground` | The web service behind learnscript.asgmc.net |
| `tachyon-tests` | In-memory test platform and end-to-end tests |
| `tachyon-integration` | Checks that run on real Paper and Folia servers |
| `tachyon-benchmarks` | JMH benchmarks |
| `tools/stdlib-gen` | Generator of the standard library from `spec/*.api` |

## Building

Use JDK 25 to build. The standalone CLI and engine still target Java 21.
The Gradle wrapper fetches Gradle and resolves the dependencies
from Maven Central, PaperMC and the plugin vendors.

```sh
./gradlew build                     # compile, test, build the plugin jar
./gradlew :tachyon-cli:test -Ptachyon.wiki=../wiki  # with a sibling wiki checkout
./gradlew :tachyon-benchmarks:jmh   # run the benchmarks
```

The build treats compiler warnings as errors. The tests compile the examples of this page and
of the wiki, and compare the wiki's API reference with the standard library. After a change to
the library, write it again with
`./gradlew -q :tachyon-cli:run --args="docs --wiki" > ../wiki/API-Reference.md`.

## License

GNU General Public License v2.0; see [LICENSE](LICENSE).
