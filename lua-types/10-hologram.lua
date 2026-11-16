---@meta

-- Hologram (text display) wrapper. Metatable name: `"hologram"`. Inherits from Entity.

---@class Hologram : Entity
local Hologram = {}

---Text. Accepts a string, `Ref` or function; see /libraries/ref#binding-to-sidebars-holograms-and-more.
---@type string|Ref<string>|fun(): string
Hologram.text = nil

---Lines (1-indexed strings). Accepts a table of strings, Refs or functions (one per line), or a Ref or function
---yielding a table of strings.
---@type (string|Ref<string>|fun(): string)[]|Ref<string[]>|fun(): string[]
Hologram.lines = nil

---@type HologramAlignment
Hologram.alignment = nil

---@type HologramBillboard
Hologram.billboard = nil

---@type integer
Hologram.lineWidth = nil

---ARGB background color, 0 for transparent.
---@type integer
Hologram.background = nil

---0..255.
---@type integer
Hologram.opacity = nil

---@type boolean
Hologram.shadow = nil

---@type boolean
Hologram.seeThrough = nil

---@type boolean
Hologram.glowing = nil

---Sets one line to a string, or binds it to a Ref or function.
---@param index integer  -- 1-indexed
---@param text string|Ref<string>|fun(): string
function Hologram:setLine(index, text) end

---Calls `fn(new, old)` with the new and old text after it changes. Returns a function that disconnects it.
---Only holograms created by this script (`world:spawnHologram`) support `watch`, reactive `setLine` and bindings.
---@param fn fun(new: string, old: string)
---@return fun() disconnect
function Hologram:watch(fn) end

function Hologram:destroy() end
