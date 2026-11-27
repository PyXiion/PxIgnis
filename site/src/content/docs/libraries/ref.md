---
title: ref
description: Reactive values with watchers, effects, computed refs, and UI bindings.
---

`core:ref` provides reactive values (`ref`), derived values (`computed`), side effects (`effect`), and automatic bindings to sidebars, holograms, boss bars, displays, and `core:ui3d`.

```lua
local ref = require "core:ref"

local hp = ref.new(20)
local disconnect = hp:watch(function(new, old)
    mc.broadcast("HP " .. old .. " -> " .. new)
end)

hp:set(18)      -- runs watcher
hp:set(18)      -- unchanged: does nothing
hp:dec()        -- subtracts 1
disconnect()
```

## Refs

### `ref.new(value)`

Creates a reactive ref holding `value`.

### `r:get()`

Returns the current value and records the read when called inside an effect or computed ref.

```lua
local hp = ref.new(20)
print("HP is " .. hp:get()) -- prints "HP is 20"
```

### `r:peek()`

Returns the current value without recording a dependency.

### `r:set(value)`

Replaces the value if it is not `rawequal` to the current one. Mutating a table in place does not trigger watchers; pass a new table to `set` or `update`.

### `r:update(fn)`

Sets the value to `fn(old)`.

### Helper methods

| Call | Description |
|---|---|
| `r:inc(n?)`, `r:dec(n?)` | Adds or subtracts `n` (default `1`) |
| `r:mul(n)`, `r:div(n)` | Multiplies or divides by `n` |
| `r:append(s)` | Appends string or number `s` |
| `r:toggle()` | Flips a boolean value |

### `ref.isRef(x)`

Returns `true` if `x` is a ref.

### `r:watch(fn)`

Calls `fn(new, old)` after each change and returns a `disconnect` function. Watchers run in registration order; errors in one watcher are reported without stopping others.

## Effects

### `ref.effect(fn)`

Runs `fn` immediately, tracks every ref read with `get()`, and re-runs `fn` when any dependency changes. Returns a `dispose` function.

```lua
local hp = ref.new(20)

local dispose = ref.effect(function()
    print("HP is " .. tostring(hp:get()))
end) -- prints "HP is 20"

hp:set(10) -- prints "HP is 10"
dispose()
```

Dependencies are re-collected on each run, so untaken branches are not tracked. Nested effects and computed refs created inside `fn` are disposed before the next run. Effects that mutate their own dependencies stop after 100 consecutive re-runs, and `/ignis reload` ends all effects.

## Computed refs

### `ref.computed(fn)`

Returns a read-only ref whose value is `fn()`, recomputed when its dependencies change.

```lua
local price, qty = ref.new(3), ref.new(2)
local total = ref.computed(function()
    return price:get() * qty:get()
end)

total:watch(function(new) print("total", new) end)
qty:set(5) -- prints "total 15"
```

Calling `set` or `update` on a computed ref raises an error. Call `r:dispose()` to stop recomputing.

## Custom reactive containers

### `ref.track(container)`

Marks `container` as a dependency of the active effect or computed ref. Any object with a `:watch(fn)` method returning a disconnect function can call `ref.track(self)` in its read method.

## Binding to game objects

Sidebar `title` and `lines`, hologram `text` and `lines`, boss bar `title`, `progress`, `color`, and `style`, display `text`, entity `customName`, and `player.actionBar` accept reactive sources:

| Assigned value | Behaviour |
|---|---|
| `string`, `number` | Static value; clears any existing binding on that slot |
| `Ref` | Updates that slot on every change |
| `function` | Wrapped in `ref.computed` and bound |
| `table` (`lines`) | Binds each element (string, `Ref`, or function) to its line |
| `Ref` or `function` returning `table` (`lines`) | Diffs per line; line count changes resend all lines |
| `nil` | Unbinds while keeping value (`customName` and `actionBar` clear) |

`setLine(n, v)` on a sidebar or hologram binds a single line. Bindings end automatically when their owner is destroyed, the player disconnects, or `/ignis reload` runs.

Hologram `text`, `lines`, `setLine`, and `watch` apply to holograms created with `world:spawnHologram`. Invalid reactive values (`progress`, `color`, `style`) log a script error and keep the previous value.
