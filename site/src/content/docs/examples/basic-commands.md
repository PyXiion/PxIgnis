---
title: Basic Commands
description: Common command patterns with permissions, choices, and formatting.
---

These examples show common command patterns using `register`, typed arguments, and `core:format`.

## Roleplay broadcast

```lua
local format = require "core:format"
local announce = format.broadcast("*{p.name} salutes {t.name}*")

register {
    "rp salute <target:player>",
    permission = "px.ignis.rp",
    run = function(ctx)
        announce({ p = ctx.player, t = ctx.args.target })
    end,
}
```

## Gamemode switcher

```lua
register {
    "gamemode <mode:choice=survival,creative,adventure,spectator> [<target:player>]",
    permission = "px.ignis.gamemode",
    run = function(ctx)
        local target = ctx.args.target or ctx.player
        target.gamemode = ctx.args.mode
        target:sendMessage("Gamemode set to " .. ctx.args.mode)
    end,
}
```

## Kick with optional reason

```lua
register {
    "kick <target:player> [<reason:text>]",
    permission = "px.ignis.kick",
    run = function(ctx)
        local msg = ctx.args.reason or "You have been kicked."
        ctx.args.target:kick(msg)
    end,
}
```
