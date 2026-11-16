---
title: Sidebar
description: Per-player scoreboard sidebars.
---

Access and control a per-player sidebar through the `player.sidebar` property. No other player sees them.

Metatable name: `"sidebar"`

## Usage

### `player.sidebar = {...}`

Creates or updates the sidebar. Auto-shows on first creation.

```lua
player.sidebar = {
  title = "My Server",
  lines = { "Welcome!", "", "Online: 42" }
}
```

Partial updates merge with existing state:

```lua
player.sidebar = { title = "New Title" }
player.sidebar = { lines = { "Line 1", "Line 2" } }
player.sidebar = { visible = false }
```

Title and lines accept [refs and functions](/libraries/ref#binding-to-sidebars-holograms-and-more). Only a changed line is resent.

```lua
local kills = ref.new(0)
player.sidebar = {
  title = "Arena",
  lines = {
    "Round 3",
    format.computed("Kills: {}", { kills }),   -- a computed ref
    function() return "HP: " .. math.floor(player.health) end, -- a function, wrapped in ref.computed
  },
}
kills:inc()
```

### `player.sidebar = nil`

Destroys the sidebar.

```lua
player.sidebar = nil
```

## Sidebar Object

Reading `player.sidebar` returns a sidebar object:

### `sb.title`

**type:** `string`

Current title. Accepts a string, a [ref or function](/libraries/ref#binding-to-sidebars-holograms-and-more).

### `sb.lines`

**type:** `table`

Lines array (strings). Accepts a table of strings, refs and functions (one per line), or a ref or function that yields a table of strings.

### `sb.visible`

**type:** `boolean`

Whether the sidebar is shown. Read-only.

### `sb.lineCount`

**type:** `number`

Number of lines. Read-only.

### `sb:setLine(n, text)`

Sets a specific line (1-indexed) to a string, or binds it to a ref or function.

- `n` (`number`) — Line index
- `text` (`string|Ref|function`) — Line text

### `sb:watch(fn)`

Calls `fn(new, old)` after the title or lines change; both are `{ title = string, lines = string[] }`. Returns a
function that disconnects the listener. A [`ref.track`](/libraries/ref) container.

### `sb:show()`

Shows the sidebar.

### `sb:hide()`

Hides the sidebar.

### `sb:destroy()`

Destroys the sidebar permanently.

```lua
local sb = player.sidebar
sb.title = "Updated Title"
sb.lines = { "Line A", "Line B", "Line C" }
sb:setLine(2, "Modified Line B")
sb:hide()
-- later
sb:show()
sb:destroy()
```

## Lifetime

Sidebars are auto-destroyed on player disconnect and `/ignis reload`. Their bindings end with them.
