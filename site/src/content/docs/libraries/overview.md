---
title: Libraries
description: PxIgnis ships with bundled Lua libraries that can be loaded via require().
---

PxIgnis includes several Lua libraries in. Load them with `require()`:

```lua
local format = require "core:format"
local simple = require "core:simple"
local chestgui = require "core:chestgui"
local items = require "core:items"
local fx = require "core:particles"
local dialog = require "core:dialog"
local display = require "core:display"
local ref = require "core:ref"
local ui = require "core:ui3d"
```

## Available Libraries

| Library                         | Description                                           |
|---------------------------------|-------------------------------------------------------|
| [format](/libraries/format)     | Text templates, plain or reactive                         |
| [simple](/libraries/simple)     | Concise command registration with built-in formatting |
| [chestgui](/libraries/chestgui) | Chest-based GUI creation                              |
| [items](/libraries/items)       | Custom item templates with scripted callbacks         |
| [particles](/libraries/particles) | Tick-driven particle effects: shapes, sequences, loops |
| [dialog](/libraries/dialog)     | Server dialogs with inputs and click handlers |
| [display](/libraries/display)   | Virtual display entities: items, blocks, text, rigs, timelines, bars |
| [ref](/libraries/ref)           | Reactive values: watchers, effects, computed values |
| [ui3d](/libraries/ui3d)         | In-world UI panels: layout, buttons, bars, hover and click, bound to refs |

## Loading from Subdirectories

Files in subdirectories of `config/ignis/` can be loaded using dot notation:

```lua
local utils = require "libs.utils"
```

This resolves to `config/ignis/libs/utils.lua`.