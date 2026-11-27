---
title: 2. Events and storage
description: React to server events and persist data across reloads with mc.on, mc.emit, mc.data, and player.data.
---

This guide covers listening to Minecraft events, cancelling actions, emitting custom events, and persisting data with `mc.data` and `player.data`.

## Listening to events

`mc.on(eventName, handler)` runs `handler` whenever `eventName` fires and returns a numeric listener ID:

```lua
local joinId = mc.on("player.join", function(e)
    mc.broadcast("Welcome, " .. e.player.name .. "!")
end)

-- Stop listening later:
mc.off(joinId)
```

Each event passes a table `e` with fields specific to that event. See [Events](/reference/events) for the full list.

## Cancelling events and priorities

Call `e:cancel()` on cancellable events such as `block.break`, `block.place`, `player.chat`, or `entity.hurt` to stop the action:

```lua
mc.on("block.break", function(e)
    if not e.player:hasPermission("build") then
        e.player:sendMessage("You cannot break blocks here.")
        e:cancel()
    end
end)
```

Handlers run in priority order (highest first). Once an event is cancelled, later handlers are skipped unless they pass `{ receiveCancelled = true }`:

```lua
mc.on("block.break", function(e)
    if isProtected(e.pos) then
        e:cancel()
    end
end, { priority = "high" })

mc.on("block.break", function(e)
    e.player.data.mined = (e.player.data.mined or 0) + 1
end)
```

If a handler of a cancellable event throws an error, the event is cancelled automatically so protection scripts fail closed.

## Custom events

Use a `namespace:name` string with `mc.emit` to communicate between scripts:

```lua
-- rewards.lua
mc.on("arena:boss_killed", function(e)
    e.player:sendMessage("You defeated " .. e.boss .. "!")
    e.player.data.bossKills = (e.player.data.bossKills or 0) + 1
end)
```

```lua
-- bossfight.lua
mc.emit("arena:boss_killed", { player = somePlayer, boss = "Ender Dragon" })
```

## Global storage with `mc.data`

`mc.data` is backed by `config/ignis/storage/global.json`. Values written to it survive `/ignis reload` and server restarts:

```lua
mc.on("player.join", function(e)
    mc.data.joins = (mc.data.joins or 0) + 1
    mc.broadcast("Total joins: " .. mc.data.joins)
end)
```

## Per-player storage with `player.data`

Each player has a persistent `player.data` table saved to its own JSON file on disconnect and on `/ignis reload`:

```lua
mc.on("player.join", function(e)
    local visits = (e.player.data.visits or 0) + 1
    e.player.data.visits = visits
    e.player:sendMessage("Visit #" .. visits)
end)
```

Storage accepts numbers, strings, booleans, nested tables, and `nil` (to delete a key). Functions, userdata, threads, `NaN`, cyclic tables, and non-string/non-integer keys fail on save. See [Storage](/reference/storage) for details.

## Putting it together: coins

```lua
local function giveCoins(player, amount)
    player.data.coins = (player.data.coins or 0) + amount
    player:sendMessage("You have " .. player.data.coins .. " coins.")
end

register {
    "coins",
    run = function(ctx)
        giveCoins(ctx.player, 10)
    end,
}

mc.on("player.kill", function(e)
    giveCoins(e.player, 50)
end)

mc.on("entity.death", function(e)
    if not e.player then return end
    local coins = e.player.data.coins or 0
    local lost = math.floor(coins * 0.1)
    e.player.data.coins = coins - lost
    e.player:sendMessage("You lost " .. lost .. " coins.")
end)
```

## Async in event handlers

Event handlers run as coroutines, so they can call `async.sleep()` directly:

```lua
local async = require "async"

mc.on("player.join", function(e)
    async.sleep(100)
    e.player:sendMessage("Welcome to the server!")
end)
```

Handlers run on the server thread with an execution timeout (5 seconds by default) to prevent infinite loops from freezing the server.

## Next steps

- [Events reference](/reference/events)
- [Storage reference](/reference/storage)
- [Libraries](/libraries/overview)
- [Region API](/reference/region-api)
