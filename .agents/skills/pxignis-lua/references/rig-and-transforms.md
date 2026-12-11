# Build and animate a rig

Use one display per rigid part. The example uses vanilla block models so you can check the two joints before adding textures.

```lua
local display = require "core:display"
local world = assert(mc.world("minecraft:overworld"))
local rig = display.group(world, vec(0, 65, 0), {
    base = { kind = "block", block = "minecraft:iron_block" },
    arm = {
        kind = "block", block = "minecraft:copper_block", parent = "base",
        transform = { t = {0.5, 1, 0.5}, s = {0.2, 1, 0.2} },
    },
})
local swing = display.timeline {
    step = 2,
    tracks = { arm = {
        { t = 0, rot = {0, 0, 0} },
        { t = 20, rot = {0, 0, math.pi / 2}, ease = "inOut" },
    } },
}
display.play(rig, swing) -- the arm swings down around its base joint over 20 ticks
```

## Make the rig

List the moving parts and their parents. For a textured rig, export one [item model](resource-pack-models.md) per part and place its geometry relative to the joint it rotates around. Add each part as an `item` node with `item_model` and `mode = "none"`.

Put each joint's offset from its parent in the local `transform.t` and its rest orientation in `transform.l`. Keep skeleton scale at one if you plan to use two-bone IK. For a block display, account for the model's corner origin when placing the joint. Position the entire rig with `rig:moveTo`. A child's composed transform includes the rig, its parents, and its local transform.

## Animate the rig

For a known pose, use `rig:pose` with the full local transform of each changed joint and an interpolation duration in ticks. For a clip, use `display.timeline` with tracks named after nodes. Keyframes use tick offsets with optional `pos`, `rot`, `scale`, and `ease`. Angles in timeline rotations are radians. Use decomposed transforms for animated node locals and keep adjacent rotation keys close enough for the client's shortest-arc interpolation.

Call `display.play` once per clip and keep its handle if the clip can be interrupted. Stop the handle before starting a replacement clip on the same joints. A rotation-only track retains the joint translation and scale from playback start. Use `rig:lookAt` for an axis that follows a target or `rig:twoBone` for a direct three-joint chain reaching toward a world point.

Use `rig:toWorld` to check a joint or contact point on the server. Inspect the moving part in [PxDev](pxdev-workbench.md#drive-and-capture-the-client) to see the rendered interpolation.
