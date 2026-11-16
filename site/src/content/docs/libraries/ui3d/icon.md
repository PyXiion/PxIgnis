---
title: Icon
description: ui.icon - item sprites, atlas sprites, font glyphs, player heads and 3D items.
---

```lua
ui.icon "coin"                       -- a name from theme.icons
ui.icon { "coin", size = 0.3 }       -- the same name, with fields that override it
ui.icon { head = player, hat = true }
ui.item "minecraft:diamond"          -- an item sprite
ui.head(player)                      -- a player head
```

An icon is a text display with one glyph, sized by `size`. Pick the source with one of `item`, `sprite`, `glyph`,
`head`; a build without any of them is an error.

`ui.item(id)` is `ui.icon { item = id }` and `ui.head(who)` is `ui.icon { head = who }`. Both also take a props table whose first entry is the id or the player, like `ui.item { "minecraft:diamond", model = true }`.

## Props

| Prop | Type | Default | Ref / function | Meaning |
|---|---|---|---|---|
| `[1]` | string | | | A name from `theme.icons`; becomes `name`. |
| `name` | string | | yes | Entry of `theme.icons`; the other fields override it. An unknown name is an error. |
| `item` | `"ns:path"` | | yes | Sprite `ns:item/path` in the `minecraft:items` atlas. |
| `sprite` | string | | yes | Atlas sprite, e.g. `minecraft:block/stone`. |
| `atlas` | string | `"minecraft:items"` | yes | Atlas of `sprite`. |
| `glyph` | string | | yes | A font character. |
| `font` | string | default font | yes | Font of `glyph`. |
| `head` | player, name or profile table | | yes | A player head. |
| `hat` | boolean | `true` | yes | Head: second skin layer. |
| `model` | boolean | `false` | yes | Item: render a 3D item display. |
| `size` | number | 0.2 | yes | Line height in blocks. |
| `fg` | ARGB integer | style `fg` (white) | yes | Glyph colour. |
| `style` | string | `"icon"` | yes | Style name. |

Plus the [common props](/libraries/ui3d/layout#common-props). No callbacks, no sounds.

```lua
ui.icon { sprite = "minecraft:block/stone", atlas = "minecraft:blocks" }
ui.icon { glyph = "\u{E001}", font = "ns:icons" }
ui.item { "minecraft:diamond", model = true }
```

- Block items such as `minecraft:stone` have no `item/` sprite: give `sprite` and `atlas`, or `model = true`.
- A glyph is 8 px wide and 8 px tall (`display.ICON`); the layout rectangle, render size and hit rectangle use that
  box.

## Named icons

```lua
ui.panel { at = pos, theme = { icons = {
  coin = { glyph = "\u{E001}", font = "ns:icons" },
  gem  = { item = "ns:gem" },
} } } { ui.icon "coin" }
```

Icon entries accept the same fields as the widget (`item`, `sprite`, `atlas`, `glyph`, `font`, `head`, `hat`, `model`,
`size`, `fg`).

## Inline

Icons inside a [`ui.text` or `ui.button` line](/libraries/ui3d/text#inline-icons) are inline icons, with the limits given there.

## Helpers

`ui.itemSprite(id)`, `ui.resolveIcon(spec, theme)`, `ui.iconComponent(spec)` and `ui.partsWidth(parts, size)` are the
pieces the widgets use; scripts rarely need them.

See also: [Text](/libraries/ui3d/text), [Styles](/libraries/ui3d/styles).
