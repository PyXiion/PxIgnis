---
title: Registering Commands
description: Brigadier commands from Lua with the register table, subcommands, argument types, permissions and suggestions.
---

Use `register` to create dynamic Brigadier commands from Lua without touching Java code.

**Warning:** `register` and `handle:sub` work only while scripts load. Calling them later (from an event, a scheduled
or async callback) is an error: `register/sub can only be called while scripts load`.

## Registering a command

`register` takes one table. The first element is the syntax string; every other field is named. There are no flags or
other forms. Messages shown to players and registration errors are in English.

```lua
register {
    "kick <target:player> [<reason:text>]",
    description = "Kick a player",
    permission = "px.ignis.mod",
    aliases    = { "boot" },
    cooldown   = 5,
    run = function(ctx)
        ctx.args.target:kick(ctx.args.reason or "Kicked by staff")
        ctx:reply("Kicked " .. ctx.args.target.name)
    end,
}
```

`register` returns a handle, used to add subcommands.

| Field         | Meaning                                                                                                    |
|---------------|------------------------------------------------------------------------------------------------------------|
| `[1]`         | Syntax string. The first token is a literal. See [Syntax](#syntax).                                        |
| `run(ctx)`    | Handler. Runs as a coroutine, so it may call `async.sleep`. Return values are ignored.                     |
| `description` | One line shown in the [generated help](#generated-help) of the parent. Optional.                           |
| `permission`  | A permission node, `false`, or omitted. See [Permissions](#permissions).                                   |
| `aliases`     | Extra root literals: `{ "boot" }` makes `/boot` work as well. Top-level commands only.                     |
| `cooldown`    | Seconds, per player and per handle. See [Cooldown](#cooldown).                                             |
| `anySource`   | `true` lets any source without a player run the command; `ctx.player` is then `nil`. Default: players only. |
| `suggest`     | `{ argName = source }`: completions for that argument. See [Suggestions](#suggestions).                    |

## Subcommands

`handle:sub { ... }` adds a subcommand with the same table shape. Its syntax string starts with its own literal:

```lua
local arena = register { "arena", permission = "arena.admin", aliases = { "a" } }

arena:sub { "pos1", description = "Set the first corner", run = function(ctx) ... end }
arena:sub { "join", description = "Join the arena", permission = false, run = joinHandler }
arena:sub { "stats [<target:player>]", description = "Show statistics", permission = false, run = function(ctx)
    local player = ctx.args.target or ctx.player
end }
```

A subcommand may have subcommands of its own: `local team = arena:sub { "team" }`, then `team:sub { ... }`. A subcommand
cannot be added under a syntax with optional arguments.

Subcommands inherit `permission`, `cooldown` and `anySource` unless they set their own. The parent's aliases apply to
them as prefixes, so `/a join` works above. A subcommand cannot have `aliases`.

### Generated help

A handle without `run` that has subcommands runs a generated help when the bare command is typed. It lists the
subcommands the sender may use, one per line, from each subcommand's syntax and `description`:

```
/arena pos1 — Set the first corner
/arena join — Join the arena
```

A handle with `run` executes it and has no generated help.

## Syntax

| Part                 | Meaning                                                                                  |
|----------------------|------------------------------------------------------------------------------------------|
| `word`               | Literal token.                                                                           |
| `<name:type>`        | Required argument.                                                                       |
| `[<name:type>]`      | Optional argument.                                                                       |
| `<name:choice=a,b>`  | Choice argument: one literal per option (see [Choice](#choice)).                         |
| `<name:int(1,10)>`   | Ranged argument. `int` and `double` take `(min,max)`.                                    |

Optional arguments can only be followed by optional arguments or literals. Omitting an optional argument also removes
all later ones. Nothing may follow a `text` argument.

Argument names match `[A-Za-z_][A-Za-z0-9_]*` and appear once in a syntax string; literals contain none of `<>[]:`.

### Choice

`<mode:choice=creative,survival>` registers one command literal per option, so parsing, error messages and tab
completion are exactly vanilla, and non-ASCII options (`choice=да,нет`) work. The handler receives the matched word in
`ctx.args.mode`. An option is a single word without `<>[]:,`: an option with a space, an empty option or a duplicate
is an error at `register`.

## Argument types

| Type         | Lua type            | Description                                                                             |
|--------------|---------------------|-----------------------------------------------------------------------------------------|
| `text`       | `string`            | Greedy: consumes the rest of the command line.                                          |
| `word`       | `string`            | A single word, no spaces.                                                               |
| `player`     | `Player`            | One online player.                                                                      |
| `players`    | list of `Player`    | Player selector, such as `@a`. A selector that matches nobody is a command error.       |
| `entity`     | `Entity`            | One entity (selector).                                                                  |
| `entities`   | list of `Entity`    | Entity selector, such as `@e[type=zombie]`.                                             |
| `int`        | `number`            | Integer.                                                                                |
| `double`     | `number`            | Double-precision float.                                                                 |
| `bool`       | `boolean`           | Boolean.                                                                                |
| `block_pos`  | `Vector`            | Block position as a [Vector](/reference/vector-api).                                    |
| `vec3`       | `Vector`            | Exact position: absolute, `~` and `^` forms relative to the source.                     |
| `block`      | `string`            | Block id, e.g. `minecraft:stone`. Block state properties are dropped.                   |
| `item`       | `Item`              | One item, count 1. See [ItemStack](/reference/itemstack-api).                           |
| `time`       | `number`            | Duration in ticks, an integer. A plain number is ticks; `t`, `s` and `d` suffixes are accepted (`2s` is 40 ticks). |
| `dimension`  | `World`             | Dimension, e.g. `minecraft:the_nether`.                                                 |
| `gamemode`   | `string`            | `survival`, `creative`, `adventure` or `spectator`.                                     |
| `uuid`       | `string`            | UUID in text form.                                                                      |
| `choice=a,b` | `string`            | One of the listed words.                                                                |

Ranges go in parentheses: `int(min,max)` and `double(min,max)`, e.g. `<level:int(1,64)>`.

## Arguments and context

`ctx.args.<name>` holds each argument by its name in the syntax string. An omitted optional argument is `nil`.

```lua
register {
    "warn <target:player> <reason:text>",
    run = function(ctx)
        ctx.args.target:sendMessage("Warning: " .. ctx.args.reason)
    end,
}
```

| Property     | Type     | Description                                                          |
|--------------|----------|----------------------------------------------------------------------|
| `ctx.player` | `Player` | Player who called the command. `nil` only with `anySource = true`.  |
| `ctx.args`   | `table`  | Argument values by name.                                             |

### Replies and failures

- `ctx:reply(text)` sends a message to the command source, so it works for every kind of source.
- `ctx:fail(text)` is a deliberate failure for the user. It stops the handler and shows `text` in red. The command
  returns Brigadier result 0, so `/execute if` sees it fail, and the cooldown is refunded. It is not a script error:
  nothing goes to `ScriptErrors`, and no "script error" text is shown. A `pcall` in the handler can catch it.

When the sender was a player who has left, replies and failures are dropped.

```lua
run = function(ctx)
    local arena = arenas[ctx.args.name]
    if not arena then ctx:fail("No arena called " .. ctx.args.name) end
end
```

After an `async` yield the command has already returned, so `ctx:fail` sends the red message straight to the command
source, without a result code. Other Lua errors send generic failure text to the source and are logged through
`ScriptErrors`, both before and after a yield.

## Permissions

`permission` is a permission node string, `false`, or omitted:

- **A string** is a node. Without a permissions mod, operators (op level 4) have every node;
  `player:hasPermission(node)` follows the same rule.
- **Omitted** (`nil`) is inherited from the parent. A top-level command without one is open to everyone.
- **`false`** is open to everyone, overriding the parent's permission.

Each handle checks its own resolved permission (its own value, else the parent's) when it runs. A subcommand's
permission replaces its parent's for that subcommand only; it neither widens nor narrows the parent's own `run` and
never leaks to it. A command word is visible and completed for a sender who may run any command beneath it.

| Case | Result |
|---|---|
| Sub `permission = false` under a restricted parent | The sub is open; the parent's own `run` stays restricted. |
| Sub with its own string under an open parent | The sub needs that node; the parent's `run` stays open. |
| Two variants of one handle sharing a prefix (`kick <a>` and `kick <a> <b>`) | Same handle, same permission. |
| Two registrations sharing a node | Each executor checks its own handle's permission. |

```lua
local arena = register { "arena", permission = "arena.admin", run = adminPanel }
arena:sub { "join", permission = false, run = joinHandler }   -- everyone; /arena itself stays admin-only
```

## Cooldown

`cooldown` is in seconds, per player and per handle (the `register` or `sub` table), including its aliases and
optional-argument variants: `/arena join` and `/arena pos1` do not share one. A subcommand overrides the inherited
value; values are never added.

- Charged when the handler starts, after the arguments parsed and the permission passed. A failed argument or
  selector, a refusal for a non-player source and a call blocked by the cooldown cost nothing.
- Refunded when the handler ends with `ctx:fail`; kept after success and after an unexpected Lua error.
- An async handler is charged at the start, not at completion. Sources without a player are not limited.
- A blocked call replies with the remaining time and does not restart the timer. Reload clears all cooldowns.

## Sources without a player

By default only players can run a command; any other source gets `This command can only be run by a player.` and
result 0. `anySource = true` lets every source without a player run it (console, command block, function, rcon,
`/execute as` a non-player). `ctx.player` is then `nil`, so use `ctx:reply` for the output.

## Suggestions

```lua
register { "kit <name:word>", suggest = { name = { "knight", "archer" } }, run = ... }   -- static list

local kits = ref.new({ "knight", "archer" })
register { "kit <name:word>", suggest = { name = kits }, run = ... }                    -- Ref, read with :peek()

register { "warp <name:word>", suggest = { name = function(ctx) return db.searchWarps(ctx.typed, 20) end }, run = ... }
```

A source is a list of strings, a `Ref` yielding a list (see [ref](/libraries/ref)), or a function. It is checked in this
order: `Ref` (read with `:peek()`), function, plain table. Sources are evaluated when the player is completing, never at
registration.

A function runs synchronously on every completion request, within the script watchdog (5 s), and must not yield:
`async.sleep` and `async.fetch` give no suggestions and an error. Any error gives no suggestions and is logged. It is
called on every keystroke, so it must be fast: query a prepared or cached index, not a slow source.

The function's `ctx` has `ctx.player` (when the sender is a player), `ctx.args` for the arguments before the suggested
one, and `ctx.typed`, the text typed so far for this argument (`""` when nothing is typed). It has no `reply` or `fail`:
calling either is an error. The server does not filter a function's result by `ctx.typed`: the function decides what
matches (prefix, substring, search). Lists and Refs are filtered by case-insensitive prefix.

- Entries are converted with `tostring`; a `nil` or empty result suggests nothing.
- For `word`, `player` and `entity` arguments, entries containing spaces are dropped.
- A source on a `player` or `entity` argument replaces the vanilla suggestions.
- At most 100 entries are sent to the client, after the checks above.

## Registration errors

Registration errors are raised at load, and the failing `register` or `sub` call registers nothing. The exception is a
handle without `run` and without subcommands: it is detected when scripts finish loading (subcommands are only known
then), reported with the other load errors, and not registered.

- **Syntax:** an unknown type or field; a bad argument name or literal; a duplicate argument name in one syntax; a
  syntax that does not start with a literal; anything after a `text` argument; a required argument after an optional
  one; a malformed range, bounds that are not numbers of the type, or a minimum above the maximum (ranges exist only for
  `int` and `double`); a syntax that expands to more than 128 variants.
- **Values:** a `run` that is not a function; a `permission` that is neither `false` nor a non-blank string; a
  `cooldown` that is not a finite number of seconds, or is negative; a `description` with a line break; a `suggest` key
  that is not an argument of the syntax; a `suggest` source that is not a list, a Ref or a function; a `suggest` source
  on a `choice` argument.
- **Subcommands and aliases:** a subcommand under a syntax with optional arguments; `aliases` on a subcommand; an alias
  that is not a single word, repeats another alias or equals the root; an alias already used by another command; a
  reserved root or alias (see [Reserved commands](#reserved-commands)).
- **Conflicts at one position**, across registrations too: a literal and an argument with the same name; a second
  argument with another name or type; two registrations that set `suggest` on one shared argument; the same full
  command path registered twice.

## Reserved commands

These cannot be used as a root or an alias. Any other root or alias that names a vanilla command replaces it until the
next reload. The list is `RESERVED_COMMANDS` in
[`LuaCommandManager.kt`](https://github.com/PyXiion/PxIgnis/blob/main/src/main/java/ru/pyxiion/ignis/commands/LuaCommandManager.kt):

`ignis`, `stop`, `reload`, `op`, `deop`, `ban`, `ban-ip`, `pardon`, `pardon-ip`, `save-all`, `save-on`, `save-off`,
`whitelist`

## Examples

```lua
-- No arguments, open to everyone
register {
    "healme",
    run = function(ctx)
        ctx.player:heal(20)
        ctx.player:sendMessage("Healed!")
    end,
}

-- Player argument with permission
register {
    "fly <target:player>",
    permission = "myplugin.fly",
    run = function(ctx)
        ctx.args.target:setFlySpeed(0.1)
    end,
}

-- Optional argument
register {
    "balance [<target:player>]",
    run = function(ctx)
        local t = ctx.args.target or ctx.player
        t:sendMessage("Balance: " .. (t.data.balance or 0))
    end,
}

-- Choice argument
register {
    "time set <phase:choice=day,night,noon,midnight>",
    run = function(ctx)
        local times = { day = 1000, night = 13000, noon = 6000, midnight = 18000 }
        ctx.player.world.time = times[ctx.args.phase]
    end,
}
```
