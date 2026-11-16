---
title: Text
description: ui.text - a line of text with templates, inline icons and reactive values.
---

```lua
ui.text(content)
ui.text(template, args)
ui.text { content, size =, fg =, align =, ... }
ui.text { template, args = {...}, ... }
```

`content` is a string, a number, a `Ref` or a function. Positional strings, including those beside icons, are [`core:format`](/libraries/format) templates over `args`: see [Templates](/libraries/ui3d/reactivity#templates).

## Props

| Prop | Type | Default | Ref / function | Meaning |
|---|---|---|---|---|
| `[1]`, `text` | string, number | `""` | yes | The content; a positional string is a template. |
| `args` | table | | | Template values: plain, `Ref` or function each. |
| `size` | number | 0.2 | yes | Line height in blocks. |
| `fg` | ARGB integer | style `fg` (white) | yes | Colour. |
| `align` | `"left"`, `"center"`, `"right"` | `"center"` | yes | Alignment inside the node's rectangle. |
| `style` | string | `"text"` | yes | Style name. |

Plus the [common props](/libraries/ui3d/layout#common-props). No callbacks, no sounds.

## Inline icons

Several values, or an [icon](/libraries/ui3d/icon) among them, make one line of text with the icons in it:

```lua
ui.text { "Price: ", ui.icon "coin", ui.item "minecraft:emerald", " {price}", args = { price = price } }
```

Inline icons are fixed: no reactive props and no `model`. Widths of lines that
mix text and icons are estimates.

See also: [Button](/libraries/ui3d/button), [Icon](/libraries/ui3d/icon), [Reactivity](/libraries/ui3d/reactivity).
