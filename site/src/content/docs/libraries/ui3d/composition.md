---
title: Composition
description: Wrapper functions and children as numeric entries, for reusable widgets and containers.
---

A descriptor is a plain table, so a reusable piece is a Lua function that returns one. Two patterns cover most cases.

## Wrapping a widget

A wrapper forwards its props table to a constructor. Each key is copied unchanged, so a `Ref` or a function stays a
`Ref` or a function: the panel binds it when the widget is instantiated, as if it had been written at the call site.

```lua
local function dangerButton(props)
  local p = {}
  for k, v in pairs(props) do p[k] = v end
  p.style = p.style or "danger"
  return ui.button(p)
end

ui.panel { at = pos } {
  dangerButton { "Exit", disabled = locked, onClick = leave },
}
```

The wrapper takes a props table, with the content as its first entry. It does not call the functions it receives and
does not read their Refs, so each prop keeps following its source.

## Containers with children

A container takes its children as numeric entries. A wrapper that receives children as a table passes them on with
`table.unpack`, placed last in the constructor:

```lua
local function card(props)
  return ui.col { pad = 0.1, gap = 0.05, table.unpack(props) }
end

ui.panel { at = pos } {
  card {
    ui.text "Shop",
    dangerButton { "Buy", disabled = locked, onClick = buy },
  },
}
```

In a table constructor only the last expression expands to all of its values. Anywhere else `table.unpack` keeps just
its first value, and the children after it are dropped. Named props of the container, such as `pad` and `gap` above,
go in the same constructor.
