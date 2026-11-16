---
title: Text
description: ui.text - a line of text with templates, inline icons and reactive values.
---

```lua
ui.text(content)
ui.text(template, args)
ui.text { content, size =, fg =, align =, wrap =, maxLines =, ... }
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
| `align` | `"left"`, `"center"`, `"right"` | `"center"`, `"left"` with `wrap` | yes | Alignment inside the node's rectangle; with `wrap`, also of the lines inside the block. |
| `wrap` | boolean | `false` | yes | Word-wrap the text to the width the layout offers. |
| `maxLines` | whole number from 1 | none | yes | With `wrap`: cut after this many lines, the last ends with `…`. |
| `style` | string | `"text"` | yes | Style name. |

Plus the [common props](/libraries/ui3d/layout#common-props). No callbacks, no sounds.

## Inline icons

Several values, or an [icon](/libraries/ui3d/icon) among them, make one line of text with the icons in it:

```lua
ui.text { "Price: ", ui.icon "coin", ui.item "minecraft:emerald", " {price}", args = { price = price } }
```

Inline icons are fixed: no reactive props and no `model`. Text width is the sum of the vanilla font's glyph advances;
an icon counts as its glyph box. A glyph the table does not know, such as one of a custom font, counts as 6 px.

## Wrapping

`wrap = true` wraps a plain text at word boundaries, so a panel needs no manual `fit` or truncation:

```lua
ui.text { item.description, wrap = true, maxLines = 3, size = 0.15 }
```

- **Width.** The node's width is what its parent can give it: its own `w`, else the parent's inner width (the panel
  `width` or a container `w`, minus `pad`). In a `row`, the other children are measured first; wrapped texts, and
  children with `grow`, share what is left. A panel with no width wraps nothing; only `"\n"` breaks lines.
- **Breaks.** At spaces (runs of spaces collapse to one) and at `"\n"`. A word wider than a line is split at the line
  width. A line holds at least one character.
- **Size.** The node is as wide as its widest line (what a `row` parent sees as its preferred width) and `lines * size`
  tall, so `col`, `stack` and `ui.list` size around it. A list shows a fixed number of rows, so with wrapped rows its
  height follows the rows in the window.
- **`maxLines`.** The last line loses characters until `…` fits. No `…` when nothing was cut.
- **Reactive.** A new `text`, `wrap` or `maxLines` re-wraps and lays out the panel again, with no extra work per tick.
- Text with inline icons never wraps. A `§` colour does not carry over to the next line.
- `ui.wrapText(text, maxWidth, { size =, maxLines = })` is the same function: it returns the lines and the width of the
  widest one, in blocks.

Widths come from a table of glyph advances generated from the client jar by `tools/gen_ui3d_widths.py`, so wrapping
agrees with how the text display lays out the line.

See also: [Button](/libraries/ui3d/button), [Icon](/libraries/ui3d/icon), [Reactivity](/libraries/ui3d/reactivity).
