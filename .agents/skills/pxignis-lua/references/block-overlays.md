# Add a custom visual to an existing block

Use the real block for collision, mining and world state. Place a display over its surface for the custom visual. Put a solid block at the sample coordinates before running this chunk.

```lua
local display = require "core:display"
local world = assert(mc.world("minecraft:overworld"))
local pos = vec(0, 64, 0)
local surface = vec(pos.x, pos.y + 1.001, pos.z)
display.block(world, surface, "minecraft:copper_block", {
    scale = {1, 1 / 16, 1}, brightness = false,
}) -- adds a thin copper cover while the block underneath keeps its behavior
```

For a custom shape or texture, load a [resource-pack model](resource-pack-models.md) into an item display. Place it on the surface with its authored pivot in mind. A full cube has an integer block corner and a top at `y + 1`. For slabs or stairs, use the host state and the surface you intend to decorate. Give overlapping surfaces a small offset to prevent flicker.

For an interactive overlay on a real block, handle `block.use` and identify the host by dimension and block position. Guard the hand if the action should run once per main-hand use. If the visual extends into empty space and that space must be clickable, use an interaction display with its own hitbox. Interaction displays receive input and have no physical collision.

For persistent placed overlays, store the host position and logical overlay type, and recreate displays from that data when scripts initialize. Keep the handles in memory. Remove an overlay after its host actually changes or is removed, including when a script changes the host directly. A cancellable break event alone does not establish that the block was removed.

Look up display properties and block event types in `lua-types/21-display.lua` and `lua-types/19-events.lua` in the PxIgnis checkout.
