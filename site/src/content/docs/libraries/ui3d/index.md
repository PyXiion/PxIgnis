---
title: ui3d
description: In-world UI panels from virtual displays - layout, widgets, hover and click, bound to refs.
---

`core:ui3d` builds flat UI panels in the world from [`core:display`](/libraries/display) displays. Values bind to
[`core:ref`](/libraries/ref); sizes are in blocks, see [Layout](/libraries/ui3d/layout).

```lua
local ref = require "core:ref"
local ui  = require "core:ui3d"

local score = ref.new(0)
local hp    = ref.new(1.0)

local p = ui.panel { at = pos, facing = "north", width = 3 } {
  ui.col { gap = 0.05, pad = 0.1,
    ui.text("Score: {score}", { score = score }),
    ui.bar { value = hp },
    ui.row { gap = 0.05,
      ui.button { "+1", onClick = function(player) score:inc() end },
      ui.button { "Exit", style = "danger", onClick = leave,
                  disabled = function() return score:get() < 10 end },
    },
  },
}
p:remove()
```

## Pages

| Page | Contents |
|---|---|
| [Panel](/libraries/ui3d/panel) | `ui.panel` options, per-player trees, hover and press, `Panel` and widget methods, geometry helpers |
| [Layout](/libraries/ui3d/layout) | `col`, `row`, `stack`, `box`, sizes and units |
| [Text](/libraries/ui3d/text), [Button](/libraries/ui3d/button), [Icon](/libraries/ui3d/icon), [Bar](/libraries/ui3d/bar), [Toggle](/libraries/ui3d/toggle) | The widgets |
| [List](/libraries/ui3d/list) | `ui.list` and `ui.scrollbar`: a window of rows over many items, scrolled with the hotbar wheel |
| [show and each](/libraries/ui3d/show-each) | Conditional and repeated nodes |
| [Styles](/libraries/ui3d/styles) | Themes, style states, sounds |
| [Reactivity](/libraries/ui3d/reactivity) | Plain, `Ref` and function props |
| [Composition](/libraries/ui3d/composition) | Wrapper functions and children as numeric entries |

## How it works

A panel is a declarative tree of descriptors built by `ui.col`, `ui.text` and the other constructors. `ui.panel`
instantiates the tree, lays it out and draws it with virtual displays: text quads for rectangles, text displays for
labels and icons, item displays for 3D icons. The displays exist only as packets sent to viewers near the panel.

Hover and clicks use the same look ray: see [hover and press](/libraries/ui3d/panel#hover-and-press) and [clicks](/libraries/ui3d/panel#clicks). Only the subtree that depends on a changed value is redrawn ([what rebuilds](/libraries/ui3d/reactivity#what-rebuilds)).
