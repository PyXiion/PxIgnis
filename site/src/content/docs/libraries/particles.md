---
title: particles
description: Tick-driven particle shapes, sequences, and loops.
---

`core:particles` composes tick-driven particle effects from shapes (`circle`, `sphere`, `burst`, `line`, `helix`) and combinators (`seq`, `par`, `wait`, `times`, `loop`, `with`).

```lua
local fx = require "core:particles"
local spark = particle("end_rod")

local handle = fx.play(fx.seq {
    fx.burst { particle = spark, radius = 3 },
    fx.wait(10),
    fx.times(3, fx.circle { particle = spark, radius = 2 }),
}, { at = player })
```

Build particle descriptors once with [`particle(id, data?)`](/reference/world-api#particleid-data). `fx.play` starts on the next server tick and returns a handle you can stop or wait on.

## Playing effects

### `fx.play(node, opts)`

Starts `node` and returns a handle.

| Option | Type | Description |
|---|---|---|
| `at` | `Vec \| Entity \| Player` | Required center position or entity |
| `world` | `World?` | Required when `at` is a `Vec` |
| `follow` | `boolean?` | Follow entity each tick; stops when removed |
| `viewers` | `Player \| Player[]?` | Restrict visibility to specific players |

Without `follow`, the origin and horizontal facing (`ctx.forward`) are snapshotted at `fx.play()`. When `at` is a `Vec`, `ctx.forward` defaults to `+Z`.

| Handle member | Description |
|---|---|
| `handle.done` | `true` once finished or stopped |
| `handle:stop()` | Stops the effect; returns `false` if already done |
| `handle:wait()` | Suspends the current coroutine until done |

Errors inside a step or factory stop the effect and log to the scheduler. Script reloads drop all running effects.

## Combinators

Every node consumes at least one tick.

| Constructor | Description |
|---|---|
| `fx.seq(list)` | Runs children in order |
| `fx.par(list)` | Runs children in parallel until the longest ends |
| `fx.wait(ticks)` | Waits `ticks` (>= 1) |
| `fx.times(n, node)` | Repeats `node` `n` (>= 1) times |
| `fx.loop(node)` | Repeats `node` until stopped |
| `fx.with(opts, node)` | Applies `opts.offset` (`Vec`) or `opts.viewers` to `node` |
| `fx.effect(factory)` | Custom effect from `factory() -> step(ctx)` |
| `fx.ticking(fn, ticks?)` | Calls `fn(ctx, k)` per tick (`k` starts at 0) |

## Shapes

All shapes accept `particle` (required), `duration` (ticks), and `emit` (passed to [`world:emit`](/reference/world-api#worldemitparticle-pos-opts)). Coordinates are relative to the origin.

| Constructor | Options (defaults) | Behaviour |
|---|---|---|
| `fx.circle` | `radius` (1), `points` (24), `spin` (0 rad/tick), `duration` (1) | Horizontal ring |
| `fx.sphere` | `radius` (1), `points` (48), `spin` (0), `duration` (1) | Fibonacci sphere |
| `fx.burst` | `radius` (3), `points` (60), `duration` (12) | Expanding sphere |
| `fx.line` | `to` (`Vec \| Entity`, required), `step` (0.25), `duration` (1) | Line toward `to` |
| `fx.helix` | `radius` (1), `height` (2), `strands` (2), `points` (24), `turns` (2), `spin` (0.25), `duration` (40) | Rising spiral strands |

## Custom effects

`fx.ticking(fn, ticks?)` runs `fn(ctx, k)` once per tick for `ticks` ticks (or until stopped if `ticks` is omitted). `ctx` exposes `world`, `origin`, `forward`, `right`, `viewers`, `ctx:emit(particle, pos, opts?)`, and `ctx:emitMany(particle, positions, opts?)`.

```lua
local function ring(p, radius)
    return fx.ticking(function(ctx, k)
        local a = k * 0.2
        ctx:emit(p, ctx.origin + vec(math.cos(a) * radius, 1, math.sin(a) * radius))
    end, 200)
end
```

Use `fx.effect(factory)` when a run needs per-run local state; return `true` from `step(ctx)` to finish. Neither `factory` nor `step` may yield. Prefer short-lived particles (`dust`, `electric_spark`, `crit`) for effects that follow moving entities.
