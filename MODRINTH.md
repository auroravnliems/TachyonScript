# TachyonScript

**A compiled, statically typed scripting language for Paper and Folia.**
Write server logic in a clean, readable language — and find your mistakes *before* they reach your players.

> Paper & Folia **26.3**, Paper **26.4.1** · Java **25** · No addons required

---

## What is TachyonScript?

TachyonScript (`.tys` files) lets you build commands, events, menus, economy shops, scoreboards, timers and more — without writing a Java plugin and without the runtime surprises of a loosely typed script engine.

Every script is **type-checked when it loads**. Typos, wrong argument types and unhandled `null`s are reported with the file, line, column and a suggested fix — instead of silently failing in the middle of a game.

```tys
const PREFIX = "<gold>[Server]</gold> "

playerdata var coins: int = 100

event player.join {
    player.send("{PREFIX}<green>Welcome, {player.name}! You have {player.coins} coins.")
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

---

## Features

### Mistakes are caught before anything runs
Clear compile errors that point at the exact spot and tell you what you probably meant:

```text
ERROR scripts/welcome.tys:4:12 [TYS0201]

  4 |     player.sned("{PREFIX}<green>Welcome, {player.name}!")
    |            ^^^^

Unknown member 'sned' on Player.

Did you mean:
    send
```

### Everything built in
**1,600 functions and properties** and **259 events** out of the box:

- Commands with typed arguments, aliases, sub-commands, permissions and cooldowns
- Timers and scheduled tasks
- Variables saved per server or per player (`persistent var`, `playerdata var`)
- SQLite and MySQL databases with SQL written directly in the script
- Chest menus, items, inventories, recipes
- Worlds, blocks, entities, effects
- Titles, boss bars, sidebars, holograms
- Web requests, JSON, files
- **WorldGuard, GriefPrevention, Residence** regions with enter and leave events
- **Vault** (economy, chat, groups) and **PlaceholderAPI** (`%tys_...%`) support

### Reloads never break a working server
`/tys reload` compiles in the background and switches over atomically.
If a script has errors, **its previous working version keeps running**. Everything a reloaded script started (timers, menus, boss bars) is cleaned up automatically.

### Security review for your scripts
Scripts go through compiler-backed static and taint analysis before activation. Dangerous code is reported with exact source locations and quarantined. An optional AI review and Discord alerts are available if you configure your own credentials — and an AI outage never takes your server down.

### Safe by construction
- Values inserted into messages are plain text — players **cannot inject formatting**.
- SQL can only be written in the script itself, so **SQL injection is a compile error**.
- `null` must be handled before a value is used.
- Recursion depth and execution time are limited, so **a runaway script cannot hang the server**.

### Real Folia support
Not emulated, not "just works until it doesn't": handlers run on the region thread that owns the event, and changes to entities or blocks owned elsewhere are scheduled on their owners.

### Fast
Names, types, overloads, constants (`Material.DIAMOND`) and bindings are resolved when a script loads. The interpreter runs compact register code with no reflection, no text parsing and no per-call allocation. An opt-in **bytecode backend** is also available.

| Benchmark (JMH, shared 4-vCPU VM) | Time |
|---|---|
| Send a message with two values (pre-parsed template) | ~0.26 µs |
| Run a small event handler through the engine | ~44 ns |
| Event that no script handles | no listener registered |

---

## Installation

1. Download `TachyonScript-2.0.0-BETA.jar` and put it in your `plugins/` folder.
2. Start the server. TachyonScript creates `plugins/TachyonScript/` with `config.yml` and an example script.
3. Write your scripts in `plugins/TachyonScript/scripts/` and run `/tys reload`.

Prefix a file or folder name with `-` (for example `-old-shop.tys`) to disable it without deleting it.

**Requirements:** Paper or Folia 26.3, or Paper 26.4.1. Java 25.
**Optional:** [PacketEvents 2.15.1](https://github.com/retrooper/packetevents/releases/tag/v2.15.1) for virtual entities and packet listeners, [Vault](https://www.spigotmc.org/resources/vault.34315/), [PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/).
SQLite and MySQL drivers are provided by Paper — nothing else is needed.

---

## Commands & permissions

| Command | Permission | Description |
|---|---|---|
| `/tys help` | `tachyonscript.admin` | List available commands |
| `/tys reload [script\|all]` | `tachyonscript.reload` | Apply changes safely |
| `/tys disable [script\|all]` | `tachyonscript.manage` | Emergency stop |
| `/tys enable <script\|all>` | `tachyonscript.manage` | Re-enable and reload |
| `/tys scripts` / `/tys info <script>` | `tachyonscript.admin` | See what each script declares |
| `/tys errors` | `tachyonscript.admin` | Compile and runtime errors |
| `/tys status` | `tachyonscript.admin` | Storage, databases, commands, placeholders |
| `/tys profile start\|stop\|report` | `tachyonscript.profile` | Time spent per handler, command and task |
| `/tys security <action>` | `tachyonscript.security.admin` | Inspect, scan, approve, quarantine |

`tachyonscript.*` grants everything. All permissions default to operators.

---

## Coming from Skript?

TachyonScript is a different language, not a Skript clone — but the ideas map across (events, commands, variables, timers), and there is a dedicated *Coming from Skript* guide in the wiki. The main difference: your script is **compiled and checked up front**, so errors show up when you reload, not when a player triggers them.

---

## Documentation

A full wiki covers installation, language basics, events, menus, items, databases, saving data, Vault/PlaceholderAPI, Folia notes, the security system and a complete API reference.

## Support & feedback

Found a bug or want a feature? Open an issue or leave a comment on the project page — bug reports with the script and the error message are the most helpful.

## License

GNU General Public License v2.0.
