---
title: Events
description: Server-side event handling with mc.on() — event tables, cancellation, priorities and the full event reference.
---

Subscribe with `mc.on(eventName, handler, opts?)`. The handler gets one argument, the **event table** `e`:

```lua
mc.on("player.join", function(e)
    mc.broadcast(e.player.name .. " joined the server!")
end)
```

`mc.on` returns a handler ID; pass it to `mc.off(id)` to unsubscribe.

## The event table

Every event table has:

| Field           | Description                                                                 |
|-----------------|-----------------------------------------------------------------------------|
| `e.name`        | The event name, e.g. `"block.break"`                                        |
| `e.cancellable` | Whether the event can be cancelled                                          |
| `e.cancelled`   | `true` once a handler cancelled it                                          |
| `e:cancel(reason?)` | Cancels the event. For `player.connect` and `player.login` the reason is the kick message |

plus the fields of the event, listed [below](#event-reference).

## Cancelling

```lua
mc.on("block.break", function(e)
    if not e.player:hasPermission("build") then
        e.player:sendMessage("You cannot break blocks here!")
        e:cancel()
    end
end)
```

Once an event is cancelled, **the handlers after it are not called**, so a reward script does not pay for a block
that a protection script refused. A handler that needs to see cancelled events too (logging, statistics) asks for
them with `receiveCancelled`:

```lua
mc.on("block.break", function(e)
    log(e.player.name, e.block, e.cancelled and "denied" or "ok")
end, { receiveCancelled = true, priority = "lowest" })
```

Such a handler may also un-cancel the event with `e.cancelled = false`.

`e:cancel()` on an event that is not cancellable is an error.

### Errors cancel

If a handler of a cancellable event throws an error, **the event is cancelled** and the error is reported. A broken
whitelist or protection script then blocks the action instead of silently letting everyone through. Errors in
handlers of other events are reported and the remaining handlers still run.

## Options

`mc.on(event, handler, opts)` and `region:on(event, handler, opts)` accept:

| Option             | Default | Description                                                                                      |
|--------------------|---------|--------------------------------------------------------------------------------------------------|
| `priority`         | `0`     | Higher runs first; equal priorities run in registration order. A number, or one of the aliases below |
| `receiveCancelled` | `false` | Also call this handler when the event is already cancelled                                       |
| `throttle`         | `0`     | Call this handler at most once per this many ticks                                               |

Priority aliases: `"highest"` = 200, `"high"` = 100, `"normal"` = 0, `"low"` = -100, `"lowest"` = -200. Any number
works, e.g. `{ priority = 150 }` runs between `"high"` and `"highest"`.

Typical layout: checks that may cancel use `"high"`, ordinary handlers keep the default, observers use `"lowest"` with
`receiveCancelled = true`.

Unknown option names are an error, so a typo like `{ receiveCanceled = true }` does not go unnoticed.

## Event reference

✅ = cancellable.

| Event                    | Fields                                                                                        |   |
|--------------------------|-----------------------------------------------------------------------------------------------|:-:|
| `init`                   | —                                                                                             |   |
| `uninit`                 | —                                                                                             |   |
| `server_start`           | —                                                                                             |   |
| `server_stop`            | —                                                                                             |   |
| `tick`                   | —                                                                                             |   |
| `player.connect`         | `connection`                                                                                  | ✅ |
| `player.login`           | `player`                                                                                      | ✅ |
| `player.join`            | `player`                                                                                      |   |
| `player.leave`           | `player`                                                                                      |   |
| `player.respawn`         | `player`, `alive`                                                                             |   |
| `player.chat`            | `player`, `message`                                                                           | ✅ |
| `player.move`            | `player`, `from`, `to`                                                                        |   |
| `player.use_item`        | `player`, `hand`, `item`, `itemId`                                                            | ✅ |
| `player.attack`          | `player`, `target`                                                                            | ✅ |
| `player.interact`        | `player`, `target`, `hand`                                                                    | ✅ |
| `player.kill`            | `player`, `target`, `source`                                                                  |   |
| `player.consume`         | `player`, `item`                                                                              | ✅ |
| `player.pickup`          | `player`, `item`, `count`                                                                     | ✅ |
| `player.drop`            | `player`, `item`, `count`                                                                     | ✅ |
| `player.swap_hands`      | `player`, `main`, `off`                                                                       | ✅ |
| `player.held_slot`       | `player`, `from`, `to`                                                                        | ✅ |
| `player.container_click` | `player`, `slot`, `clickType`, `slotItem`, `cursorItem`, `inPlayer`, `swapItem`, `playerMenu` | ✅ |
| `player.custom_click`    | `player`, `id`, `payload`                                                                     |   |
| `block.break`            | `player`, `pos`, `block`                                                                      | ✅ |
| `block.use`              | `player`, `pos`, `block`, `hand`, `item`, `itemId` | ✅ |
| `block.place`            | `player`, `pos`, `block`                                                                      | ✅ |
| `entity.spawn`           | `entity`                                                                                      |   |
| `entity.despawn`         | `entity`                                                                                      |   |
| `entity.hurt`            | `entity`, `player?`, `source`, `amount`, `attacker`                                           | ✅ |
| `entity.damaged`         | `entity`, `player?`, `source`, `amount`, `attacker`, `blocked`                                |   |
| `entity.death`           | `entity`, `player?`, `source`, `amount`, `attacker`                                           | ✅ |
| `entity.drops`           | `entity`, `player?`, `source`, `attacker`, `xp`, `drops`                                      | ✅ |

### Fields

- **player** — a [Player](/reference/player-api). On `entity.*` events, `e.player` is set (to the same object as
  `e.entity`) only when the entity is a player: `if e.player then ... end`.
- **connection** — the pending connection, with `uuid`, `name`, `locale`, and persistent player `data`. In online
  mode the UUID identifies the authenticated account. In offline mode it derives from the supplied name.
- **entity**, **target**, **attacker** — [entities](/reference/entity-api); `attacker` is `nil` for damage without an
  attacker (fall, fire, ...).
- **source** — the damage type: the last segment of its registry ID, e.g. `"player_attack"`, `"fall"`, `"in_fire"`.
- **amount** — damage in half-hearts. On `entity.hurt` it is the incoming damage, on `entity.damaged` the damage
  actually taken.
- **blocked** — whether a shield blocked the damage.
- **pos**, **from**, **to** — [vectors](/reference/vector-api).
- **block** — block ID, e.g. `"minecraft:stone"`.
- **item** — an [ItemStack](/reference/itemstack-api) (`nil` on `player.use_item` with an empty hand); **itemId** is
  its ID string.
- **main**, **off** — on `player.swap_hands`, the [ItemStacks](/reference/itemstack-api) of the main and offhand before the
  swap: copies, `nil` for an empty hand.
- **from**, **to** — on `player.held_slot`, the selected hotbar slot before and after the change, 0-8.
- **hand** — `"main"` or `"off"`.
- **id**, **payload** — on `player.custom_click`: the id of the clicked dialog button's `custom` action and the values of
  the dialog's inputs as a table (`nil` without inputs; a boolean input arrives as `0`/`1`). It comes from the client and
  can be forged, so validate it. Only dialogs shown in the game phase are reported; [`core:dialog`](/libraries/dialog)
  does the routing and validation for its own dialogs.
- **alive** — on `player.respawn`, `true` when returning from the End, `false` after death.

### Notes

- `player.connect` runs once in configuration, after Minecraft's initial admission checks and before the world loads.
  Cancel to disconnect, or select a [pre-join dialog](/libraries/dialog#before-joining-the-world) in the handler.
- `player.login` runs when the play connection initializes. Cancel it to refuse the connection with a kick message.
  Use `player.join` for messages and sidebars after the player enters the world.
- `block.use` fires on a server-side right click against a vanilla block, before the block or held item acts. Cancellation consumes neither the held item nor block state. It does not cover synthetic virtual-display interactions.
- `block.place` fires once per placement and only when the held item is a block item: `pos` is where the block goes
  (not the block that was clicked) and `block` is the block that is placed. The event runs before placement.
  Cancelling prevents the placement.
- `player.pickup` fires once per pickup attempt, after the pickup delay has passed.
- `player.consume` is for players only. Cancelling stops the use and resends the player's inventory.
- `player.swap_hands` fires when the swap-offhand key (F by default) is pressed in the world. Spectators never fire it.
  Cancelling keeps both hands as they are. In an open container screen F swaps a slot instead; see `player.container_click`.
- `player.held_slot` fires when the selected hotbar slot changes: the number keys and the mouse wheel. A step of one
  slot is a wheel step; `core:ui3d` lists scroll by it. Cancelling keeps the slot and resends it to the client.
  Choosing the slot already held is not a change and fires nothing.
- `player.container_click` fires for every click in every open menu, the player's own inventory included, before
  vanilla applies it. Cancelling keeps the stacks where they are and resends the menu. A menu made with `inv:open`
  calls its `onClick` callback only if the event was not cancelled. `slot` is 1-based, `nil` outside the window;
  `clickType` is as in `container:onClick`; `inPlayer` is true for the player's own slots (main, hotbar, armor,
  offhand) and false for chests, crafting grids, the ender chest and trade slots; `swapItem` is the player's item that
  a `swap` (number keys, F) exchanges with the clicked slot; `playerMenu` is true for the player's inventory screen.
- `block.break`, `block.place` and `player.use_item` report namespaced ids (`minecraft:stone`).
- `entity.hurt` runs before the damage is applied (cancel to prevent it); `entity.damaged` after. `e.amount` of
  `entity.hurt` is writable: the value after all handlers have run is the damage that is applied, and an amount of 0
  or less behaves as a cancel.
- `entity.death` fires on fatal damage, before a totem of undying gets a chance to save the entity. Cancelling it
  keeps the entity alive.
- `entity.drops` fires once per death that reaches vanilla's loot step. `e.drops` is a Lua list of the
  [Items](/reference/itemstack-api) vanilla would drop: loot table items plus a mob's equipment. Edit it freely:
  `table.remove(e.drops, i)`, `e.drops[i] = mc.createItem(...)`, `table.insert(e.drops, item)`, `e.drops = {}`. Whatever
  is in the list after all handlers ran is spawned, at the entity, in list order (entries are copied, so a stack you
  keep in your own variable is not shared). Entries that are not Items are skipped with a script error; `e.drops = nil`
  is an empty list. Cancelling drops nothing at all: no items, no equipment, no XP orbs. `e.xp` starts at the XP vanilla
  would drop and is writable (0 keeps the items but drops no XP; it cannot create XP where vanilla drops none, such as
  a mob that was not killed by a player). Unlike the `mob_drops` gamerule it is per entity, so a script can limit it to
  its own mobs or dimension. A handler error cancels, so nothing drops.
  A player's inventory is not in `e.drops` (it is dropped by vanilla one stack at a time, after the event, and follows
  `keepInventory`); a cancel still stops it. `e.drops` holds live items: changing a listed item (`item.count`,
  `setData`) changes what drops.

