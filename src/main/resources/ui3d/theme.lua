-- core:ui3d.theme — internal part of core:ui3d (not public API): style defaults, merging, per-state resolution, and
-- icon resolution.

local ui = {}

-- ── Styles ─────────────────────────────────────────────────────────────

local STATES = { hover = true, press = true, disabled = true }

local DEFAULT_THEME = {
    text = { fg = 0xFFFFFFFF },
    icon = {},
    box = {},
    button = {
        bg = 0xFF3A3A3A, fg = 0xFFFFFFFF,
        hover = { bg = 0xFF565656, scale = 1.05, z = 0.02 },
        press = { bg = 0xFF262626, scale = 0.96 },
        disabled = { bg = 0xFF2A2A2A, fg = 0xFF808080 },
        sound = { press = "minecraft:ui.button.click", hover = false, disabled = false, volume = 0.6, pitch = 1 },
    },
    danger = {
        bg = 0xFF8B2020, fg = 0xFFFFFFFF,
        hover = { bg = 0xFFB02A2A, scale = 1.05, z = 0.02 },
        press = { bg = 0xFF661818, scale = 0.96 },
        disabled = { bg = 0xFF3A2222, fg = 0xFF808080 },
        sound = { press = "minecraft:ui.button.click", hover = false, disabled = false, volume = 0.6, pitch = 0.8 },
    },
    bar = { bg = 0x80000000, fg = 0xFF33CC33 },
    toggle = {
        bg = 0xFF555555, on = 0xFF33CC33, fg = 0xFFFFFFFF,
        hover = { scale = 1.05, z = 0.02 },
        disabled = { bg = 0xFF2A2A2A, on = 0xFF1A6619, fg = 0xFF808080 },
        sound = { press = "minecraft:ui.button.click", hover = false, disabled = false, volume = 0.6, pitch = 1.2 },
    },
    scrollbar = { bg = 0x80000000 },
    scrollbar_thumb = { bg = 0xFFAAAAAA, z = 0.003 },
}

local function shallow(a, b)
    local r = {}
    for k, v in pairs(a or {}) do r[k] = v end
    for k, v in pairs(b or {}) do r[k] = v end
    return r
end

-- Fields of `b` over those of `a`; the state tables and `sound` merge field by field too.
local function mergeStyle(a, b)
    local r = {}
    for k, v in pairs(a or {}) do
        if STATES[k] or k == "sound" then r[k] = shallow(v) else r[k] = v end
    end
    for k, v in pairs(b or {}) do
        if STATES[k] or k == "sound" then r[k] = shallow(r[k], v) else r[k] = v end
    end
    return r
end

--- Default theme merged with `user` (style name -> fields, plus `hover`/`press`/`disabled` override tables).
function ui.theme(user)
    local t = {}
    for name, s in pairs(DEFAULT_THEME) do t[name] = s end
    for name, s in pairs(user or {}) do
        if name == "icons" then t.icons = shallow(t.icons, s) else t[name] = mergeStyle(t[name], s) end
    end
    return t
end

--- Effective style of a widget in `state` (nil, "hover", "press", "disabled").
function ui.resolveStyle(theme, name, state)
    local base = theme[name] or {}
    local r = {}
    for k, v in pairs(base) do
        if not STATES[k] then r[k] = v end
    end
    for k, v in pairs(state and base[state] or {}) do r[k] = v end
    if r.fg == nil then r.fg = DEFAULT_THEME.text.fg end -- a style without its own colour draws in the text colour
    return r
end

-- ── Icons ──────────────────────────────────────────────────────────────

--- Sprite of an item id in the `minecraft:items` atlas: `ns:path` -> `ns:item/path`. Block items without an item
--- sprite need an explicit `sprite` and `atlas`, or `model = true`.
function ui.itemSprite(id)
    local ns, path = tostring(id):match("^([^:]+):(.+)$")
    if not ns then ns, path = "minecraft", tostring(id) end
    return ns .. ":item/" .. path
end

--- The icon fields of `spec`, with the `theme.icons[spec.name]` entry as the base when it has a `name`.
function ui.resolveIcon(spec, theme)
    if spec.name == nil then return spec end
    local base = theme and theme.icons and theme.icons[spec.name]
    if not base then error("ui3d: unknown icon '" .. tostring(spec.name) .. "' (add it to theme.icons)", 0) end
    local r = shallow(base)
    for k, v in pairs(spec) do
        if k ~= "name" then r[k] = v end
    end
    return r
end

local function profileOf(head)
    if type(head) == "table" and getmetatable(head) == nil then return head end -- a profile table
    return head.name or head                                                    -- a player, or a name
end

--- The text component of a resolved icon spec: `glyph` (+ `font`), `head` (player, profile or name; `hat`), `sprite`
--- (+ `atlas`, default `minecraft:items`) or `item`.
function ui.iconComponent(spec)
    if spec.glyph then return { text = spec.glyph, font = spec.font } end
    if spec.head ~= nil then return { type = "object", player = profileOf(spec.head), hat = spec.hat ~= false } end
    local sprite = spec.sprite or (spec.item and ui.itemSprite(spec.item))
    if not sprite then error("ui3d.icon: one of item, sprite, glyph, head is required", 0) end
    return { type = "object", atlas = spec.atlas or "minecraft:items", sprite = sprite }
end

return ui
