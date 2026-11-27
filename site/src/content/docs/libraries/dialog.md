---
title: dialog
description: Server dialogs with validated inputs and click handlers.
---

`core:dialog` displays vanilla dialog screens to players, validates client responses, and dispatches button callbacks.

```lua
local dialog = require "core:dialog"

register {
    "shop",
    run = function(ctx)
        local player = ctx.player
        dialog.show(player, {
            title = "Shop",
            body = { "Pick an amount.", dialog.item(mc.createItem("minecraft:apple"), "Fresh apples") },
            inputs = {
                dialog.number("amount", "Amount", 1, 64, { step = 1, initial = 1 }),
                dialog.option("pay", "Pay with", { { "coins", "Coins" }, { "gems", "Gems" } }),
                dialog.bool("gift", "Wrap as a gift"),
            },
            buttons = {
                dialog.button("Buy", function(p, v)
                    p:sendMessage("Bought " .. v.amount .. " for " .. v.pay)
                end),
                player.isOp and dialog.command("Reset shop", "shop reset"),
                dialog.link("Rules", "https://example.com/rules"),
            },
            onClose = function(p, reason) end,
        })
    end,
}
```

Each player can have one active `core:dialog` screen at a time; showing another replaces the previous one. Dialogs never pause the game.

## Reference

### `dialog.show(player, spec)`

| Field | Description |
|---|---|
| `title` | Required title string or text component |
| `externalTitle` | Label shown in pause menu listings |
| `canEscape` | Allow closing with Escape (default `true`) |
| `columns` | Number of button columns |
| `body` | List of strings and `dialog.item(...)` |
| `inputs` | List of `dialog.text/number/option/bool(...)` |
| `buttons` | List of `dialog.button/command/link/copy(...)`; `nil`/`false` entries are skipped |
| `onClose` | `function(player, reason)` called if closed without clicking a button |

### Body items

- Plain `string` entries render as text lines.
- `dialog.item(stack, text?, opts?)` renders an item (`ItemStack` or ID string) with optional `{ tooltip, decorations, width, height }`.

### Inputs

| Constructor | Value type | Options |
|---|---|---|
| `dialog.text(key, label, opts)` | `string` | `max` (32), `initial`, `lines`, `height`, `width`, `hideLabel` |
| `dialog.number(key, label, min, max, opts)` | `number` | `step`, `initial`, `format`, `width` |
| `dialog.option(key, label, choices, opts)` | `string` (ID) | `initial`, `width`, `hideLabel` (`choices` is `{ {id, label}, ... }`) |
| `dialog.bool(key, label, opts)` | `boolean` | `initial` |

Input values are validated against `spec` before callbacks run. Mismatched payloads are dropped with a warning via [`mc.warn`](/reference/mc-api#mcwarncontext-text) and trigger `onClose(player, "invalid")`.

### Buttons

| Constructor | Behaviour |
|---|---|
| `dialog.button(label, fn, opts)` | Calls `fn(player, values)` on the server |
| `dialog.command(label, cmd, opts)` | Runs `cmd` as the player |
| `dialog.link(label, url)` | Opens `url` on the client |
| `dialog.copy(label, text)` | Copies `text` to the client clipboard |

`opts` for `button` and `command` accepts `tooltip`, `width`, and `after`:

- `"wait"` (default): closes after the handler unless it opens another dialog.
- `"close"`: closes immediately on click.
- `"keep"`: stays open for further clicks.

Button labels, tooltips, and `title` accept text component tables as well as strings. Use `dialog.sprite(sprite, atlas?)` (`atlas` defaults to `"minecraft:items"`) to embed item or block icons in labels.

### `onClose(player, reason)`

| Reason | Cause |
|---|---|
| `"escape"` | Player pressed Escape or OK on an empty dialog |
| `"replaced"` | Replaced by another `dialog.show` |
| `"leave"` | Player disconnected |
| `"reload"` | Scripts were reloaded |
| `"closed"` | `dialog.close(player)` called |
| `"invalid"` | Client sent invalid input data |

### `dialog.close(player)`

Closes the active `core:dialog` for `player`.

## Pause menu button

Set `menu.enabled` to `true` in `config/pxignis.json` and restart the server to add a `pxignis:menu` button to the pause screen and quick actions menu:

```lua
mc.on("player.custom_click", function(e)
    if e.id == "pxignis:menu" then
        openMainMenu(e.player)
    end
end)
```

For raw vanilla dialog JSON, use [`player:showDialog(spec)`](/reference/player-api#playershowdialogspec).
