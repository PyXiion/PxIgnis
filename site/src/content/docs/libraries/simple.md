---
title: simple
description: Register broadcast commands in one call using core:simple.
---

`core:simple` combines `register` and [`core:format`](/libraries/format) for commands that broadcast a formatted message.

```lua
local simple = require "core:simple"

simple.register("throw <target:player>", "*{p.name} throws a snowball at {target.name}*")
```

Every `<name:type>` argument in `syntax` is passed to `template` by name. `p` is reserved for the player who ran the command.

## Reference

### `simple.register(syntax, template, range?, overlay?)`

Registers a command from `syntax` that broadcasts `template` when executed.

| Parameter | Type | Description |
|---|---|---|
| `syntax` | `string` | Command signature |
| `template` | `string` | [`core:format`](/libraries/format) template |
| `range` | `number?` | Broadcast radius in blocks (`world:broadcastInRange` when > 0) |
| `overlay` | `boolean?` | Send to action bar instead of chat when `true` |

```lua
-- Broadcast within 50 blocks
simple.register("yell <message:text>", "{p.name} yells: {message}", 50)

-- Action bar broadcast
simple.register("announce <message:text>", "{message}", nil, true)
```
