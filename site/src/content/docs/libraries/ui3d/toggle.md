---
title: Toggle
description: ui.toggle - an on/off switch that writes a Ref on click.
---

```lua
ui.toggle(value)
ui.toggle { value = ref|boolean, onChange = fn(new, player, event), disabled = }
```

```lua
local on = ref.new(false)
ui.toggle { value = on, onChange = function(new, player) print(player.name, new) end }
```

A click flips the value: a `Ref` is written with `set`; a plain value or a function only changes the displayed state
(a function's next re-run overwrites it).

## Props

| Prop | Type | Default | Ref / function | Meaning |
|---|---|---|---|---|
| `[1]`, `value` | boolean, `Ref<boolean>` | off | yes | State. Pass a `Ref` to have clicks written to it. |
| `disabled` | boolean | `false` | yes | A disabled toggle runs no callback and shows the `disabled` look. |
| `bg` | ARGB integer | style `bg` (`0xFF555555`) | yes | Track colour while off. |
| `on` | ARGB integer | style `on` (`0xFF33CC33`) | yes | Track colour while on. |
| `fg` | ARGB integer | style `fg` (white) | yes | Knob. |
| `style` | string | `"toggle"` | yes | Style name. |
| `onChange` | `fun(new: boolean, player, event)` | | no | Called after the value changes. |

Plus the [common props](/libraries/ui3d/layout#common-props). The natural size is 0.4 x 0.2 blocks. `onClick` is not
read by toggles.

## Style and sounds

A toggle has hover and disabled looks and no press look; a click plays its press sound. See [Styles](/libraries/ui3d/styles) and [hover and press](/libraries/ui3d/panel#hover-and-press).

See also: [Button](/libraries/ui3d/button), [Bar](/libraries/ui3d/bar).

See [panel input and event fields](/libraries/ui3d/panel#clicks). Existing callbacks may ignore the event.
