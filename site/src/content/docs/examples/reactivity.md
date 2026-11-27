---
title: Reactivity
description: Examples using core:ref for reactive state, watchers, computed values, and sidebars.
---

These examples use [`core:ref`](/libraries/ref) and [`core:format`](/libraries/format) to keep player UIs synchronized with state changes automatically.

## Reactive player sidebar

Bind a player's sidebar lines to `ref` values so updates happen only when the underlying data changes:

```lua
local ref = require "core:ref"
local format = require "core:format"

local balances = {}

local function getBalanceRef(player)
    local r = balances[player.uuid]
    if not r then
        r = ref.new(player.data.balance or 0)
        r:watch(function(new)
            player.data.balance = new
        end)
        balances[player.uuid] = r
    end
    return r
end

mc.on("player.join", function(e)
    local bal = getBalanceRef(e.player)
    e.player.sidebar = {
        title = "§6§lServer",
        lines = {
            "§7Player: §f" .. e.player.name,
            format.computed("§7Coins: §a{bal}", { bal = bal }),
        },
    }
end)

mc.on("player.quit", function(e)
    balances[e.player.uuid] = nil
end)

register {
    "earn <amount:int>",
    run = function(ctx)
        local bal = getBalanceRef(ctx.player)
        bal:inc(ctx.args.amount)
    end,
}
```

## Computed status and effects

Derive values with `ref.computed` and run side effects with `ref.effect`:

```lua
local ref = require "core:ref"

local hp = ref.new(20)
local maxHp = ref.new(20)

local percent = ref.computed(function()
    return math.floor((hp:get() / maxHp:get()) * 100)
end)

local stop = ref.effect(function()
    print("Health: " .. percent:get() .. "%")
end)

hp:set(10)  -- prints "Health: 50%"
stop()
```
