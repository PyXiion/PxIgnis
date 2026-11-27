---
title: 1. Your first command
description: Register commands with arguments, permissions, timers, and async operations.
---

This guide walks through registering commands, parsing arguments, scheduling delays, and making HTTP requests. Put these snippets in `config/ignis/mycommands.lua` and run `/ignis reload` after each edit.

## A minimal command

```lua
register {
    "ping",
    run = function(ctx)
        ctx.player:sendMessage("Pong!")
    end,
}
```

The `run` callback receives a `ctx` table with `ctx.player` (when run by a player) and `ctx.args`.

## Arguments

Required arguments use `<name:type>` and arrive in `ctx.args`:

```lua
register {
    "heal <target:player>",
    run = function(ctx)
        local target = ctx.args.target
        target:heal(20)
        ctx.player:sendMessage("Healed " .. target.name)
    end,
}
```

Optional arguments use `[<name:type>]` and are `nil` when omitted:

```lua
register {
    "heal [<target:player>]",
    run = function(ctx)
        local target = ctx.args.target or ctx.player
        target:heal(20)
    end,
}
```

Use `choice` to restrict input to fixed values with tab completion:

```lua
register {
    "gamemode <mode:choice=survival,creative,adventure,spectator> [<target:player>]",
    run = function(ctx)
        local target = ctx.args.target or ctx.player
        target.gamemode = ctx.args.mode
        target:sendMessage("Set gamemode to " .. ctx.args.mode)
    end,
}
```

See [Commands API](/reference/commands-api) for all argument types.

## Permissions

Set `permission` to restrict who can run a command:

```lua
register {
    "kick <target:player> [<reason:text>]",
    permission = "admin.kick",
    run = function(ctx)
        ctx.args.target:kick(ctx.args.reason or "Kicked by an operator")
    end,
}
```

## Timers

Use `mc.schedule(delay, callback)` for a one-shot timer in ticks (20 ticks = 1 second):

```lua
register {
    "delayedheal",
    run = function(ctx)
        ctx.player:sendMessage("Healing in 5 seconds...")
        mc.schedule(100, function()
            ctx.player:heal(20)
            ctx.player:sendMessage("Healed!")
        end)
    end,
}
```

Use `mc.scheduleRepeating(delay, interval, callback)` for repeating timers and `mc.cancelTask(id)` to stop them:

```lua
register {
    "countdown <seconds:int>",
    run = function(ctx)
        local remaining = ctx.args.seconds
        local id
        id = mc.scheduleRepeating(0, 20, function()
            remaining = remaining - 1
            if remaining <= 0 then
                mc.broadcast("Go!")
                mc.cancelTask(id)
            else
                mc.broadcast(remaining .. "...")
            end
        end)
    end,
}
```

## Coroutine delays

Command handlers, event handlers, and `mc.schedule` callbacks run as coroutines. You can pause them directly with `async.sleep(ticks)`:

```lua
local async = require "async"

register {
    "countdownheal",
    run = function(ctx)
        ctx.player:sendMessage("Healing in 3...")
        async.sleep(20)
        ctx.player:sendMessage("2...")
        async.sleep(20)
        ctx.player:sendMessage("1...")
        async.sleep(20)
        ctx.player:heal(20)
        ctx.player:sendMessage("Healed!")
    end,
}
```

## Async HTTP

`async.fetch(url)` sends an HTTP request without blocking the server tick:

```lua
local async = require "async"

register {
    "github <user:word>",
    run = function(ctx)
        local res = async.fetch("https://api.github.com/users/" .. ctx.args.user)
        if res.ok then
            ctx.player:sendMessage("GitHub ID: " .. tostring(res.json.id))
        else
            ctx.player:sendMessage("Request failed: " .. tostring(res.error or res.status))
        end
    end,
}
```

See [Async API](/reference/async-api) for POST options, tasks, and parallel workers.

## Sounds and particles

Create particle descriptors once at file top-level, then emit them in a world:

```lua
local burst = particle("cloud")

register {
    "poof",
    run = function(ctx)
        local p = ctx.player
        p.world:playSound("minecraft:entity.ender_dragon.flap", p.pos, 1.0, 1.2)
        p.world:emit(burst, p.pos + vec(0, 1, 0), { count = 20, spread = 0.4 })
    end,
}
```

See [World API](/reference/world-api) and [Vector API](/reference/vector-api) for more world effects.

## Next steps

- [2. Events and storage](/guide/02-events-and-storage)
- [Libraries](/libraries/overview)
- [Examples](/examples/basic-commands)
