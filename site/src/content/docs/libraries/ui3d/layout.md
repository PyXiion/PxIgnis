---
title: Layout
description: ui.col, ui.row, ui.stack and ui.box - containers, sizes and growth.
---

1 unit = 1 block. Sizes, gaps and paddings are in blocks (`gap = 0.05`).

```lua
ui.row { gap = 0.05, align = "center",
  ui.text "Name",
  ui.box { grow = true },
  ui.button { "OK", w = 0.6 },
}
```

## Containers

`ui.col { ... }`, `ui.row { ... }`, `ui.stack { ... }`: the numeric entries are the children.

- `col`: children one below another. `row`: children one after another.
- `stack`: children on top of each other, later ones above.
- `ui.show` and `ui.each` nodes are transparent: their children count as children of the parent container.

| Prop | Type | Default | Meaning |
|---|---|---|---|
| `gap` | number, Ref, function | 0 | Space between children along the main axis. |
| `pad` | number, Ref, function | 0 | Space between the container edge and its children. |
| `align` | `"stretch"`, `"start"`, `"center"`, `"end"` | `"stretch"` | Placement on the cross axis. |

Containers also take the [common props](#common-props).

## Common props

Every node:

| Prop | Type | Default | Meaning |
|---|---|---|---|
| `id` | string | | Name for `panel:get(id)`. Not bound. |
| `w`, `h` | number, Ref, function | natural size | Fixed width and height. |
| `grow` | `true` or number, Ref, function | 0 | Share of the free space along the parent's main axis; `true` is weight 1. |
| `style` | string, Ref, function | the widget kind | Style name, see [Styles](/libraries/ui3d/styles). An unknown name is an error. |

## Box

`ui.box { w =, h =, grow = }` is an empty spacer. `ui.box(0.5)` is `ui.box { w = 0.5 }`.
