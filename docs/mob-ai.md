# Mob AI (design draft, rev 2)

Status: draft. Names marked **new** do not exist in code yet. Everything else is verified against HEAD. Rev 2 folds in the independent review (`MobAiDesignReview`).

## Goal

Scripts give a mob a *behaviour*: a set of prioritised layers. A layer decides when it may start (`when`) and what the mob does while it holds the mob (`run`, plain sequential Lua). The engine arbitrates between layers with vanilla `GoalSelector` rules. The API lives in the built-in module `core:mobai`, not in `mc.*`; the core adds only mob primitives.

Typical scripts do two things: find something, go to it. The rest is imperative code inside `run`.

## Layers of the system

| Layer | Where | Owns |
|---|---|---|
| Primitives | core (`MobWrap`, Kotlin) | `goTo`, `awayFrom`, `wander`, `shoot`, `invulnerable`, `alive`; existing `navigateTo`, `lookAt`, `tryAttack`, `canSee`, `distanceTo`, `target` |
| Module `core:mobai` | built-in Lua module | behaviour/layer declaration, `nearest`, squads, cooldowns, sleep |
| Engine | core (`MobAIManager`, `LuaGoal`) | one proxy goal per layer, flag arbitration, coroutine hosting, lifecycle |

## Behaviour and layers

```lua
local ai = require "core:mobai"

ai.behaviour("deer", { layers = {
  { name = "flee", priority = 1, flags = { "move" },
    when = function(self) return ai.nearest(self, ENEMIES, 12) end,
    run = function(self, threat)
      while ai.nearest(self, ENEMIES, 16) do
        self:goTo(self:awayFrom(threat, 16), { speed = 1.4 })
      end
    end },
  { name = "wander", priority = 5, flags = { "move" },
    run = function(self)
      while true do self:wander(); ai.sleep(math.random(40, 100)) end
    end },
}})

mob:setAI("deer")
```

### Layer fields

| Field | Meaning |
|---|---|
| `name` | Unique inside the behaviour. Required. |
| `priority` | Integer ≥ 1. Lower number wins; equal priority never preempts. Required. |
| `flags` | Non-empty subset of `move look jump`, or exactly `{"target"}`. `target` never mixes with other flags. Required. |
| `when(self, s)` | Start predicate. Absent: always may start. Polled on a cadence. Falsy (nil or false) means no. |
| `run(self, ctx, s)` | Coroutine body. Required. `ctx` is the first value `when` returned (nil if `when` is absent). |
| `on_interrupt(self, s, reason)` | Optional. Reasons: `"finished"`, `"preempted"`, `"error"`, `"detached"`. |
| `interruptible` | Default true. nil and omitted are the same. |

Priority 0 is reserved for the engine's `FloatGoal`. Priority ties between layers of one behaviour resolve by declaration order. A layer without `run`, a duplicate `name`, a missing flag set or a mixed `target` flag is rejected by `ai.behaviour`.

`s` is the per-mob blackboard. It belongs to the engine, one per attached mob, never persisted.

### State machine of a layer

1. Selector pass (every 2 ticks, staggered by entity id). `canUse` calls `when` if its cadence slot is due, otherwise reuses the cached verdict. The first return value, when truthy, is captured in the same pass that starts the layer and becomes `ctx`. A `when` that ends in an `and` chain returns its last operand, so put the entity last. If the value is `true`, `ctx` is `true`.
2. `start()`: create the coroutine for `run(self, ctx, s)`; the first resume happens in the same tick.
3. Each tick (the goal ticks at 20 Hz): resume the coroutine once.
4. `when` is checked only at start. A running layer keeps running until `run` returns or the selector stops it. A loop in `run` that should end when the situation ends tests the situation itself.
5. `stop()` (preempted, `run` returned, error, detach): close the coroutine, then `on_interrupt`, then the next layer's `start`.
6. `run` returns: the layer is finished (`"finished"`), and may start again on a later selector pass. A stopped layer never resumes mid-body; the next start runs `run` from the top. State that must survive a preemption (a cooldown, a counter) is written at the start of `run` or in `s`, not at the end.
7. Error in `run`: reported through `ScriptErrors`, reason `"error"`, the layer backs off 100 ticks. After 5 consecutive errors the layer is disabled for this mob until it is re-attached.

`when` and `on_interrupt` run in a non-yieldable frame. Calling `goTo`, `ai.sleep`, `ai.yield` or `async.*` there raises "attempt to yield across a C-call boundary". `async.*` in `run` raises as well: its resume path ignores mob lifetime.

Lua never runs during entity removal, chunk unload or script reload. `on_interrupt` is not called then, and `"detached"` fires only for `clearAI`/`setAI`.

### Blocking primitives

