---
title: simple
description: Register commands with built-in formatting and broadcasting using simple.register().
---

`core:simple` wraps `register` and [format](/libraries/format) into one function.

## Loading

```lua
local simple = require "core:simple"
```

## simple.register(syntax, template, range?, overlay?)

| Param | Type | Description |
|-------|------|-------------|
| `syntax` | `string` | Command syntax string |
| `template` | `string` | Template rendered with [`core:format`](/libraries/format) |
| `range` | `number?` | If > 0, uses `world:broadcastInRange` instead of global broadcast |
| `overlay` | `bool?` | If `true`, sends to the action bar instead of chat |

Every `<name:type>` of the syntax is available to the template under its name; `p` is the player who ran the
command, so `p` cannot be an argument name.

## Examples

Broadcast a message when a player throws a fireball (global chat):

```lua
simple.register("throw <target:player>",
    "*{p.name} throws a fireball at {target.name}*")
```

Broadcast in range (50 blocks):

```lua
simple.register("yell <message:text>",
    "{p.name} yells: {message}", 50)
```

As an action bar message:

```lua
simple.register("announce <message:text>",
    "{message}", nil, true)
```

With range and overlay:

```lua
simple.register("localmsg <message:text>",
    "{message}", 50, true)
```
