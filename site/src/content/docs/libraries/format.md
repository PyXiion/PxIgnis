---
title: format
description: String templates with placeholders, plain or reactive.
---

`core:format` renders templates with `{path}` and `{expr}` placeholders. `{{` and `}}` are literal braces. This page
defines the template language; [simple](/libraries/simple) and [ui3d text](/libraries/ui3d/text) use it too.

```lua
local format = require "core:format"
```

## format(template)

Compiles the template once and returns `render(args) -> string`.

```lua
local render = format("{p.name} has {count} apples")
render({ p = { name = "Alex" }, count = 3 })   -- "Alex has 3 apples"
format("{{count}} = {count}")({ count = 3 })     -- "{count} = 3"
format("{2} killed {1}")({ "Alex", "Steve" })   -- "Steve killed Alex"
```

## Template language

- `{path}`, a dotted name such as `{p.name}`, reads `args` along that path. Any other placeholder that is not positional
  is a Lua expression over `args`: `{n * 2}`, `{hp / max}`.
- `{}` takes the next positional argument (the array part of `args`), and `{N}` takes `args[N]`, counting from 1.
  A template uses one of the two forms: mixing them is an error at compile time, and `{0}` is an error. Named and
  positional arguments can share a table.
- A [ref](/libraries/ref) is read through `get()`, a function is called, and this repeats until the value is
  neither: at every segment of a path, and at the end. In an expression, refs are read and functions stay callable.
  Positional arguments are unwrapped and tracked like named ones.

## format.computed(template, args)

Returns a read-only [`ref.computed`](/libraries/ref) string. Each placeholder tracks the refs it reads, so the
string is rebuilt when one of them changes. Literal text tracks nothing.

```lua
local ref = require "core:ref"
local hp = ref.new(20)

local line = format.computed("HP {hp}/{max}", { hp = hp, max = 20 })
line:watch(function(new) print(new) end)
hp:set(15)   -- prints "HP 15/20"
```

## format.broadcast(template)

Returns `fn(args)` that renders the template and broadcasts it to chat. [`simple.register`](/libraries/simple) does
the same for a command and its arguments.

```lua
local shout = format.broadcast("[{p.name}] {message}")

register {
    "shout <message:text>",
    run = function(ctx)
        shout({ p = ctx.player, message = ctx.args.message })
    end,
}
```
