---
title: ref
description: Local reactive values with watchers, effects and computed values.
---

In 0.20.0 I decided to add reactivity [#15](https://github.com/PyXiion/PxIgnis/issues/15) to this framework, because I
really find imperative style of updating things terrible.

```lua
-- So instead of writing this:
mc.scheduleRepeating(0, 20, function()
    for p in pairs(mc.players) do
        p.sidebar.lines = {
            "Your balance is: " .. getBalance(p)
        }
    end
end)

-- Or this
local function updateSidebar(player, balance) ... end

local function updateBalance(player, new)
    -- blah blah update data
    updateSidebar(player, balance)
end

-- You can write this:
local ref = require "core:ref"
local f = require "core:format"

mc.on("player.join", function(e)
    local balanceRef = getBalanceRef(e.player)
    e.player.sidebar.lines = {
        f.computed("Your balance is: {}", balanceRef)
    }
end)

-- Somewhere:
getBalanceRef(p):set(100)
```

You don't have to keep track of the state yourself. Everything will be updated automatically. It will notify you
when it changes.

Format and most framework functions/fields support refs natively.

Another example:

```lua
local ref = require "core:ref"

local hp = ref.new(20)
local disconnect = hp:watch(function(new, old) 
    mc.broadcast("hp " .. old .. " -> " .. new) 
end)

hp:set(18)                          -- watcher runs
hp:set(18)                          -- same value: nothing runs
hp:dec()                            -- shortcut for update
disconnect()                        -- disconnect
```

## Reference

### `ref.new(v)`

Creates a new ref. Accepts any value.

### `r:get()`

Returns the value. Effects and computed refs record the read, so they can update automatically.

```lua
local hp = ref.new(20)
print("You have " .. hp:get() .. " hp")
```

### `r:peek()`

Same as `r:get()`, but doesn't record the read. Use inside effects/computed when you don't want them to depend on this
ref.

### `r:set(v)`

Replaces the value.

### `r:update(fn)`

Sets the value to `fn(old)`

```lua
r:update(function(old)
    return old + 1
end)
```

### Helpers

| Call | Description |
|--------------------------|------------------------------------------------------------------------------------------|
| `r:inc(n?)`, `r:dec(n?)` | Adds or subtracts `n` (default 1). The value must be a number. |
| `r:mul(n)`, `r:div(n)`   | Multiplies or divides by `n`. The value must be a number. |
| `r:append(s)`            | Appends a string or number to a string value. |
| `r:toggle()`             | Flips a boolean value. |

### `ref.isRef(x)`

True if `x` is a ref.

### `r:watch(fn)`

Calls `fn(new, old)` after each change. Returns a function that disconnects the watcher.

```lua
local hp = ref.new(20)

local disconnect = hp:watch(function(new, old)
    local msg
    if new == 0 then
        msg = "Bro, you died..."
    elseif new < old then
        msg = "You got damage!"
    elseif new > old then
        msg = "You got healed!"
    end
    mc.broadcast(msg)
end)

hp:inc(5) -- +5 hp. Prints "You got healed!"
hp:dec(10) -- -10 hp. Prints "You got damage!"
hp:dec(15) -- -15 hp. Prints "Bro, you died..."

hp:inc(0) -- does nothing, value didn't change

disconnect()
hp:inc(5) -- we're disconnected, nothing happens
```

- Setting a value that is `rawequal` to the current one is not a change. Setting the same table again does nothing.
- A ref can have several watchers. They run in registration order.
- Disconnecting twice is harmless. You can also disconnect from inside a notification.
- If a watcher errors, it is reported as a script error. The new value is already stored and the other watchers still run.

Changing a table in place is not detected. To trigger watchers, `set` or `update` the ref with a new table.

## Effects

`ref.effect(fn)` runs `fn` right away and records every ref that `fn` reads with `get()`. When one of those refs
changes, `fn` runs again. It returns `dispose`, which stops the effect.

```lua
local hp = ref.new(20)

ref.effect(function()
    print("HP is " .. tostring(hp:get()))
end)
-- prints "HP is 20" right away

hp:set(10) -- prints "HP is 10"


local a, b, useA = ref.new(1), ref.new(10), ref.new(true)
ref.effect(function()
    print(useA:get() and a:get() or b:get())   -- depends on `b` only while useA is false
end)
```

- Dependencies are collected on every run, so a branch that was not taken is not tracked.
- Effects and computed refs created inside an effect belong to that run. They are disposed before the next run.
- An effect that keeps changing its own dependencies is stopped after 100 re-runs.
- Script reload ends every effect and computed ref.

## Computed refs

`ref.computed(fn)` is a read-only ref whose value is `fn()`, recomputed whenever the refs it reads change.

```lua
local price, qty = ref.new(3), ref.new(2)

local total = ref.computed(function() 
  return price:get() * qty:get() 
end)

total:watch(function(new) 
  print("total", new) 
end)

qty:set(5)   -- prints "total 15"
```

- `set` and `update` raise an error.
- `r:dispose()` stops recomputing.
- Reading a computed ref inside an effect makes the effect depend on it.

## Custom reactive containers

Any object with a `:watch(fn)` method that returns a disconnect function can be tracked. Call `ref.track(self)` in
its read method.

## Binding to sidebars, holograms and more

Some properties follow a source instead of holding a fixed value: sidebar `title` and `lines`, hologram `text` and
`lines`, boss bar `title`, `progress`, `color` and `style`, display `text`, entity `customName`, and `player.actionBar`.
Each accepts the values below. Assigning a value replaces the binding of its slot.

| Assigned value                                   | Behaviour                                                                                 |
|--------------------------------------------------|-------------------------------------------------------------------------------------------|
| `string`, `number`                               | Static. Replaces any binding on that slot.                                                |
| `Ref`                                            | Bound. Each change updates only that slot.                                                |
| `function`                                       | Wrapped in `ref.computed`, then bound.                                                    |
| `table` (`lines`)                                | One binding per element, which is a string, Ref or function. Element *n* drives line *n*. |
| `Ref` or `function` yielding a `table` (`lines`) | Diffed per line. A change in the number of lines resends all of them.                     |
| `nil`                                            | Unbinds the slot and keeps its value. `customName` and `player.actionBar` clear instead.  |

`setLine(n, v)` on a sidebar or hologram binds one line and takes a string, Ref or function.

Bindings end with their owner: a sidebar on player disconnect, a player's `customName` and `actionBar` on disconnect,
an entity's `customName` when the entity is removed, and every binding on `/ignis reload`. `destroy()` on a sidebar,
hologram or boss bar, and `remove()` on a display, end its bindings too.

Sidebars and holograms have `:watch(fn(new, old))`, which returns a disconnect function. Both are valid
[`ref.track`](#custom-reactive-containers) containers: reading `title`, `lines` or `text` inside an effect makes the
effect depend on them.

Hologram `text`, `lines`, `setLine` and `watch` need a hologram made by `world:spawnHologram`. Sidebar and hologram
style props (alignment, billboard, line width and the rest) are plain values and do not bind.

A value that fails validation (`progress`, `color`, `style`) raises an error when assigned directly. When it comes
from a Ref or function, it is reported as a script error and the previous value stays.
