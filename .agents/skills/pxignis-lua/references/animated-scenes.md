# Make an animated scene

Place the actors with display handles or rigs. Give motion its own clip and use server ticks to cue changes in lighting, text, sound, or gameplay.

```lua
local display = require "core:display"
local world = assert(mc.world("minecraft:overworld"))
local origin = vec(0, 65, 0)
local lift = display.group(world, origin, {
    platform = { kind = "block", block = "minecraft:iron_block" },
})
local lamp = display.block(world, vec(2, 67, 0), "minecraft:redstone_block")
local rise = display.timeline {
    step = 2,
    tracks = { platform = {
        { t = 0, pos = {0, 0, 0} },
        { t = 20, pos = {0, 2, 0}, ease = "inOut" },
    } },
}
display.play(lift, rise)
mc.schedule(24, function()
    lamp:set { block = "minecraft:emerald_block" } -- lamp turns green once the platform reaches the top
end)
```

1. Choose where the scene starts and where the player will stand. Describe placement relative to one scene origin so you can move the set together.
2. Build and inspect the initial pose. Give moving parts named tracks and pick the tick for each cue. Leave time for display interpolation before a cue that depends on visible arrival.
3. Start the clip and schedule the cues from the same trigger. Keep playback handles, scheduled task IDs, and display handles together if the scene can be cancelled or replayed. On cancellation, stop the clips, cancel pending cues, and remove or reset the displays.
4. Capture from the player view. Use [PxDev recording](pxdev-workbench.md#record-motion-or-sound) when the result depends on motion or timing.

A display platform is scenery. If players must ride it or collide with it, implement that gameplay with server-side world or entity state. See [keyframes](rig-and-transforms.md).
