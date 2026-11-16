---@meta

-- Boss bar wrapper. Metatable name: `"bossbar"`.

---@class BossBar
local BossBar = {}

---Title. Accepts a string, `Ref` or function; see /libraries/ref#binding-to-sidebars-holograms-and-more.
---@type string|Ref<string>|fun(): string
BossBar.title = nil

---0..1. Assign a number, a `Ref` or a function; values are clamped.
---@type number|Ref<number>|fun(): number
BossBar.progress = nil

---Color. Accepts a value, a `Ref` or a function.
---@type BossBarColor|Ref<BossBarColor>|fun(): BossBarColor
BossBar.color = nil

---Style. Accepts a value, a `Ref` or a function.
---@type BossBarStyle|Ref<BossBarStyle>|fun(): BossBarStyle
BossBar.style = nil

---@type boolean
BossBar.visible = nil

---@param player Player
function BossBar:addPlayer(player) end

---@param player Player
function BossBar:removePlayer(player) end

function BossBar:destroy() end
