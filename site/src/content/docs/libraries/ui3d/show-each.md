---
title: show and each
description: ui.show and ui.each - nodes that appear, disappear and repeat with data.
---

Both are transparent to [layout](/libraries/ui3d/layout#containers).

## ui.show

```lua
ui.show(cond, node)
```

The node exists while `cond` is truthy. `cond` is a value, a `Ref` or a function; truthy means not `nil` and not
`false` (`0` and `""` are truthy). The node is rebuilt each time `cond` changes.

```lua
ui.show(canBuy, ui.button { id = "buy", "Buy", onClick = buy })
```

## ui.each

```lua
ui.each(list, keyFn, fn)
```

| Argument | Type | Meaning |
|---|---|---|
| `list` | array table, `Ref` or function | Source; `nil` is empty. Only the array part is read. |
| `keyFn` | `fun(item, index)` returning a string or number | The identity of an entry. Keys are unique within the list. |
| `fn` | `fun(item, index): Ui3dNode` | Builds the node of a key. It runs once per key, when the key first appears. |

Each key owns one node. When `list` changes, a key that stays keeps its node with its displays, bindings and hover and press state, and the node moves to its place in the list. A new key gets a node from `fn`, and a key that left is removed. Children follow the order of the list. A duplicate key is a script error.

A kept node is not rebuilt, so `fn` does not see later values. Read per-item state through the item's `Ref`s or functions: a plain `item` or `index` captured by `fn` is the value of the key's first appearance.

Mutating a table in place does not change the list: keep it in a `Ref` (or read it in a function) and replace it.

```lua
local names = ref.new { "a", "b" }
ui.col { ui.each(names, function(name) return name end,
  function(name) return ui.text { id = "n" .. name, name } end) }
names:set { "b", "c", "a" }   -- "a" and "b" keep their nodes, "c" is built
```

See also: [Reactivity](/libraries/ui3d/reactivity), [Layout](/libraries/ui3d/layout).
