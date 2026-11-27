---
title: Getting Started
description: Install PxIgnis and run your first Lua script.
---

PxIgnis embeds a hot-reloadable Lua 5.2 runtime into your Fabric server. It is server-side only, so players do not need to install it.

## Requirements

| Target | Java | Fabric Loader | Fabric API | Fabric Language Kotlin |
|--------|------|---------------|------------|------------------------|
| **1.21.11** | 21 | ≥0.19.2 | ≥0.141.4 | ≥1.13.11+kotlin.2.3.21 |
| **26.3** | 25 | ≥0.20.1 | ≥0.166.0 | ≥1.13.11+kotlin.2.3.21 |

## Installation

1. Drop the PxIgnis jar into your server's `mods/` folder.
2. Start the server once to generate `config/ignis/demo.lua` and `config/pxignis.json`.
3. Add or edit `.lua` files in `config/ignis/`, then run `/ignis reload` in-game or from the console.

Scripts in `config/ignis/` load in alphabetical order. See [Configuration](/reference/configuration) for mod settings.

## Your first script

Create `config/ignis/hello.lua`:

```lua
register {
    "hello",
    run = function(ctx)
        ctx.player:sendMessage("Hello, " .. ctx.player.name .. "!")
    end,
}
```

Run `/ignis reload`, then run `/hello` in chat.

## Command syntax

```lua
register {
    "cmd <name:type> [<optional:type>]",
    permission = "perm.node",
    run = function(ctx)
        -- arguments arrive in ctx.args by name
    end,
}
```

| Token | Meaning |
|-------|---------|
| `cmd sub` | Literal command path |
| `<name:type>` | Required argument |
| `[<name:type>]` | Optional trailing argument |
| `<name:choice=a,b>` | Fixed choices with tab completion |

If `permission` is omitted, everyone can run the command.

## Globals

Assigning a global variable is allowed. Reading a global that was never assigned raises `global 'x' is not defined`. Use `rawget(_G, "x")` when checking for an optional global.

## Editor setup

On startup, PxIgnis writes API type definitions to `config/ignis/.types/` and creates `config/ignis/.luarc.json` if missing. Open `config/ignis/` in VS Code with the **Lua** extension (`sumneko.lua`) or any editor running [LuaLS](https://luals.github.io/) for full autocomplete and type checking.

## Development commands

All `/ignis` commands require operator level 4 or the `px.ignis` permission.

| Command | Action |
|---------|--------|
| `/ignis reload` | Reloads all scripts; keeps old scripts if a syntax error occurs |
| `/ignis watch on` | Auto-reloads when `.lua` files in `config/ignis/` change |
| `/ignis watch off` | Stops file watching |
| `/ignis eval <lua>` | Evaluates a Lua expression (`me` is the caller); requires `px.ignis.eval` |
| `/ignis status` | Shows loaded scripts, event handlers, commands, tasks, and regions |

Pass `-Dpxignis.watch=true` to the server JVM to enable file watching on startup.

## Script errors

Runtime errors in event handlers, commands, scheduled tasks, mob AI, and async callbacks are logged to the console and sent to players with `px.ignis.prompt_errors` (operator level 4 by default). Repeated identical errors are rate-limited to once every 10 seconds.

## Next steps

- [1. Your first command](/guide/01-your-first-command)
- [2. Events and storage](/guide/02-events-and-storage)
- [Libraries](/libraries/overview)
