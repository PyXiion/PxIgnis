# API surface (site reference)

When writing scripts, prefer linking to docs over source code.
When updating the API, always ask user if he wants to update the documentation (site) & lua-types (<project>/lua-types/*.lua).

| Topic                     | File                                                                                             |
|---------------------------|--------------------------------------------------------------------------------------------------|
| All events (mc.on)        | [`EventCatalog.kt`](src/main/java/ru/pyxiion/ignis/events/EventCatalog.kt), fields in [`GameEvents.kt`](src/main/java/ru/pyxiion/ignis/events/GameEvents.kt) (also `/reference/events` in site docs) |
| mc.\* API                 | [`LuaMcApi.kt`](src/main/java/ru/pyxiion/ignis/api/LuaMcApi.kt)                                  |
| Structures (capture/save/place) | [`StructureWrap.kt`](src/main/java/ru/pyxiion/ignis/api/wrapper/StructureWrap.kt) (`save`, `place`), `WorldWrap.captureStructure`; pure parts (bounds, 500 000-block cap, save path, root choice) in [`StructureCapture.kt`](src/main/java/ru/pyxiion/ignis/api/util/StructureCapture.kt); writes go through `Vfs.writeTarget` (per-root symlink checks) |
| Voice plugin (`ext:voice`) | [`VoiceModule.kt`](plugins/voice/src/main/kotlin/ru/pyxiion/ignis/voice/VoiceModule.kt), types in [`voice.lua`](plugins/voice/src/main/resources/lua-types/voice.lua), design `docs/plugins.md`, site `/reference/voice` |
| `register` syntax + types | [`CommandSyntax.kt`](src/main/java/ru/pyxiion/ignis/commands/CommandSyntax.kt); table fields in `CommandSpec.kt`, tree rules (permissions, shared nodes) in `CommandTrie.kt`, execution in `CommandRegistrar.kt`; design `docs/commands.md` |
| **Full docs**             | **ignis.pyxiion.ru**                                                 |

`register { "syntax", run = function(ctx) ... end }` takes its arguments from `ctx.args`, keyed by the names in the syntax.
For `register { "cmd <arg1:word> <arg2:player>", run = ... }` the values are `ctx.args.arg1` and `ctx.args.arg2`. Options (`permission`, `aliases`, `description`, `cooldown`, `anySource`, `suggest`) are fields of the same table; `handle:sub { ... }` adds subcommands.

Event handlers get one table `e` (`mc.on("block.break", function(e) ... e:cancel() end, { priority = "high" })`).
Event names are checked: a built-in name or a namespaced custom name (`mymod:boss_killed`); anything else is an error.
