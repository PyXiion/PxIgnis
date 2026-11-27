---
title: Events
description: Examples of event listeners, cancellation, and handler priorities.
---

These examples demonstrate reacting to player chat and block events with `mc.on`.

## Join announcement

```lua
mc.on("player.join", function(e)
    mc.broadcast(e.player.displayName .. " joined the server!")
end)
```

## Chat word filter

```lua
local blockedWords = { "badword1", "badword2", "badword3" }

mc.on("player.chat", function(e)
    local lower = e.message:lower()
    for _, word in ipairs(blockedWords) do
        if lower:find(word, 1, true) then
            e.player:sendMessage("Watch your language!")
            e:cancel()
            return
        end
    end
end, { priority = "high" })
```

## Block protection

```lua
mc.on("block.break", function(e)
    if e.block == "minecraft:bedrock" then
        e.player:sendMessage("You cannot break bedrock.")
        e:cancel()
    end
end)

mc.on("block.place", function(e)
    if e.block == "minecraft:tnt" then
        e.player:sendMessage("TNT placement is disabled.")
        e:cancel()
    end
end)
```

## Audit log

Run at `lowest` priority with `receiveCancelled = true` to log both allowed and denied actions:

```lua
mc.on("block.break", function(e)
    local status = e.cancelled and "denied" or "ok"
    print(("%s broke %s at %d %d %d: %s"):format(
        e.player.name, e.block, e.pos.x, e.pos.y, e.pos.z, status
    ))
end, { priority = "lowest", receiveCancelled = true })
```
