# PxIgnis

![Version](https://img.shields.io/badge/version-0.20.0-purple)
![Minecraft 1.21.11](https://img.shields.io/badge/MC-1.21.11-green)
![Minecraft 26.3](https://img.shields.io/badge/MC-26.3-green)

PxIgnis is a server-side Lua scripting mod for Fabric. Write custom commands, event handlers, minigames, and in-world UIs as plain `.lua` files in `config/ignis/`, then apply changes live with `/ignis reload` without restarting the server.

> This project is developed with the assistance of AI. Humans were harmed (and included) during development too.

[Modrinth](https://modrinth.com/mod/SYYlZZEi) · [Documentation](https://ignis.pyxiion.ru) · [Документация (RU)](https://ignis.pyxiion.ru/?lang=ru) · [Quick Start](https://ignis.pyxiion.ru/guide/getting-started) · [Changelog](site/src/content/docs/changelog.md)

---

## Highlights

- **Events and commands.** Hook into player, block, entity, and server events. Register Brigadier commands with typed arguments, tab completion, and permissions.
- **Coroutines and async tasks.** Wait across ticks with `async.sleep()`, run HTTP requests with `async.fetch()`, and offload heavy work with `async.parallel()` without blocking the main thread.
- **Packet-based displays and 3D UI.** Spawn spinning item and text holograms with `core:display`, or build clickable in-world panels with `core:ui3d` and reactive `core:ref` state.
- **Persistent storage and packages.** Store per-player or global JSON state in `player.data` and `mc.data`. Organize larger projects into `ignis.json` packages with dependency ordering.
- **Editor autocomplete.** Point LuaLS at `lua-types/` for full IntelliSense across the `mc.*` API and built-in modules.

---

## Examples

### Blink

Teleport to the block you look at when using an ender eye, with particles and sound on both ends.

![Blink](https://raw.githubusercontent.com/PyXiion/PxIgnis/master/docs/media/blink.gif)

```lua
local portal = particle("reverse_portal")

mc.on("player.use_item", function(e)
    if e.itemId ~= "minecraft:ender_eye" then return end

    local p = e.player
    local hit = p:raycast(40)
    if not (hit and hit.type == "block") then return end

    local from, to = p.pos, hit.hit
    p.world:emit(portal, from, { count = 60, spread = 0.4 })
    p:teleport(to.x, to.y, to.z)
    p.world:emit(portal, to, { count = 60, spread = 0.4 })
    p:playSound("minecraft:entity.enderman.teleport", 1, 1.2)
end)
```

### Floating loot

Spawn a spinning, bobbing diamond with a hologram label where you look. Display entities are packet-only, so they create no server entity overhead and clean themselves up when their lifetime expires.

![Spinning diamond](https://raw.githubusercontent.com/PyXiion/PxIgnis/master/docs/media/spinning-diamond.gif)

```lua
local display = require "core:display"
local async = require "async"

register {
    "cache",
    run = function(ctx)
        local p = ctx.player
        local hit = p:raycast(6)
        local spot = (hit and hit.hit or p.pos) + vec(0, 1.5, 0)

        local gem = display.item(p.world, spot, "minecraft:diamond", { scale = 1.5, mode = "fixed" })
            :spin({ 0, 1, 0 }, 80)
            :life(400)
        display.text(p.world, spot + vec(0, 0.8, 0), "§b§lDiamond Cache"):life(400)

        async.task(function()
            while gem.valid do
                gem:flyTo(spot + vec(0, 0.3, 0), 40)
                async.sleep(40)
                gem:flyTo(spot, 40)
                async.sleep(40)
            end
        end)
    end,
}
```

### In-world UI panel

Build interactive 3D panels in the world. Buttons highlight on hover and play click sounds, while text, progress bars, and toggles react to `core:ref` updates automatically.

![ui3d panel](https://raw.githubusercontent.com/PyXiion/PxIgnis/master/docs/media/ui3d-panel.gif)

```lua
local ref = require "core:ref"
local ui = require "core:ui3d"

register {
    "panel",
    run = function(ctx)
        local p = ctx.player
        local score = ref.new(0)
        local hp = ref.new(1.0)
        local toggle = ref.new(false)

        ui.panel {
            at = p.eyePos + p.dir * 3,
            facing = "north", width = 3, height = 1.6, world = p.world,
        } {
            ui.col { gap = 0.06, pad = 0.12,
                ui.text { "Arena", size = 0.25 },
                ui.text("Score: {score}", { score = score }),
                ui.bar { value = hp, h = 0.14 },
                ui.row { gap = 0.06,
                    ui.button { "+1", onClick = function() score:inc() end },
                    ui.button { "Hurt", style = "danger",
                        onClick = function() hp:update(function(v) return math.max(0, v - 0.2) end) end },
                    ui.button { "Heal", onClick = function() hp:set(1.0) end },
                },
                ui.row {
                    ui.text { "Show diamond? ", align = "left", grow = true },
                    ui.toggle { value = toggle },
                },
                ui.show(toggle, ui.text { "Bonus: ", ui.item "minecraft:diamond" }),
            },
        }
    end,
}
```

### Live scoreboard

Update a per-player sidebar every second using an async loop and persistent `player.data`.

![Sidebar](https://raw.githubusercontent.com/PyXiion/PxIgnis/master/docs/media/sidebar.gif)

```lua
local async = require "async"

async.task(function()
    while true do
        for _, p in ipairs(mc.players) do
            p.sidebar = {
                title = "§6§lMy Server",
                lines = {
                    "§7Online: §f" .. #mc.players,
                    "§7Health: §c" .. math.floor(p.health),
                    "§7Joins: §a" .. (p.data.joins or 0),
                },
            }
        end
        async.sleep(20)
    end
end)
```

---

## Installation

PxIgnis is server-side only; clients do not need to install it.

| Target | Java | Fabric Loader | Fabric API | Fabric Language Kotlin |
|--------|------|---------------|------------|------------------------|
| **1.21.11** | 21 | ≥0.19.2 | ≥0.141.4 | ≥1.13.11+kotlin.2.3.21 |
| **26.3** | 25 | ≥0.20.1 | ≥0.166.0 | ≥1.13.11+kotlin.2.3.21 |

1. Download the jar for your Minecraft version from [Modrinth](https://modrinth.com/mod/SYYlZZEi) or [GitHub Releases](https://github.com/PyXiion/PxIgnis/releases) and place it in `mods/`.
2. Start the server once to generate `config/ignis/demo.lua`.
3. Add or edit `.lua` files in `config/ignis/`, then run `/ignis reload` (requires OP level 4 or `px.ignis`).

### Optional plugins

- **[`ignis-voice`](plugins/voice)** — Play `.ogg` and `.wav` audio to players through Simple Voice Chat without a resource pack. See the [voice docs](https://ignis.pyxiion.ru/reference/voice/).
- **[`ignis-mapcanvas`](plugins/mapcanvas)** — Render custom images and canvases onto Minecraft maps.

---

## Building from source

Run Gradle on JDK 25:

```sh
./gradlew build                        # Minecraft 1.21.11 (default)
./gradlew build -PtargetVersion=26.3   # Minecraft 26.3
./gradlew test                         # Unit tests
```

Built jars are written to `build/libs/`.

---

## License

GNU Lesser General Public License v3.0. See [LICENSE.txt](LICENSE.txt).
