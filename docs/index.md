# Docs

Design decisions for PxIgnis and guides for running checks with PxDev.

## Documents

- [Event model](./events.md) — event tables, cancellation, priorities, fail-closed errors and the event name rule.
- [Commands](./commands.md) — command parsing, registration, and dispatch.
- [Dialogs](./dialogs.md) — raw vanilla API versus the Lua library, click routing and validation, dialogs before joining the world, the pause-menu pack.
- [Mob AI](./mob-ai.md) — Lua behaviours and their lifecycle.
- [Plugins and script packages](./plugins.md) — plugin lifecycle/`ext:` modules/LuaConvert, script-package manifests and load order, async suspend bridge (Kotlin ↔ Lua), and plugin integrations (`ignis-voice`, `ignis-mapcanvas`).
- [Reactive bindings](./reactive-bindings.md) — refs, bindings, and their lifecycle.
- [UI3D](./ui3d.md) — widget trees, layout, rendering, and input.
- [Minecraft test environments](./pxdev.md) — manage offline single-player and multiplayer instances with PxDev.
- [Lua workbench](./pxdev-workbench.md) — run scenarios with native PxIgnis APIs, client input, and images.
