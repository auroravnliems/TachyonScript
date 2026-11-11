# ADR 0008: Provider-neutral custom content and a client-side packet layer

## Context

Servers rarely run vanilla content. Custom items, blocks and furniture come from Nexo,
Oraxen or ItemsAdder (often with MythicMobs items next to them), and the most requested
effects — holograms per player, clickable client-side buttons, outlines only one player
sees, rewriting what a client receives — need packets. Script languages reach these
through untyped reflection add-ons tied to one plugin version, so a script written for
Oraxen breaks when a server moves to Nexo, and a packet script can freeze the network
thread or leak entities after a reload.

TachyonScript's value is that a script is type checked, reload safe, thread safe on
Folia and reviewed by the security analyzer. Third-party APIs must keep those
properties.

## Decision

Three layers in `tachyon-platform-paper`, all declared in the standard library (so the
CLI, LSP and documentation know them without the plugins) and implemented through
facades that never expose a third-party type:

* **`content.*`** — one API for custom items, blocks, furniture and glyphs. Ids are
  qualified by provider (`nexo:ruby_sword`, `oraxen:ruby_sword`,
  `itemsadder:shop:ruby_sword`, `mythic:SkeletonKingSword`) or bare (first active
  provider that knows the id, in the order of `integrations.content-order`). Providers
  (`NexoContent`, `OraxenContent`, `ItemsAdderContent`, `MythicItemsContent`) implement one
  small interface; each is instantiated by class name only when its plugin is enabled,
  so a missing plugin never loads its classes.
* **Normalized events** — TachyonScript owns Bukkit events (`content.block.place`,
  `content.furniture.interact`, `content.loaded`, `mythic.mob.death`, ...). A bridge per
  provider listens to the provider's own events, fires ours only while a script handles
  them, and copies cancellation back. Scripts react to "a custom block was broken"
  regardless of the plugin that owns it.
* **`packets.*`** (PacketEvents) —
  * *Virtual entities*: client-side entities (displays, interactions, armor stands, any
    living type) that exist only in packets: no ticking, no saving, no orphans after a
    crash. A per-viewer tracker spawns and despawns them by distance and world, they are
    tied to the script that created them (released on reload/disable) and to viewers
    (forgotten on quit). Clicks arrive through `onClick` on the clicking player's thread.
  * *Per-viewer views of real entities*: glowing outline and custom name for one viewer,
    kept true by rewriting the outgoing metadata of that entity for that viewer.
  * *Interception*: `packets.onReceive/onSend(types, handler)` with an explicit list of
    PacketEvents type names (validated), so unrelated packets never enter script code. The
    handler runs on the connection's network thread with typed accessors and `cancelled`;
    work on the world is handed to the player's thread (`after 0 ticks for player`).
  * Metadata indices are **calibrated at run time** from the server's own
    `EntityDataAccessor` fields (Mojang-mapped Paper), with the 1.21.x table as fallback,
    so a protocol shift changes no code.
* **`mythic.*`** — spawn, identify and level MythicMobs, cast skills, mob spawn/death
  events; MythicMobs items take part in `content.*`.

Third-party APIs are `compileOnly`, non-transitive, from the vendors' repositories, so
every call is checked against the real signatures; the plugin jar bundles none of them.

## Options considered

* *Reflection only (like Vault).* No build dependency, but no compiler check of dozens of
  signatures that change between plugin versions; rejected for the large APIs.
* *Expose each plugin's API as-is.* Faster to write, but scripts would depend on one
  plugin and on its event classes; rejected in favour of normalized ids and events.
* *Raw packet access (`packet.write(…)`).* Maximal but untyped, version-specific and easy
  to crash clients with; the layer offers typed operations and typed views instead.
* *Real hidden entities (`setVisibleByDefault(false)`).* Version-proof but they tick, live
  in chunks and cannot differ per viewer; kept for cases that need server physics.

## Consequences

* A script that uses `content.*` runs unchanged on Nexo, Oraxen or ItemsAdder servers.
* Without a provider, reads are neutral (`null`, `false`, empty lists) and actions report
  a clear error naming the missing plugin; nothing fails to load.
* Packet handlers are bounded by the same execution limits as other script code, but
  they run on network threads: the documentation and the security notes say so.
* ItemsAdder cannot be run in automated tests (licensed); its provider is verified
  against the real API jar at compile time only.
