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

An unknown `facing` is an error.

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

A transparent interaction display covers the panel. A click or an attack (main hand) resolves the widget with the same
ray as hover and runs its callback (`onClick` of a [button](/libraries/ui3d/button), `onChange` of a
[toggle](/libraries/ui3d/toggle)). A click that misses every widget does nothing. A disabled widget runs no callback.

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
