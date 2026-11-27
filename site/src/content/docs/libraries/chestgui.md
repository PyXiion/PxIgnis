---
title: chestgui
description: Create interactive chest inventory GUIs with click callbacks.
---

`core:chestgui` builds chest-based menus with per-slot click handlers.

```lua
local chestgui = require "core:chestgui"

local function openShop(player)
    local gui = chestgui.create(3, "Item Shop")

    gui:set(2, 5, mc.createItem("diamond"), function(p)
        p:sendMessage("You clicked the diamond!")
    end)

    gui:fill(mc.createItem("gray_stained_glass_pane"))
    gui:open(player)
end

register {
    "shop",
    run = function(ctx)
        openShop(ctx.player)
    end,
}
```

## Reference

### `chestgui.create(rows, title)`

Creates a GUI with `rows` rows (1–6, 9 slots per row) and `title`. Returns a GUI object.

### `gui:set(row, col, item, callback)`

Places `item` at 1-based `(row, col)` and runs `callback(player, slot, clickType, slotItem, cursorItem)` on click.

### `gui:decorate(row, col, item)`

Places a non-interactive item at 1-based `(row, col)`.

### `gui:button(slot, item, callback)`

Places `item` at 1-based raw `slot` with a click callback.

### `gui:fill(item)`

Fills all empty slots with `item`.

### `gui:clear()`

Removes all items from the GUI.

### `gui:open(player)`

Opens the GUI for `player` and returns a [`Container`](/reference/container-api).

### `gui:close(player)`

Closes the GUI for `player`.

### `gui:setTitle(title)`

Updates the GUI title. Supports `&` color codes.
