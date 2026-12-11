# Make a 3D model with a resource pack

Build a Java item model and spawn it as an item display. This lets the same pack add many models while leaving the base item's default appearance available.

```lua
local display = require "core:display"
local world = assert(mc.world("minecraft:overworld"))
display.item(world, vec(0.5, 65, 0.5), {
    id = "minecraft:paper", item_model = "workshop:signal_lamp",
}, { mode = "none", brightness = false }) -- shows the signal lamp model at the test position
```

1. In Blockbench, use the Java Block/Item format. Build the model from textured cuboids and export the model JSON and PNG into the pack.
2. Save the texture as `assets/workshop/textures/item/signal_lamp.png` and the model as `assets/workshop/models/item/signal_lamp.json`. In the model's `textures` map, reference the PNG as `workshop:item/signal_lamp`. The faces reference the texture keys with `#`, such as `#body`.
3. Add `assets/workshop/items/signal_lamp.json` with the item definition below. The Lua `item_model` field names this definition.
4. Keep `pack.mcmeta` and `assets/` at the root of the ZIP. Use the existing project's pack build if it has one. For a single-version pack, the resource format is `[75, 0]` for 1.21.11 or `[97, 1]` for 26.3. Set the pack's `min_format` and `max_format` to the target's format.
5. Start a PxDev client with `--resource-pack` pointing to the ZIP, enter the world, and run the Lua chunk. Observe the model at the intended size and angle. If it is missing or purple and black, check pack activation, the item definition ID, and case-sensitive model and texture paths.

```json
{
  "model": {
    "type": "minecraft:model",
    "model": "workshop:item/signal_lamp"
  }
}
```

A `pack.mcmeta` for Minecraft 26.3 looks like this.

```json
{
  "pack": {
    "description": "Workshop models",
    "min_format": [97, 1],
    "max_format": [97, 1]
  }
}
```

Use `mode = "none"` for a world prop. Adjust placement with the display's offset, scale, and rotation. For animated parts, export separate item models with consistent scale and axes, then assemble them in a [rig](rig-and-transforms.md).

See [staging a pack in PxDev](pxdev-workbench.md#stage-a-resource-pack).
