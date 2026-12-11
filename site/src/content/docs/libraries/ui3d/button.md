---
title: Button
description: ui.button - a clickable label with hover and press looks and sounds.
---

```lua
ui.button(content)
ui.button(template, args)
ui.button { content, onClick = fn(player, event), disabled =, ... }
ui.button { template, args = {...}, ... }
```

The label takes the same content as [`ui.text`](/libraries/ui3d/text), inline icons included.

```lua
ui.button { "Buy ({price})", args = { price = price },
            onClick = function(player) buy(player) end,
            disabled = function() return coins:get() < price end }
```

## Props

| Prop | Type | Default | Ref / function | Meaning |
|---|---|---|---|---|
| `[1]`, `text` | string, number | `""` | yes | The label. |
| `args` | table | | | Template values: plain, `Ref` or function each. |
| `size` | number | 0.2 | yes | Line height in blocks. |
| `bg` | ARGB integer | style `bg` | yes | Background colour. |
| `fg` | ARGB integer | style `fg` | yes | Label colour. |
| `disabled` | boolean | `false` | yes | A disabled button runs no callback and shows the `disabled` look. |
| `style` | string | `"button"` | yes | Style name (`"danger"` is built in). |
| `onClick` | `fun(player, event)` | | no | Called after the press sound, only when enabled. |

Plus the [common props](/libraries/ui3d/layout#common-props). The label is centred.

## Style and sounds

Looks and sounds: see [Styles](/libraries/ui3d/styles) and [hover and press](/libraries/ui3d/panel#hover-and-press).

See also: [Text](/libraries/ui3d/text), [Toggle](/libraries/ui3d/toggle), [Panel](/libraries/ui3d/panel).

See [panel input and event fields](/libraries/ui3d/panel#clicks). Existing callbacks may ignore the event.
