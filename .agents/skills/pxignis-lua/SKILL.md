---
name: pxignis-lua
description: Build Lua gameplay, custom mobs, combat, resource-pack models, rigs, animations and world-space UI with PxIgnis. Use PxDev to run scripts and inspect the result in Minecraft.
---

# Build with PxIgnis

Find the script root and resource-pack source for the project you are editing. Look up API signatures in `lua-types/` and implementations through `agent_docs/api.md` in the PxIgnis checkout that matches the target runtime.

| Task | Instructions |
|---|---|
| Start a test world, run Lua, drive a client or collect frames | [PxDev workbench](references/pxdev-workbench.md) |
| Let a user join and give live feedback while you edit | [Playtest with a user](references/pxdev-workbench.md#playtest-with-a-user) |
| Make a textured 3D model and display it | [Resource-pack models](references/resource-pack-models.md) |
| Build a rig and animate its joints | [Rigs and keyframes](references/rig-and-transforms.md) |
| Build a custom mob or a telegraphed attack | [Custom mobs and combat](references/custom-mobs.md) |
| Stage an animated scene with several actors or cues | [Animated scenes](references/animated-scenes.md) |
| Give individual blocks custom visuals | [Display overlays on blocks](references/block-overlays.md) |
| Build world-space controls and menus | Use `core:ui3d`. Find its signatures in `lua-types/23-ui3d.lua` in the PxIgnis checkout. |
| Add gameplay, commands, or persistent state | Find the runtime entry points in `agent_docs/lua.md` in the PxIgnis checkout. |

Use a [PxDev workshop](references/pxdev-workbench.md) to try a Lua chunk, reload staged scripts, and look at it in Minecraft. Use a player-view capture for appearance or motion and a server assertion for gameplay state. See [capture and recording](references/visual-review.md) or [gameplay checks](references/gameplay-acceptance.md) when you need to verify those surfaces.

If something looks wrong, check [common mistakes](references/common-mistakes.md) for pack activation, pivots, animation timing, hit geometry and cleanup.