`goTo`, `wander`, `ai.sleep(n)`, `ai.yield()` are Kotlin functions whose last action is `state.yield`, resumed by the engine tick. Each consumes at least one tick even if it can answer immediately (already within `stop`, no path, `sleep(0)`). A `run` loop therefore cannot spin inside one tick.

Durations are ticks counted in level game time. Cooldowns and `ai.sleep` use the same clock. `ai.nearest` returns nil when nothing matches, so `run` checks it before use. `goTo` with a dead or unloaded target returns `"blocked"`.

### Phases are not a concept

A phase is a value in `s` that layers test in `when`. A transition is an ordinary layer:

```lua
ai.behaviour("boss", { layers = {
  { name = "phase2_enter", priority = 1, flags = { "move", "look" }, interruptible = false,
    when = function(self, s) return (s.phase or 1) == 1 and self.health < self.maxHealth * 0.6 end,
    run = function(self, _, s)
      s.phase = 2                          -- set first: a replay cannot double-trigger
      self:invulnerable(60); ai.sleep(60)
    end },
  { name = "slam", priority = 2, flags = { "move", "look" },
    when = function(self) return ai.ready(self, "slam") and ai.nearest(self, { "player" }, 4) end,
    run = function(self, t) ai.cooldown(self, "slam", 100); ... end },
  { name = "barrage", priority = 3, flags = { "look" },
    when = function(self, s) return s.phase == 2 and ai.nearest(self, { "player" }, 20) end,
    run = function(self, t) ... end },
}})
```

`s` is lost on chunk reload, so `s.phase` restarts at 1. A script that needs a phase to survive derives it from persistent data (health, a tag, a scoreboard) inside `when`.

## Squads

`ai.squad(self, key)` returns the live mobs with the same behaviour and the same `key` (usually the target).
- `sq:role(self)`: index-based role assigned on first join and kept until the mob leaves or dies. A role is not reassigned to another member while the squad is at or above its full size. A squad of one gets the first role.
- `sq:centroid()`, `sq:members()`.
- The squad index is keyed by (behaviour, key) and rebuilt lazily at most once per cadence.

## Engine rules

- One `LuaGoal` per layer in the mob's `goalSelector`, or `targetSelector` for `{"target"}` layers. It overrides `requiresUpdateEveryTick()` to return true.
- Default mode: replace. Every vanilla goal is removed. The engine adds its own `FloatGoal` at priority 0 (JUMP only) so mobs keep swimming. Option `swim = false` on the behaviour skips it. Mobs that have no `FloatGoal` in vanilla (zombie, skeleton) do not get one.
- `setAI(id)` resolves the id and validates every layer before touching the mob. A failure leaves the previous AI and tag intact. Re-applying the id the mob already has is a no-op.
- Behaviour ids are global. A second `ai.behaviour` with an existing id in the same script run raises. Prefix ids with the package name.
- Cadence: `when` is polled every 5 ticks, offset by `entity.id % 5`. Verdicts stay cached between polls. `when` runs in a watchdog slice; its errors go through `ScriptErrors` with a 100-tick backoff for that layer.
- `ai.nearest(self, filter, range)`: cached per (mob, filter contents, range) for 5 ticks. `ai.all` shares the cache.
- Reaction delay is up to about 7 ticks (2-tick selector, 5-tick `when` cache).
- Direct calls `navigateTo`, `lookAt`, `moveToward`, `mob.target =` bypass goal flags. While a behaviour is attached they act as an override outside arbitration. Layers use `goTo` and the `target` layer type.

## Lifecycle mechanics

- Attach: one entry per mob, keyed by UUID, holds behaviour id, blackboard, per-layer goals and coroutines. `pendingAttachments` is keyed by UUID and holds no `Mob` reference.
- `clearAI`, `onEntityRemove`, `onEntityUnload` (a new call from `ENTITY_UNLOAD`) drop the entry and any pending attach. `clearAI` also removes the tag; unload and removal keep it.
- Detach removes every goal from both selectors one by one with `removeGoal`, then runs `registerGoals`. `GoalSelector.removeAllGoals(predicate)` does not stop running goals on 1.21.11, so it is not used. Goals added by other mods are lost.
- `world:spawn`: applying the behaviour twice (explicit `setAI` then `ENTITY_LOAD`) is a no-op because the id matches.
- Reload: `restoreAll` closes and drops every coroutine before the Lua state is rebuilt, never resumes them, and skips the vanilla restore for tagged mobs that `scanAndReapply` re-attaches.
- Engine-held effects (`invulnerable`, `hover`, `followPath`) live in the entry, never in entity NBT or vanilla flags. `hover` cancels gravity per tick by adjusting the delta movement while the layer holds it; `NoGravity` is never written. Every stop path (`stop()`, `clearAI`, detach, remove, unload, reload) drops the effect with the entry, so a mob never keeps an effect without a live layer. A path from `followPath` exists only inside the layer and touches no world state.
- Brain-driven mobs are not supported. `setAI` throws. A tagged mob of such a type on load is logged and its tag is dropped. The set is derived per target from the classes that tick a `Brain` (Allay and Warden tick it directly; Armadillo, Axolotl, Camel, Frog, Tadpole, Goat, CopperGolem and HappyGhast override `brainProvider`/`makeBrain` on 1.21.11). Villager, piglin and hoglin sources were not in the checked set; the list is completed against both targets before implementation.

