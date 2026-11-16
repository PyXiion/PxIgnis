---
title: Reactivity
description: Plain, Ref and function props, templates and what rebuilds.
---

Every string-keyed prop of a node accepts a plain value, a `Ref` or a function. The exceptions are `id`, callbacks (`onClick`, `onChange`) and inline icon descriptors.

| Value | Behaviour |
|---|---|
| plain | Used as is. `widget:set { prop = value }` replaces it. |
| `Ref` | The prop updates when the ref changes. |
| function | A computed value: refs read inside it with `get()` are tracked and it re-runs when one changes. |

```lua
ui.button { "Buy", disabled = function() return coins:get() < price end, bg = colour }
```

## Templates

[`ui.text`](/libraries/ui3d/text) and [`ui.button`](/libraries/ui3d/button) take a [`core:format`](/libraries/format)
template and an `args` table. Each placeholder follows the Refs and functions it reads:

```lua
ui.text("HP: {hp}/{max}", { hp = hp, max = 20 })
ui.button { "Ready: {ready}", args = { ready = ready }, onClick = function(p) ready:toggle() end }
```

Every positional string is a template (`{{` and `}}` are literal braces); without `args` it renders once. A function or
`Ref` as the content, and the `text` prop, are shown as they are.

## What rebuilds

A changed prop redraws its widget; a changed `w`, `h`, `grow`, `gap`, `pad`, `size`, `align` or text also relays out
the panel and moves the widgets that changed position. [`ui.show`](/libraries/ui3d/show-each) rebuilds its node when the condition changes, and [`ui.each`](/libraries/ui3d/show-each) keeps the node of every key that stays. Bindings end with `panel:remove()` ([Panel](/libraries/ui3d/panel#methods)) or a script reload.
