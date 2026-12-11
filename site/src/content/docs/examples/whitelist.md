---
title: Whitelist
description: A persistent player whitelist implemented in Lua.
---

This example implements a server whitelist using [`mc.data`](/reference/storage), command suggestions, and the cancellable `player.login` event.

For a whitelist that lets unknown players apply from the connection screen, see
[whitelist applications](/examples/connection-dialogs#whitelist-applications).

Save this as `config/ignis/whitelist.lua`:

```lua
mc.data.whitelist = mc.data.whitelist or {}
local whitelist = mc.data.whitelist

mc.on("player.login", function(e)
    if e.player.isOp then
        return
    end

    if not whitelist[e.player.uuid] then
        e:cancel("You are not whitelisted on this server.")
    end
end, { priority = "highest" })

local px = register { "px whitelist", permission = "px.whitelist" }

px:sub {
    "add <target:player>",
    run = function(ctx)
        local target = ctx.args.target
        whitelist[target.uuid] = {
            name = target.name,
            addedAt = mc.time(),
        }
        ctx.player:sendMessage("Added " .. target.name .. " to the whitelist.")
    end,
}

local function removeEntry(ctx, uuid, name)
    if not whitelist[uuid] then
        ctx.player:sendMessage("Not found in whitelist: " .. name)
        return
    end

    whitelist[uuid] = nil
    ctx.player:sendMessage("Removed " .. name .. " from the whitelist.")
end

px:sub {
    "remove <target:word>",
    suggest = {
        target = function(ctx)
            local query = ctx.typed:lower()
            local matches = {}
            for _, entry in pairs(whitelist) do
                if entry.name:lower():sub(1, #query) == query then
                    matches[#matches + 1] = entry.name
                end
            end
            return matches
        end,
    },
    run = function(ctx)
        local target = ctx.args.target
        local query = target:lower()

        if whitelist[target] then
            removeEntry(ctx, target, target)
            return
        end

        for uuid, entry in pairs(whitelist) do
            if entry.name:lower() == query then
                removeEntry(ctx, uuid, entry.name)
                return
            end
        end

        removeEntry(ctx, target, target)
    end,
}

px:sub {
    "list",
    run = function(ctx)
        local count = 0
        for _, entry in pairs(whitelist) do
            count = count + 1
            ctx.player:sendMessage(entry.name)
        end
        ctx.player:sendMessage("Whitelist entries: " .. count)
    end,
}
```

## Usage

Commands require the `px.whitelist` permission:

```text
/px whitelist add <online player>
/px whitelist remove <player name or UUID>
/px whitelist list
```

`add` uses a `player` argument to resolve an online player's stable UUID. `remove` uses a `word` argument with `suggest` so tab completion offers whitelisted names even when those players are offline.

See [Commands API](/reference/commands-api), [Events](/reference/events), and [Storage](/reference/storage).
