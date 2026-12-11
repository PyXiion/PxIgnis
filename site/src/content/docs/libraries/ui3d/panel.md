---
title: Panel
description: ui.panel options, per-player trees, hover and press looks, panel methods and geometry helpers.
---

`ui.panel(opts)(tree)` creates a panel and returns a `Panel`.

```lua
local p = ui.panel { at = pos, facing = "north", width = 3, reach = 6 } {
  ui.col { pad = 0.1, ui.text "Hello" },
}
```

## Options

| Option | Type | Default | Meaning |
|---|---|---|---|
| `at` | `{x, y, z}` | required | Panel centre. |
| `facing` | `"north"`, `"south"`, `"east"`, `"west"` | `"south"` | Direction the front faces. |
| `width`, `height` | number | natural size of the tree | Size in blocks. Give `height` to keep the panel from shifting when the content changes. |
| `world` | `World` | the overworld | |
| `theme` | table | built-in styles | Styles and icons, see [Styles](/libraries/ui3d/styles). |
| `reach` | number | 8 | Hover and click distance in blocks. |
| `range` | number | 24 | Per-player panels: distance within which a player gets a tree. |
| `input` | `"both"`, `"use"`, `"attack"` | `"both"` | Which input can activate the panel. Use is main-hand only. |

An unknown `facing` or `input` is an error.

`tree` is a node, a list of nodes (layered like `stack`), or `function(player)` returning a node.

### Per-player trees

With `function(player)` the panel builds one tree for each player within `range`. The tree is shown only to that
player and removed when the player leaves. A plain panel is shown to everyone near it.

```lua
ui.panel { at = pos } (function(player)
  return ui.text("Hi {name}", { name = player.name })
end)
```

## Methods

| Method | Meaning |
|---|---|
| `panel:get(id, player?)` | The widget whose `id` prop matches. A per-player panel needs the `player` whose tree to search. Returns `nil` when none matches. |
| `panel:frame(player?)` | A snapshot of the resolved frame, including natural width, height and orientation. A per-player panel needs its player; returns `nil` when there is no instance. |
| `panel:remove()` | Removes every display and disconnects every binding. Safe to call twice. |
| `widget:set(props)` | Sets props to plain values and refreshes the displays. |

`Ui3dWidget` also exposes `kind`, `p` (the current resolved props) and `rect` (layout rectangle in blocks from the
panel's top-left corner).

## Hover and press

Hover is computed each tick for every viewer: the ray from the player's eye along the look direction is intersected
with the panel plane and mapped to the interactive widget under it (`button`, `toggle`). A block between the eye and
the hit point cancels the hover.

The hover and press looks are per viewer. A hovered widget shows an overlay (a second set of displays in the `hover`
style) that only the player concerned sees; a pressed one shows the `press` style for 4 ticks the same way. Players
hovering or pressing different widgets do not affect each other. A per-player panel restyles the widget itself instead,
and only its player sees it.

Sounds play to the player concerned: see [Styles](/libraries/ui3d/styles#sounds).

## Clicks

A transparent interaction display covers the panel. Use and attack share hover's reach, front-face and block occlusion
checks, and private widgets can only be activated by their viewer. A miss, a blocked ray or disabled widget runs no
callback. Off-hand use is ignored; an attack packet does not supply a hand. All of these checks happen before a toggle
changes its state.

`onClick(player, event)` and `onChange(value, player, event)` expose the accepted interaction. Existing callbacks may
ignore the extra argument. The table has:

| Field | Meaning |
|---|---|
| `action` | `"use"` or `"attack"` |
| `hand` | `"main"` for use, absent for attack |
| `hit` | World-space `{x, y, z}` of the eye ray on the panel plane, not the centre of the shield |
| `distance` | Blocks from the eye to that hit |
| `x`, `y` | Hit in layout coordinates, from the left and top respectively |

Application checks like membership, permissions and idempotence still belong in the game callback. For a toggle that
must not react to attacks, set `input = "use"` on the panel instead of filtering in `onChange` after a value has changed.

```lua
local panel = ui.panel { world = world, at = at, facing = "north", input = "use" } {
  ui.button { "Connect", id = "port", onClick = function(player, event)
    if not canConnect(player) then return end
    connect(player, event.hit)
  end },
}
```

## Geometry helpers

The pure functions behind the panel. Coordinates `x, y` are layout coordinates: blocks from the top-left corner, y
down.

| Function | Result |
|---|---|
| `ui.frame(at, facing, w, h)` | Frame `{o, r, u, n, w, h, q}`: origin, unit axes right, up and front normal, size, display rotation. |
| `ui.offset(frame, u, v, z)` | `{x, y, z}` world offset from the panel centre of the point `u` right, `v` up, `z` in front. |
| `ui.project(frame, eye, dir, range?)` | `x, y, t`: layout point and ray distance, or `nil` when the ray is parallel, hits the back, is beyond `range` or misses. Blocks do not occlude. |
| `ui.layout(root, w?, h?)` | Lays out a built node tree, sets `rect` on every node, returns the size used. |
| `ui.hit(node, x, y)` | The interactive node of a laid-out tree under `x, y`; later siblings win. |

`ui.layout` and `ui.hit` take the node tree of an instantiated panel (nodes with `p`, `children`, `rect`), not the
descriptors returned by the constructors.

### Attach a model to the centre of a widget

Use the **resolved** frame so the result also matches panels that take their natural size. For a per-player panel,
supply the same viewer to both methods and scope the display to that viewer. Re-read the frame and rectangle after a
layout update; each frame snapshot is independent of the panel's current internal layout.

```lua
local frame = panel:frame(viewer)
local widget = panel:get("port", viewer)
if frame and widget then
  local r = widget.rect
  local d = ui.offset(frame, r.x + r.w / 2 - frame.w / 2,
      frame.h / 2 - (r.y + r.h / 2), 0.03)
  local centre = vec(frame.o.x + d.x, frame.o.y + d.y, frame.o.z + d.z)
  world:display("item", centre, {
    item = { id = "minecraft:iron_ingot", item_model = "mygame:port" },
    mode = "fixed", billboard = "fixed", transform = { l = frame.q },
    viewers = { viewer },
  })
end
```

Use `frame.r`, `frame.u`, and `frame.n` to align a path or face. Account for the item model's own FIXED-mode orientation
when authoring its visible front.
