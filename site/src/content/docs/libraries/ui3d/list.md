---
title: List
description: ui.list and ui.scrollbar - a window of rows over many items, scrolled with the hotbar wheel.
---

```lua
ui.list { rows = 5, items = items, scroll = offset, key = fn(item, i), render = fn(item, i) }
ui.scrollbar { scroll = offset, total = n | fn | ref, rows = 5, w = 0.1 }
```

```lua
local players = ref.new({})          -- array of tables, replaced when the roster changes
local offset  = ref.new(0)

ui.row { gap = 0.05,
  ui.list { rows = 5, items = players, scroll = offset,
    key = function(p) return p.id end,
    render = function(p) return ui.button(p.name) end },
  ui.scrollbar { scroll = offset, total = function() return #players:get() end, rows = 5 },
}
```

## ui.list

| Prop | Type | Default | Meaning |
|---|---|---|---|
| `rows` | whole number from 1 | required | Rows in the window. Chosen by the script, not derived from the size. |
| `items` | array table, `Ref` or function | required | The items. A function is computed like any function prop. |
| `scroll` | `Ref` | a `Ref` of its own | Zero-based index of the first row. The list writes its clamped value back. |
| `key` | `fun(item, i)` returning a string or number | the absolute index `i`, with its item | The identity of a row. Keys are unique within `items`. |
| `render` | `fun(item, i): Ui3dNode` | required | Builds the node of a row. `i` is the 1-based position in `items`. |

Plus the [common props](/libraries/ui3d/layout#common-props): `id`, `w`, `h`, `grow`. A list is a column of its rows, so
its natural height is that of the rows it shows.

The rows are the children of one [`ui.each`](/libraries/ui3d/show-each) over the window `items[offset + 1]` to
`items[offset + rows]`. A row keeps its node, with its displays and bindings, for as long as its key holds. A scroll by
one row therefore builds one row and removes one; the rows still shown keep their nodes.

- **Without `key`, a row is its absolute index with its item.** The row at an index keeps its node while the item there
  is the same value, or the same table, as the one it was built with. An item replaced at that index builds the row
  again. A table changed in place is still the same item, so its row is not rebuilt: replace the table, or pass `key`
  and keep changing fields in `Ref`s.
- **With `key`, a row keeps its node while its key stays**, whatever happens to the item at its place. A reorder moves
  the nodes of the keys that stay; a key that leaves the window is removed.
- **Fewer items than rows** shows fewer rows and no placeholders.
- **The offset is clamped** to `0 .. max(0, #items - rows)` whenever `scroll` or `items` changes, and the `Ref` holds
  the clamped value. Shrinking the items moves the offset back; an offset past the end shows the last window.
- **Rows outside the window do not exist.** Nothing is built or drawn for them. The window is a whole number of rows:
  nothing is clipped.
- **A repeated key is a script error**, as with `ui.each`. Keys are checked over all items, not only the window.

```lua
local chat = ref.new({})
local top  = ref.new(0)
ui.list { rows = 8, items = chat, scroll = top, key = function(m) return m.id end,
  render = function(m) return ui.text(m.line) end }
```

## ui.scrollbar

| Prop | Type | Default | Meaning |
|---|---|---|---|
| `scroll` | `Ref` | required | The `scroll` of the list it shows. |
| `total` | number, `Ref` or function | required | Number of items. |
| `rows` | whole number from 1 | required | The list's `rows`. |
| `w` | number | `0.1` | Track width in blocks. |

The track is a box in the `scrollbar` style. Over it, a column holds a spacer of `offset` parts, a thumb of `rows` parts
in the `scrollbar_thumb` style, and a spacer of `total - rows - offset` parts. The thumb takes `rows` of the `total`
parts of the track; with no more items than rows it fills the track. Its offset is the list's clamped offset.

The scrollbar stretches to the height of the row or column it is in. Put it beside the list in a `row`, or give it an
`h`. It is display only: there is no dragging.

## The hotbar wheel

While a player points at a list, the hotbar wheel scrolls it. The list is the innermost one whose rectangle the view
ray hits within the panel's `reach`, with no block in between. Every one-slot step of the held slot counts: moving to
the next slot scrolls the list down one row, moving to the previous one scrolls it up one row, and the hotbar wraps
from slot 8 to slot 0 the way the wheel does. A jump of two or more slots (the number keys) is vanilla.

A step over a list is cancelled, so the held slot does not change, also at either end of the list. Once the view leaves
the list, the wheel is vanilla again. A panel in another world or out of its `range`, and a list behind a block, do not
take the wheel. On a [per-player panel](/libraries/ui3d/panel#per-player-trees) the wheel scrolls the player's own list.

See also: [show and each](/libraries/ui3d/show-each), [Styles](/libraries/ui3d/styles), [Layout](/libraries/ui3d/layout).
