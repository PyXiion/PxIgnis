# Dialogs

Minecraft server dialogs are screens with text, inputs and buttons. PxIgnis exposes them in two layers.

## Raw API and Lua library

The Kotlin side stays thin and close to vanilla. `player:showDialog(spec)` takes a table in the vanilla dialog JSON shape
and decodes it with the game's own `Dialog.DIRECT_CODEC`, so every dialog type and field the game supports works, and a
bad spec fails with the codec's message. `player:closeDialog()` and the `player.custom_click` event complete it. Nothing
here knows about tokens, handlers or input checks.

The convenient layer is Lua (`core:dialog`). It can change without a Kotlin release, it reads like the rest of the
scripting API (constructors and closures), and it needs no per-version code: the vanilla dialog classes are identical on
1.21.11 and 26.3, and only the JSON shape crosses the boundary.

## Rich labels

Vanilla button labels are text components (`CommonButtonData.label`), and a component can hold an atlas sprite
(`{type: "object", atlas, sprite}`); the only item-aware element is the `minecraft:item` body, which `dialog.item`
already covers. So icons in buttons are component labels, not a new field: any table under `title`, `external_title`,
`label`, `tooltip`, `contents` or `display` of the spec goes through `Text.fromLua` (the converter item names and
`tellraw` use) and is encoded to the JSON the dialog codec reads; strings stay strings. The Lua library only relaxes its
own checks (`label` and `title` may be a table) and adds `dialog.sprite`.

Alternatives considered: an `icon = {atlas, sprite}` or `item = id` option on `dialog.button` (a second way to say the
same thing, and it would need a layout rule for icon vs text), and a new Kotlin dialog node (the codec already does it).

## Click routing

A button that must reach a script uses the `dynamic/custom` action. Its id is the only routing data we control: the
client appends the input values to the same compound as the action's `additions`, so a payload cannot carry a trusted
token. The library puts the routing into the id, `pxignis:d/<token>/<n>` (valid identifier characters):

