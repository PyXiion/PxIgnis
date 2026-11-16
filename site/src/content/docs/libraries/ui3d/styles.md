---
title: Styles
description: Themes, style states, resolveStyle and sounds.
---

A style is a table of colours and animation values with overrides per interaction state. A widget uses the style named
by its `style` prop, else the one named after its kind (`text`, `button`, `bar`, `toggle`, `icon`).

| Key | Meaning |
|---|---|
| `bg`, `fg` | ARGB integers. `button`/`danger`: background and label; `bar`: track and fill; `toggle`: track while off and knob; `text`/`icon`: `fg` only; `scrollbar`/`scrollbar_thumb`: the track and the thumb (`bg`); a `box`: its rectangle, drawn only when the style has a `bg`. |
| `on` | Toggle: track colour while on. |
| `scale` | Size multiplier. |
| `z` | Lift towards the viewer, in blocks. `scrollbar_thumb` lifts its thumb in front of the track. |
| `hover`, `press`, `disabled` | Tables with `bg`, `fg`, `on`, `scale`, `z`, laid over the base style in that state. |
| `sound` | See [Sounds](#sounds). |

A style without `fg` draws in white, `0xFFFFFFFF` (the colour of the `text` style).

Scale and z lift animate on the client; colour changes from hover and press interpolate in the same step.

Built-in styles and the keys they set:

- `text`: `fg`. `icon` sets no keys. `box` sets no keys; with a style that has a `bg`, it draws a rectangle of that colour.
- `scrollbar`: `bg` (the track of a [scrollbar](/libraries/ui3d/list#uiscrollbar)); `scrollbar_thumb`: `bg`, `z` (the thumb).
- `button`, `danger`: `bg`, `fg`; `hover` (`bg`, `scale`, `z`), `press` (`bg`, `scale`), `disabled` (`bg`, `fg`); `sound` (press).
- `bar`: `bg`, `fg`.
- `toggle`: `bg`, `on`, `fg`; `hover` (`scale`, `z`), `disabled` (`bg`, `on`, `fg`); `sound` (press).

## Themes

`theme` in [`ui.panel`](/libraries/ui3d/panel) merges field by field over the built-in styles (state tables and
`sound` included) and may add new names. The `icons` key names [icons](/libraries/ui3d/icon#named-icons).

```lua
ui.panel { at = pos, theme = {
  button = { bg = 0xFF224488, hover = { bg = 0xFF3366BB, scale = 1.1 } },
  gold   = { bg = 0xFFCC9900, fg = 0xFF000000 },
} } { ui.button { "Buy", style = "gold" } }
```

`ui.theme(user?)` returns the merged theme. `ui.resolveStyle(theme, name, state?)` returns the effective style of a
widget: the base fields without the state tables, overlaid with `theme[name][state]` when `state` is `"hover"`,
`"press"` or `"disabled"`.

## Sounds

```lua
sound = { hover = id|false, press = id|false, disabled = id|false, volume = 0.6, pitch = 1 }
```

| Field | Plays |
|---|---|
| `hover` | When a player starts pointing at the widget (never on a disabled one). |
| `press` | On a click of an enabled widget. |
| `disabled` | On a click of a disabled widget. |
| `volume`, `pitch` | Defaults 1. |

`button` (pitch 1), `danger` (pitch 0.8) and `toggle` (pitch 1.2) set `press = "minecraft:ui.button.click"` at volume 0.6. `hover` and `disabled` are `false` in all three, so they are silent until a theme sets an id. A disabled widget plays only `disabled`.

`sound` is read from the base style named by the widget (`style`, else its kind) and nowhere else: a `sound` inside
`hover`, `press` or `disabled` is ignored, and a custom style does not inherit the sounds of `button`.

Sounds play to the player concerned: `hover` when a player starts pointing at the widget, `press` and `disabled` on their click.

```lua
ui.panel { at = pos, theme = {
  button = { sound = { hover = "minecraft:block.note_block.hat", volume = 0.3 } },
} } { ui.button "Go" }
```
