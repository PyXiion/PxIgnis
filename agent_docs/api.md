# Lua API entry points

Start with the [Lua type stubs](../lua-types/) and the linked site reference. Check Kotlin or the bundled Lua
implementation for dispatch timing and edge cases. Keep the stubs, reference, and examples in sync with API changes.

| Topic | Reference | Implementation |
|---|---|---|
| Events | [Events](../site/src/content/docs/reference/events.md) | [`EventCatalog.kt`](../src/main/java/ru/pyxiion/ignis/events/EventCatalog.kt), [`GameEvents.kt`](../src/main/java/ru/pyxiion/ignis/events/GameEvents.kt) |
| `mc.*` | [`mc` API](../site/src/content/docs/reference/mc-api.md) | [`LuaMcApi.kt`](../src/main/java/ru/pyxiion/ignis/api/LuaMcApi.kt) |
| Math (quaternions, matrices, easing, springs) | [Math](../site/src/content/docs/reference/math-api.md) | [`Quat.kt`](../src/main/java/ru/pyxiion/ignis/api/Quat.kt), [`MathExt.kt`](../src/main/java/ru/pyxiion/ignis/api/MathExt.kt) |
| Commands | [Commands](../site/src/content/docs/reference/commands-api.md) | [`CommandSpec.kt`](../src/main/java/ru/pyxiion/ignis/commands/CommandSpec.kt), [`CommandSyntax.kt`](../src/main/java/ru/pyxiion/ignis/commands/CommandSyntax.kt), [`CommandRegistrar.kt`](../src/main/java/ru/pyxiion/ignis/commands/CommandRegistrar.kt) |
| Structures | [Structures](../site/src/content/docs/reference/structure-api.md) | [`StructureWrap.kt`](../src/main/java/ru/pyxiion/ignis/api/wrapper/StructureWrap.kt), [`StructureCapture.kt`](../src/main/java/ru/pyxiion/ignis/api/util/StructureCapture.kt) |
| Dialogs | [`core:dialog`](../site/src/content/docs/libraries/dialog.md) | [`dialog.lua`](../src/main/resources/dialog.lua), [`DialogApi.kt`](../src/main/java/ru/pyxiion/ignis/api/DialogApi.kt) |
| UI3D targeting and input | [Panel API](../site/src/content/docs/libraries/ui3d/panel.md) | [`panel.lua`](../src/main/resources/ui3d/panel.lua), [`geometry.lua`](../src/main/resources/ui3d/geometry.lua) |
| `ext:voice` | [Voice stubs](../plugins/voice/src/main/resources/lua-types/voice.lua) | [`VoiceModule.kt`](../plugins/voice/src/main/kotlin/ru/pyxiion/ignis/voice/VoiceModule.kt) |
| `ext:mapcanvas` | [Map canvas stubs](../plugins/mapcanvas/src/main/resources/lua-types/mapcanvas.lua) | [`MapCanvasModule.kt`](../plugins/mapcanvas/src/main/kotlin/ru/pyxiion/ignis/mapcanvas/MapCanvasModule.kt) |
| `ext:pxdev` | [Workbench](../docs/pxdev-workbench.md), [stubs](../lua-types/24-pxdev.lua) | [`DevModule.kt`](../src/main/java/ru/pyxiion/ignis/pxdev/DevModule.kt) |

## Dialog on join

```lua
local dialog = require "core:dialog"

mc.on("player.join", function(e)
    dialog.show(e.player, {
        title = "Welcome",
        body = { "The first arena is east of spawn." },
    }) -- The player sees the welcome dialog on join.
end)
```

Use `player.join` for gameplay UI. `player.login` can refuse entry with `e:cancel("reason")`.
PxIgnis does not expose dialogs during the connection's configuration phase before world entry. The raw
`player:showDialog(spec)` also targets gameplay, and `player.custom_click` receives replies in that phase.

## Events and commands

Built-in event handlers get one event table `e`; call `e:cancel()` on cancellable events before the first yield.
Errors in cancellable built-in handlers also cancel the event. Custom events use `ns:name`, and `mc.emit` passes the
arguments to their handlers as-is.

Register commands at script load with `register { "syntax", run = function(ctx) ... end }`. Read named arguments
from `ctx.args`, and use `handle:sub { ... }` for subcommands. Set `anySource = true` to allow non-player sources;
then `ctx.player` can be `nil`.
