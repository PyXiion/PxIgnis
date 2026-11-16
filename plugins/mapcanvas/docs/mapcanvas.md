---
title: MapCanvas plugin (ext:mapcanvas)
description: Draw on virtual 128x128 map canvases, show them to players and hang them on packet-only item-frame walls.
---

`ignis-mapcanvas` is a PxIgnis [plugin](/reference/packages/): a separate mod jar that goes next to PxIgnis in `mods/`.
It gives scripts a pixel canvas that players see as a filled map, so you can draw images, charts or a minimap without
touching the world.

```lua
local mapcanvas = require("ext:mapcanvas")
```

Without the plugin, `require("ext:mapcanvas")` fails with `plugin 'mapcanvas' is not installed`; use
`pcall(require, "ext:mapcanvas")` for scripts that can run without it.

## Quick start

```lua
local mapcanvas = require("ext:mapcanvas")

local canvas = mapcanvas.canvas()
canvas:clear(mapcanvas.color("water"))
canvas:fill(32, 32, 64, 64, mapcanvas.color("grass"))
canvas:pixel(64, 64, mapcanvas.rgb(255, 200, 0))

register {
    "map",
    run = function(ctx)
        canvas:show(ctx.player)
        ctx.player:give(canvas:item("My canvas"))   -- hold it to see the image
    end,
}
```

## How it works

- A canvas is 128x128 pixels. Each pixel is a map palette byte (`baseColor * 4 + brightness`; 0 to 3 are transparent).
  Drawing outside the canvas is clipped.
- Canvases exist only as packets. Their ids start at `1000000000` and nothing is saved into the world, so a canvas
  never collides with a real map.
- Changes are collected and sent at the end of every tick: one patch per viewer (the bounding rectangle of the changed
  pixels), plus the icons when they changed. A viewer first gets the full image, then patches.

## Colors

| Call | Result |
|---|---|
| `mapcanvas.color(name, shade?)` | Palette byte for a vanilla map color name (`grass`, `stone`, `water`, `color_red`, ... and the shortcuts `red`, `green`, `blue`, `gray`, `white`). |
| `mapcanvas.rgb(r, g, b)` | The palette byte nearest to an RGB color. Never transparent. |

`shade` is the vanilla brightness id, default `1`: `0` is x180/255, `1` is x220 (normal), `2` is x255 (brightest) and
`3` is x135 (darkest).

## Canvas

`mapcanvas.canvas()` returns a new, transparent canvas.

| Call | Description |
|---|---|
| `c:fill(x, y, w, h, color)` | Fills a rectangle. |
| `c:pixel(x, y, color)` | Sets one pixel. |
| `c:blit(x, y, w, h, bytes)` | Copies `w * h` palette bytes (a string, row-major) into a rectangle. |
| `c:clear(color?)` | Fills the whole canvas; the default is `0` (transparent). |
| `c:icons(list)` | Replaces all map icons (see below). |
| `c:show(player)` | Shows the canvas to a player. |
| `c:hide(player)` | Stops showing it to a player. |
| `c:item(name?)` | A `filled_map` item that displays this canvas. Hold it to see the image. |
| `c:wall(world, pos, facing, cols, rows, canvases)` | Builds a wall of item frames (see below). |
| `c:flush()` | Sends pending changes now instead of at the end of the tick. Call it before `free()` (see below). |
| `c:free()` | Stops sending and forgets the canvas. Viewers keep the last image they received; changes not yet sent are dropped. |
| `c.id` | The virtual map id. |
| `c.viewers` | The online players the canvas was shown to with `show`. |

### Final frame before `free()`

`free()` does not send what is still pending, so drawing a last frame and freeing in the same tick would show viewers
the previous image. `flush()` sends it first:

```lua
canvas:fill(0, 0, 128, 128, mapcanvas.color("gray"))
canvas:flush()   -- viewers get the gray frame
canvas:free()    -- and keep it
```

Normal drawing needs no `flush()`: changes go out on their own every tick.

### Icons

```lua
canvas:icons({
    { type = "player", x = 0, z = 0, rot = 4 },
    { type = "red_marker", x = -40, z = 25, name = "Base" },
})
```

- `type` is a vanilla map decoration id: `player`, `frame`, `red_marker`, `blue_marker`, `target_x`, `target_point`,
  `player_off_map`, `player_off_limits`, `mansion`, `monument`, `white_banner`, ...
- `x` and `z` run from `-128` to `127` across the whole map; `0` is the center.
- `rot` is `0` to `15` (default `0`). `name` is optional.

## Walls

A wall is a grid of invisible item frames that exist only as packets, each showing one canvas.

```lua
local tiles = {}
for i = 1, 6 do tiles[i] = mapcanvas.canvas() end

local wall = tiles[1]:wall(world, vec(100, 70, 200), "south", 3, 2, tiles)
-- ...
wall:remove()
```

- `pos` is the block of the top-left frame as a viewer sees it, and `facing` is the direction the frames face
  (`"north"`, `"south"`, `"east"`, `"west"`).
- `canvases` holds `cols * rows` canvases in row-major order from the top left.
- Players in `world` within 48 blocks see the wall automatically.
- `wall:remove()` sends remove packets to every viewer and forgets the wall.
