---
title: Bar
description: ui.bar - a progress bar bound to a 0..1 value.
---

```lua
ui.bar(value)
ui.bar { value = 0..1, bg =, fg = }
```

```lua
ui.bar { value = function() return hp:get() / 20 end, fg = 0xFFCC3333 }
```

## Props

| Prop | Type | Default | Ref / function | Meaning |
|---|---|---|---|---|
| `[1]`, `value` | number | 0 | yes | Fill, clamped to 0..1; a non-number counts as 0. |
| `bg` | ARGB integer | style `bg` (`0x80000000`) | yes | Track colour. |
| `fg` | ARGB integer | style `fg` (`0xFF33CC33`) | yes | Fill colour. |
| `style` | string | `"bar"` | yes | Style name. |

Plus the [common props](/libraries/ui3d/layout#common-props). The natural size is 1 x 0.12 blocks. A bar is not
interactive; it has no callbacks and no sounds.

See also: [Toggle](/libraries/ui3d/toggle), [Styles](/libraries/ui3d/styles).
