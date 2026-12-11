# Build a custom mob and its attacks

Use a real mob as the carrier for health, collision and damage events. Attach a display rig for the visible body. This workshop example spawns a stationary practice target for 10 seconds.

```lua
local display = require "core:display"
local world = assert(mc.world("minecraft:overworld"))
local feet = vec(0.5, 65, 0.5)
local carrier = assert(world:spawn("minecraft:husk", feet))
---@cast carrier Mob
carrier.noAi = true

local rig = display.group(world, feet, {
    body = {
        kind = "block", block = "minecraft:iron_block",
        transform = { t = {-0.3, 0, -0.3}, s = {0.6, 1.8, 0.6} },
        dieWithHost = true,
    },
})
rig:attach(carrier)
carrier:addEffect("minecraft:invisibility", 220, 0, false, false)
local function cleanup()
    if rig.valid then rig:remove() end
    if not carrier.removed then carrier:remove() end
end
mc.on("uninit", cleanup)
mc.schedule(200, cleanup) -- the iron body and its carrier disappear after 200 ticks
```

## Build the actor

1. Pick a carrier with a collision size and movement behavior that fits the actor. Record its UUID and keep the carrier, rig, behavior and fight membership together. Route incoming hits through the carrier. Check the displayed silhouette against the actual hitbox.
2. Build the visible body from [resource-pack parts](resource-pack-models.md). Hide the carrier once the rig exists, and decide whether a failed visual setup should leave a visible carrier for diagnosis or abort the spawn. When the script owns attacks, turn off conflicting vanilla attacks. If you re-enable vanilla AI for navigation, check again that melee damage only comes from the intended path.
3. Start with idle and movement clips. For overlapping motion, sample a base pose, blend in the action, then apply short reactions such as a hit recoil. Submit the final joint pose once per update. This needs a pose mixer when several clips affect the same nodes. Use a single playback handle per rig until layering is needed.
4. On death or a fight reset, clear attack state and remove its effects, pending tasks and carrier. A death animation can briefly keep the visual rig after damage and targeting have stopped. Give it a deadline and remove it when the fight closes or scripts unload.

## Build one readable attack

- Give the attack a windup, an impact or release tick, and a recovery window. Store elapsed ticks on the attack and cross the impact threshold once. When the update can skip a tick, check the interval `(previous, current]` rather than equality.
- Derive the warning shape and hit test from the same origin, direction and dimensions. Lock the aim when the warning becomes fixed. At impact, evaluate current positions of eligible players in the fight, with height and obstruction checks where the attack calls for them.
- Match the animation's authored contact or release marker to the authoritative tick. For example, a marker at clip tick 16 needs playback speed `16 / 12` to reach contact at attack tick 12. Keep who took damage on the current hit. A multi-hit attack needs separate hit records so later swings can hit the same target intentionally.
- For a lob, choose the landing point at release and use it for the warning circle, trajectory and impact test. For a dash or fast moving hazard, check the path between the previous and current positions so it can hit or stop between updates.
- If several melee mobs crowd the same player, consider limiting simultaneous commitments and giving the others waiting positions. Start with one mob until the telegraph, hit and recovery work.

## Reference implementation in PxPlanefall

| Read in the Planefall checkout | What to look for |
|---|---|
| `rigs/order_hollow/build.py`, `docs/rigs.md` | Author bones, clips and markers together. Regenerate both pack assets and the Lua rig from that source. Use `pxbuild rig sheet` to inspect silhouettes and key poses early. |
| `scripts/planefall/rig.lua` | Keep locomotion running under actions, blend transitions and dispatch markers across the elapsed tick interval. Planefall's rig mixer and `onEvent` belong to that pack. |
| `scripts/planefall/order/core.lua`, `order/actor.lua`, `order/slinger.lua` under `scripts/planefall/` | Set up the carrier with the visual rig. Compare the locked melee arc with the slinger's fixed landing point. |
| `scripts/planefall/bosses/moon_knight.lua`, `mk_geom.lua` in the same directory | Fit clip markers to server impact times, check damage with testable geometry, and remove attack effects on transition. |
| `scripts/planefall/owned.lua`, `room_director.lua` in the same directory | Close all resources by fight, and give only some melee mobs permission to commit at once. |

See [rigs and keyframes](rig-and-transforms.md), [gameplay checks](gameplay-acceptance.md), and [common mistakes](common-mistakes.md).
