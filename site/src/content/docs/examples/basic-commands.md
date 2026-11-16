---
title: Basic Commands
description: Complete examples of common command patterns.
---

## 1. Fart Command

```lua
local heart = particle("heart")

register {
    "fart",
    run = function(ctx)
        local p = ctx.player
        local pos = p.pos
        p.world:playSound("minecraft:entity.player.burp", pos, 1.0, 1.0)
        p.world:emit(heart, vec(pos.x, pos.y + 1, pos.z), { count = 5, spread = 0.5 })
        p:sendMessage("You farted!")
    end,
}
```

## 2. RP Kill Command

```lua
register {
    "rp kill <target:player>",
    permission = "px.ignis.rp",
    run = function(ctx)
        local target = ctx.args.target
        local format = require "core:format"
        local announce = format.broadcast("*{p.name} kills {t.name}*")
        announce({p = ctx.player, t = target})
        target:damage(1000)
    end,
}
```

## 3. Gamemode Command

```lua
register {
    "gamemode <mode:choice=survival,creative,adventure,spectator> [<target:player>]",
    run = function(ctx)
        local t = ctx.args.target or ctx.player
        t.gamemode = ctx.args.mode
        t:sendMessage("Setting gamemode to " .. ctx.args.mode)
    end,
}
```

## 4. Kick Command

```lua
register {
    "kick <target:player> [<reason:text>]",
    permission = "px.ignis.kick",
    run = function(ctx)
        local msg = ctx.args.reason or "You have been kicked"
        ctx.args.target:kick(msg)
    end,
}
```
