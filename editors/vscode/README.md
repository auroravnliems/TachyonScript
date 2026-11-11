# TachyonScript for VS Code

Support for TachyonScript (`.tys`), the scripting language for Paper and Folia servers.

* Highlighting: keywords, `event`/`command`/`function` names, strings with `{...}`
  interpolation, MiniMessage tags (`<red>`), `%placeholders%`, durations (`5 seconds`).
* Snippets: `event`, `command`, `every`, `after`, `function`, `menu`, `playerdata`,
  `healthscale`.
* With the `tys` command-line tool (Java 21+), the `tys lsp` language server adds compiler
  errors and the plugin's security findings as you type, completion after `server.`,
  `player.` and `event `, hover documentation, the Outline view and *Format Document*
  (the same layout as `tys fmt`).

## Setup

1. *Extensions* → `…` → *Install from VSIX…* → `tachyonscript-<version>.vsix`.
2. Unzip the `tys` download and set **TachyonScript › Server: Path**
   (`tachyonscript.server.path`) to its `bin/tys.bat` (Windows) or `bin/tys`.
   With `tys` on the `PATH` nothing needs to be set.
3. Open the server's `plugins/TachyonScript/scripts` folder: the language server checks it
   the way the plugin loads it, so imports between scripts resolve.

Without `tys`, highlighting and snippets still work; a notice says the server did not start.
`tachyonscript.server.enabled: false` turns the language server off.