## Custom events: `mc.emit(event, ...)`

Scripts can fire their own events. A custom event name is namespaced, `prefix:name` (for example
`arena:boss_killed`), with at least one character on each side of the first `:`. `mc.emit` raises an error for any
other name, built-in names included.
Handlers of custom events get the emitted arguments as they are and cancel by returning `false`; `mc.emit` returns
`false` if a handler did.

```lua
-- one script
mc.on("arena:boss_killed", function(player, bossName)
    mc.broadcast(player.name .. " defeated " .. bossName .. "!")
end)

-- another script
if mc.emit("arena:boss_killed", player, "Ender Dragon") then
    giveReward(player)
end
```

All handlers run before `emit` returns. Priorities, `receiveCancelled` and `throttle` work as for built-in events.
`mc.emit` reaches `mc.on` handlers only. To scope a custom event to one region, use
[`region:emit`](/reference/region-api#regionemitevent) and `region:on` on that region.

## Async handlers

Handlers run as coroutines, so `async.sleep` / `async.fetch` (`require "async"`) work directly. The event does not
wait for them: decide whether to cancel **before the first async call**. Calling `e:cancel()` after it is an error.

## Unknown names

`mc.on` and `region:on` accept the built-in events of their table and namespaced custom names. Any other name
raises an error at the call, so the script stops there instead of registering a handler that never runs. A name
close to a built-in one gets a hint:
`unknown event 'player.jion'. Did you mean 'player.join'?`

Otherwise the error reads
`unknown event 'boss_killed'. Custom events must be namespaced, e.g. 'mymod:boss_killed'`.

## Time limit

A handler (or any other Lua call on the server thread) that runs longer than 5 seconds is stopped with the error
`script exceeded the 5000ms time limit`. `pcall` cannot catch and continue past it. Server owners can change the
limit with the JVM flag `-Dpxignis.scriptTimeoutMs=<ms>` (`0` disables it).
