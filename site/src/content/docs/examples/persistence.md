---
title: Persistence
description: Examples using mc.data and player.data for economy, cooldowns, and bans.
---

These examples use `mc.data` and `player.data` to keep state across reloads and server restarts.

## Economy

```lua
register {
    "pay <target:player> <amount:int>",
    run = function(ctx)
        local target, amount = ctx.args.target, ctx.args.amount
        if amount <= 0 then
            ctx.player:sendMessage("Amount must be positive.")
            return
        end

        local senderBal = ctx.player.data.balance or 0
        if senderBal < amount then
            ctx.player:sendMessage("Insufficient balance.")
            return
        end

        ctx.player.data.balance = senderBal - amount
        target.data.balance = (target.data.balance or 0) + amount

        ctx.player:sendMessage("Sent " .. amount .. " coins to " .. target.name)
        target:sendMessage("Received " .. amount .. " coins from " .. ctx.player.name)
    end,
}

register {
    "balance [<target:player>]",
    run = function(ctx)
        local target = ctx.args.target or ctx.player
        ctx.player:sendMessage(target.name .. " has " .. (target.data.balance or 0) .. " coins.")
    end,
}
```

## Daily cooldown

```lua
register {
    "daily",
    run = function(ctx)
        local p = ctx.player
        local now = mc.time()
        local last = p.data.lastDaily or 0
        local cooldown = 86400 -- 24 hours in seconds

        if now - last < cooldown then
            local remaining = math.ceil(cooldown - (now - last))
            p:sendMessage("Wait " .. remaining .. " more seconds.")
            return
        end

        p.data.lastDaily = now
        p.data.balance = (p.data.balance or 0) + 100
        p:sendMessage("Claimed 100 daily coins!")
    end,
}
```

## Ban list

```lua
register {
    "ban <target:player> [<reason:text>]",
    permission = "px.ignis.ban",
    run = function(ctx)
        local target = ctx.args.target
        local msg = ctx.args.reason or "Banned by an operator"

        local bans = mc.data.bans or {}
        bans[target.uuid] = {
            name = target.name,
            reason = msg,
            bannedBy = ctx.player.name,
            time = mc.time(),
        }
        mc.data.bans = bans

        target:kick("Banned: " .. msg)
    end,
}

mc.on("player.login", function(e)
    local bans = mc.data.bans or {}
    local ban = bans[e.player.uuid]
    if ban then
        e:cancel("You are banned: " .. ban.reason)
    end
end)
```
