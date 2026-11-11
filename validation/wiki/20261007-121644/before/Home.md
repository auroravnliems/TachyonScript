# TachyonScript

This wiki documents **0.7.0-SNAPSHOT**, language level 2 and IR format 2, built for
Paper 1.21.11 with Java 21. See the [release notes](Release-Notes) for this update.

**TachyonScript** is a scripting language for Paper and Folia Minecraft servers.
Scripts are small text files you drop into `plugins/TachyonScript/scripts/`. They are
compiled when they load: every name, type and argument is checked, so mistakes are
reported with the line, the column and a suggestion *before* anything runs — and a
script with a mistake never replaces one that works.

```tys
playerdata var coins: int = 100

event player.join {
    player.send("<green>Welcome back, {player.name}! You have {player.coins} coins.")
}

@playerOnly
@cooldown(1 day)
command daily {
    player.coins += 50
    player.playSound(Sound.ENTITY_PLAYER_LEVELUP)
    player.send("<gold>+50 coins! You now have {player.coins}.")
}
```

## Why TachyonScript

* **Everything built in.** Events, commands with typed arguments, timers, variables
  saved per server or per player, SQL databases, menus, items, inventories, boss bars,
  sidebars, holograms, particles, sounds, web requests, JSON, Vault and PlaceholderAPI —
  more than 900 functions and properties and 111 events, without addons.
* **Checked before it runs.** Typos, wrong types and missing arguments are compile
  errors with suggestions, not surprises at 3 a.m.
* **Compiled once.** Scripts run as compact register code in TachyonScript's own engine,
  or, with the optional bytecode backend, as JVM code that HotSpot compiles; a message
  with values is sent without parsing MiniMessage again.
* **Safe.** Values in messages are plain text (no formatting injection), SQL can only be
  written in the script (no SQL injection), and runaway loops are stopped.
* **Controlled updates.** `/tys reload <file>` applies only that file and the necessary
  importers. `/tys disable` stops scripts immediately and remembers the stop across restarts.
* **Review before activation.** Deterministic [security checks](Security) run before scripts
  activate. Optional AI review and Discord alerts are off by default. A damaged security
  folder is repaired at startup, and quarantines stay in force.
* **Paper and Folia integration.** See the threading rules and limits in
  [Performance and Folia](Performance-and-Folia); this update was tested live on Paper and
  Folia with both execution backends.

## New in this update

* A damaged `plugins/TachyonScript/security/` folder no longer stops the plugin. 0.5.1 and
  0.6.0 could refuse to start with `Security audit integrity check failed; activation
  blocked` after the server stopped during a background AI review; 0.7.0 repairs such a
  folder on its first start and keeps every quarantine. See
  [Security](Security#audit-and-recovery).
* An optional [bytecode backend](Performance-and-Folia#bytecode-backend)
  (`runtime.backend: bytecode`) runs loops about 11 times and script calls about 3 times
  faster than the interpreter, which stays the default.
* `tys dump bytecode <file>` shows the generated JVM classes
  ([command-line tool](Admin-Commands#checking-scripts-without-a-server)).
* The [API reference](API-Reference) is unchanged: 111 events, 239 global entries and 780
  members across 187 type sections. Earlier changes are in the [release notes](Release-Notes).

## Start here

1. [Installation](Installation)
2. [Your first script](Your-First-Script)
3. [Language basics](Language-Basics)
4. [Recipes](Recipes) — complete scripts to copy

Coming from Skript? Read [Coming from Skript](Coming-from-Skript). Looking for a function?
Search the [API reference](API-Reference).

## All pages

| The language | The server | Running it |
|--------------|------------|------------|
| [Language basics](Language-Basics) | [Players](Players) | [Installation](Installation) |
| [Control flow](Control-Flow) | [Entities](Entities) | [Configuration](Configuration) |
| [Functions and lambdas](Functions-and-Lambdas) | [Items and inventories](Items-and-Inventories) | [Admin commands](Admin-Commands) |
| [Lists, maps and records](Lists-Maps-and-Records) | [Menus](Menus) | [Performance and Folia](Performance-and-Folia) |
| [Events](Events) | [Worlds, blocks and effects](Worlds-Blocks-and-Effects) | [Error handling](Error-Handling) |
| [Commands](Commands) | [Messages and text](Messages-and-Text) | [Writing addons](Writing-Addons) |
| [Timers and tasks](Timers-and-Tasks) | [Titles, boss bars and sidebars](Titles-Boss-Bars-and-Sidebars) | [API reference](API-Reference) |
| [Saving data](Saving-Data) | [Custom data tags](Custom-Data-Tags) | [FAQ](FAQ) |
| [Databases](Databases) | [Vault and PlaceholderAPI](Vault-and-PlaceholderAPI) | [Security](Security) |
| [Modules](Modules) | [Files, web and JSON](Files-Web-and-JSON) | [Release notes](Release-Notes) |
