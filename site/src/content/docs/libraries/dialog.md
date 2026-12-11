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

## Before joining the world

Use [`player.connect`](/reference/events#event-reference) to choose a dialog during configuration. Read the login
profile and persistent data from `e.connection` before deciding what to show.

```lua
local dialog = require "core:dialog"

mc.on("player.connect", function(e)
    local conn = e.connection
    if conn.data.acceptedRules then return end

    dialog.show(conn, {
        title = "Server rules",
        body = { "Keep public builds intact. Ask before editing another player's build." },
        buttons = {
            dialog.button("I accept", function(conn)
                conn.data.acceptedRules = true -- Configuration continues after this callback.
            end),
        },
    })
end)
```

For a whitelist application, keep approvals in `mc.data` so staff can review them while applicants are offline.
Disable the vanilla whitelist and check approvals in your handler. Minecraft checks the vanilla whitelist before
configuration, so it rejects unlisted players before `player.connect` can show them a form.

See [connection dialog examples](/examples/connection-dialogs) for a complete application workflow, a join challenge,
and first-join character selection.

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

### `dialog.show(connection, spec)`

Selects a dialog during `player.connect`. The first selection in event priority order wins. The call returns `true`
if it selected the dialog and `false` if one is already selected. The server sends it after event dispatch if the event
is still uncancelled.

Include at least one `dialog.button`. Its callback receives `(connection, values)`. A closing button resumes
configuration after the callback returns. `after = "keep"` leaves the dialog open, and `dialog.show(connection, spec)`
inside a button callback opens a follow-up before configuration resumes.

The server validates replies before closing the screen. Invalid replies leave the dialog active. Configuration dialogs
support server, link, and copy buttons. `dialog.command` and `dialog.close` are for in-game dialogs.

Call `connection:kick(reason)` in a button callback to reject the answer. Escape, script reload, and handler errors
disconnect a player held at a dialog. The entire dialog flow has two minutes from the first screen. Select dialogs and
follow-ups before the callback first yields.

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
