---@meta

-- Per-player sidebar. Metatable name: `"sidebar"`.
-- See also `Player.sidebar` for the convenience read/write property.

---@class Sidebar
local Sidebar = {}

---Title. Accepts a string, `Ref` or function; see /libraries/ref#binding-to-sidebars-holograms-and-more.
---@type string|Ref<string>|fun(): string
Sidebar.title = nil

---Lines (1-indexed strings). Accepts a table of strings, Refs or functions (one per line), or a Ref or function
---yielding a table of strings.
---@type (string|Ref<string>|fun(): string)[]|Ref<string[]>|fun(): string[]
Sidebar.lines = nil

---@type boolean
Sidebar.visible = nil

---@type integer
Sidebar.lineCount = nil

---Sets one line to a string, or binds it to a Ref or function.
---@param line integer  -- 1-indexed
---@param text string|Ref<string>|fun(): string
function Sidebar:setLine(line, text) end

---Calls `fn(new, old)` after the title or lines change, with `{ title = string, lines = string[] }` snapshots.
---Returns a function that disconnects it. The sidebar is a valid `ref.track` container.
---@param fn fun(new: {title: string, lines: string[]}, old: {title: string, lines: string[]})
---@return fun() disconnect
function Sidebar:watch(fn) end

function Sidebar:show() end

function Sidebar:hide() end

function Sidebar:destroy() end