## Primitives (new)

```lua
self:goTo(target|pos, { speed = 1, stop = 2, timeout = 40, mode = "path" })  -- "arrived" | "blocked" | "timeout"; path: the mob's own PathNavigation (ground, water, air by type); direct: MoveControl toward the point, no path
self:awayFrom(entity, dist)        -- Vec
self:wander()
self:shoot(target, { proj = "arrow", power = 1.6 })   -- proj: Projectile types only; power clamped
self:invulnerable(ticks)           -- engine-held expiry in level game time; no persisted flag
self:followPath(points, { speed = 1 })               -- "arrived" | "blocked" | "timeout"; points is a list of Vec computed by the script
self:hover(pos)                                      -- blocks; holds position by per-tick gravity cancel
entity.alive
ai.nearest(self, filter, range)    -- entity | nil
ai.all(self, filter, range)
ai.sleep(ticks)   ai.yield()
ai.ready(self, key)   ai.cooldown(self, key, ticks)
ai.flankPoint(target, from, dist)
```

`speed` multiplies the movement-speed attribute. `proj` accepts arrow, spectral_arrow, fireball and other `Projectile` entity types.

## Movement

Per tick `Mob.serverAiStep` runs goals, then `navigation.tick()`, then `moveControl.tick()`, then look and jump controls (same on both targets). Consequences:

- A `setWantedPosition` made from a layer is overwritten the same tick while a navigation path is active, because `navigation.tick()` re-issues the next node. `goTo` with `mode = "direct"` calls `navigation.stop()` first, then `setWantedPosition` every tick.
- `mode = "path"` calls `navigation.moveTo`. It works unchanged for zombie, spider (`WallClimberNavigation`), bee, parrot, strider and walking blaze.
- Dolphin and guardian steer only while `!navigation.isDone()`. A bare `setWantedPosition` is ignored, so they require `mode = "path"`.
- Vex works with `mode = "direct"`. Its navigator builds ground paths, so `path` is wrong for air routes.
- Ghast moves with `mode = "direct"` but never turns to face. A layer faces with `lookAt` or `setLookAt`.
- Phantom (`moveTargetPoint` is not public), slime (`setDirection` is package-private), shulker (moves by `setPos`), bat and squid (own velocity logic) ignore both modes. They need a per-type adapter or accessor, so `goTo` throws "unsupported movement" for them until one exists. Ender dragon and wither are unchecked.
- Replace mode removes the goals that feed these mobs' own steering fields. A flyer with its own move control is not usable in replace mode until its adapter exists.

`followPath` builds `Path(List<Node>, BlockPos, boolean)` and calls `navigation.moveTo(path, speed)`. `Path`, `Node` and `Node.type` are public on both targets, so no accessor is needed. `Node.type` starts as `BLOCKED`, so `followPath` sets each node's `PathType` (walkable or open) before the call. `PathType` constants are renamed on 26.3 (`DANGER_FIRE` is `FIRE_IN_NEIGHBOR`, `DAMAGE_FIRE` is `FIRE`, and others), so scripts name path types through `Compat`, not by vanilla identifiers.

Vanilla pathfinding is synchronous on the server thread and bounded: `maxVisitedNodes = floor(followRange * 16)`, recompute gate `MAX_TIME_RECOMPUTE = 20` ticks, stuck check every 100 ticks. When a path cannot be recomputed, 1.21.11 drops it and 26.3 keeps it, so `goTo` re-checks `isDone` each tick instead of assuming the path persists.

A script-side search has no such bound. A search written in Lua yields every N nodes with `ai.yield()` and stops at a node cap per request, so it cannot freeze the tick. Reads of world state stay on the server thread.

## Removed

- `mc.registerBehaviour` and `Mob:setAI(function)`. `setAI` takes only a registered behaviour id.
- `MobAIManager.behaviours: Map<id, LuaFunction>`, `ActiveMobAI.fn`, the single `LuaGoal` and the no-op `LuaGoal.Target`.
- `demo_ai.lua` and the docs/stubs move to the new API in the same commit.

## Open questions

1. Built-in behaviours (`guard`, `pet`, `wander`): part of the module (`ai.behaviours.*`) or examples only.
2. Whether a redesign supersedes the standalone hotfix (setAI validation, pending cleanup, unload hook, Float, 20 Hz): most of those code paths are rewritten here.
