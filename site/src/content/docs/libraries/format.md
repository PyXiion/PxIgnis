---
title: format
description: String templates with placeholders, plain or reactive.
---

`core:format` compiles string templates with `{path}` and `{expr}` placeholders. Escape literal braces as `{{` and `}}`.

```lua
local format = require "core:format"

local render = format("{p.name} has {count} apples")
print(render({ p = { name = "Alex" }, count = 3 })) -- prints "Alex has 3 apples"
```

[simple](/libraries/simple) and [ui3d text](/libraries/ui3d/text) use the same template syntax.

## Template syntax

- `{path}` reads nested fields from `args`, such as `{p.name}`. Any non-positional placeholder that is not a dotted path is evaluated as a Lua expression over `args`, such as `{n * 2}` or `{hp / max}`.
- `{}` takes the next positional argument from the array part of `args`, and `{N}` takes `args[N]` starting at `1`. Mixing `{}` and `{N}` in the same template or using `{0}` raises a compile error.
- [Refs](/libraries/ref) are read via `get()`, and functions are called repeatedly until a plain value is reached. Inside expressions, refs are unwrapped while functions remain callable.

## Reference

### `format(template)`

Compiles `template` once and returns `render(args) -> string`.

```lua
format("{{count}} = {count}")({ count = 3 }) -- returns "{count} = 3"
format("{2} tagged {1}")({ "Alex", "Steve" }) -- returns "Steve tagged Alex"
```

### `format.computed(template, args)`

Returns a read-only [`ref.computed`](/libraries/ref) string that updates whenever any tracked ref in `args` changes.

```lua
local ref = require "core:ref"
local hp = ref.new(20)

local line = format.computed("HP {hp}/{max}", { hp = hp, max = 20 })
line:watch(function(new) print(new) end)
hp:set(15) -- prints "HP 15/20"
```

### `format.broadcast(template)`

Returns `fn(args)` that renders `template` and broadcasts the result to chat.

```lua
local shout = format.broadcast("[{p.name}] {message}")

register {
    "shout <message:text>",
    run = function(ctx)
        shout({ p = ctx.player, message = ctx.args.message })
    end,
}
```