- `<token>` is random and belongs to one `dialog.show`; a player has one active dialog. A click whose token is not the
  active one (stale dialog, double click, another script's id) is dropped.
- `<n>` is the button index, or `x` for the escape/OK action.

Custom click packets are sent by the client and can be forged at will, so the library also checks the values against the
spec before the handler runs (text length, number range and step, option ids, boolean coercion from the byte tag, no
unknown keys). A click that does not match is dropped and reported with `mc.warn`.

The packet carries no player, and vanilla's `MinecraftServer.handleCustomClickAction` receives none, so the event is
raised from a mixin on the game-phase packet listener after the packet has moved to the server thread. The same mixin
routes configuration clicks to the active connection gate.

## Why not `run_command`

The vanilla `run_command` action shows a confirmation screen to a player who lacks permission for the command,
and would make every dialog button a chat command to guard. `dialog.command(label, cmd)` is a `custom` click that the
server answers with `player:runCommand(cmd)`: the player's own command source, so their permissions, and no confirmation
screen. `mc.execute(cmd, { as = player })` is not used for this: it keeps the console's permissions.

## After actions

The vanilla `after_action` is per dialog; the library offers it per button. `close` is used only
when every button is a server button that wants it; in every other case the dialog stays open on the client (`none`) and
the server closes it with `closeDialog` after the handler, unless the handler showed another dialog.
`wait_for_response` is never used: the client's `ClientboundClearDialogPacket` handler only dismisses dialog and warning
screens, not the "Waiting for response" screen, so a click with no follow-up dialog would leave the player stuck there
(only a new dialog replaces that screen). Escape always closes on the
client; the library only learns about it from the `exit_action`.

## Reload safety

The Lua state is rebuilt on a reload and the library state with it. `uninit` closes the open dialogs and calls `onClose`
with `"reload"`, so no button of the old state stays clickable. `player.leave` clears the player's state.

## Before joining the world

`player.connect` runs during Minecraft configuration, before the world loads. Choose a dialog in the
event handler using the connecting profile and your script's state.

```lua
local dialog = require "core:dialog"

mc.data.applications = mc.data.applications or {}

mc.on("player.connect", function(e)
    local conn = e.connection
    local application = mc.data.applications[conn.uuid]

    if application and application.status == "pending" then
        e:cancel("Your application is awaiting review.")
    elseif application and application.status == "approved" then
        return -- Configuration continues without a dialog.
    else
        dialog.show(conn, {
            title = "Apply to join",
            inputs = { dialog.text("intro", "Tell us about yourself") },
            buttons = {
                dialog.button("Submit", function(conn, values)
                    mc.data.applications[conn.uuid] = {
                        name = conn.name,
                        intro = values.intro,
                        status = "pending",
                    }
                    conn:kick("Application submitted. Reconnect after approval.")
                end),
            },
        })
    end
end)
```

An admin can approve the application in `mc.data.applications` while the applicant is offline. This flow uses a
script-managed allowlist. Leave the vanilla whitelist disabled for applicants to reach the event. Both supported
Minecraft versions call `canPlayerLogin` before configuration and again when configuration finishes.

### `mc.on("player.connect", fn, opts?)`

Runs once per connection on the server thread. The event exposes `e.connection` and uses the normal event priorities
and `e:cancel(reason)`. Returning without selecting a dialog lets Minecraft continue configuration.

| Connection field | Value |
|---|---|
| `uuid`, `name` | Login profile identity |
| `locale` | Client language, such as `"en_us"` |
| `data` | The UUID's persistent player data, available for the lifetime of the gate |

Online mode authenticates the account behind the UUID. Offline mode derives the UUID from the supplied name, which
any client can claim. For a shared access password, prompt on every connection and compare the submitted value with
the server-side secret in the button handler. Kick on mismatch. A successful handler can return normally to admit
that connection.

### `dialog.show(connection, spec)`

Selects a dialog for this connection using the usual `core:dialog` spec. During event dispatch, the first successful
selection wins in event priority order. This overload returns `true` when it selects a dialog and `false` when another
handler already selected one. The server sends the selection after dispatch so cancellation takes precedence.

Button callbacks receive `(connection, values)`. A successful callback resumes configuration when the button closes
the dialog. `after = "keep"` leaves it active. The client waits for the server to validate each click before closing.
A button callback can call `dialog.show(connection, nextSpec)` to keep configuration paused on a follow-up.
Selection and follow-ups happen synchronously inside their callbacks.

Use at least one server button made with `dialog.button`. Command buttons need an in-world player. Link and copy
buttons run on the client and leave the gate active.

### `connection:kick(reason)`

Disconnects a connection held by a dialog. Use it in a button callback when the submitted answer requires rejection.

Escape, timeout, a handler error, or script reload disconnects a connection held by a dialog. A two-minute deadline
starts when the first dialog is sent and covers the whole flow. A malformed, duplicate, or stale client reply cannot
finish the task. The connection and its callbacks expire once configuration resumes or the client disconnects.

### Configuration task

Append one task synchronously at the end of `addOptionalTasks`, ahead of spawn preparation. Dispatch the event and
send the selected dialog on the server thread when the task starts. Configuration waits while a dialog is active.

Route configuration clicks by connection and active dialog token. Reuse the library's spec encoder and input checks.
Keep the gate bound to the configuration listener so a reconnect with the same UUID cannot act on an earlier screen.

When rejecting an active dialog, clear it and wait for a pong before disconnecting. The client processes the clear
before answering the ping. This restores the screen that handles disconnection. A missing pong expires after two seconds.

Verify the event and both admission paths with a real client on each target. The client should see the prompt before
spawn, stay outside the world until it answers, and return to the disconnect screen when rejected.

## Pause menu

Dialog registries and tags are synchronised when a player joins, so a script cannot add to `pause_screen_additions` or
`quick_actions` at runtime. With `menu.enabled` in `config/pxignis.json`, `MenuPack` generates a data pack under
`config/pxignis/datapacks` (from the configured title and button) and a mixin on `PackRepository` offers it next to the
server's other packs; it is enabled automatically like a built-in pack. Both tags are extended (`replace: false`). This
needs no per-version resources besides the pack format number, read from the running game. The flag defaults to off. The file is read once per server start: vanilla `/reload` reloads tags but not the dialog
registry, so a pack switched on by `/reload` would produce tag errors (missing `pxignis:menu`); the decision is fixed per
pack repository and changes apply on restart. The button sends the custom click `pxignis:menu`.
