---
title: Libraries
description: Built-in Lua libraries bundled with PxIgnis.
---

PxIgnis bundles standard Lua modules under the `core:` namespace. Load them with `require()`:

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

## Bundled libraries

| Library | Purpose |
|---|---|
| [`core:format`](/libraries/format) | String and reactive text templates |
| [`core:simple`](/libraries/simple) | One-line broadcast commands |
| [`core:chestgui`](/libraries/chestgui) | Chest inventory menus with click callbacks |
| [`core:items`](/libraries/items) | Custom item templates with event callbacks |
| [`core:particles`](/libraries/particles) | Tick-driven particle shapes and sequences |
| [`core:dialog`](/libraries/dialog) | Server dialogs with validated inputs and buttons |
| [`core:display`](/libraries/display) | Packet-only items, blocks, text, rigs, and timelines |
| [`core:ref`](/libraries/ref) | Reactive state, watchers, computed values, and effects |
| [`core:ui3d`](/libraries/ui3d) | Interactive in-world 3D UI panels |

## Loading local modules

Load Lua files from subdirectories of `config/ignis/` using dot notation:

```lua
local utils = require "libs.utils" -- loads config/ignis/libs/utils.lua
```
