-- core:ui3d.widgets — internal part of core:ui3d (not public API): the widget kinds, which measure and render into
-- displays, and the text helpers they share.

local display = require "core:display"
local geometry = require "core:ui3d.geometry"
local styles = require "core:ui3d.theme"

local ui = {}

-- Scales that make a text-display background `w` x `h` blocks, and how far left of the quad's origin its rectangle
-- begins (fraction of `w`): see `core:display`.
local QUAD_X, QUAD_Y, QUAD_SKEW = display.QUAD.x, display.QUAD.y, display.QUAD.skew
-- Size of an icon glyph in a text display at scale 1 (the one source of layout width, render size and hit rectangle).
local ICON_W, ICON_H = display.ICON.w, display.ICON.h
local LINE = 9 * 0.025   -- line height at scale 1
local CHAR = 6 * 0.025   -- average glyph advance at scale 1
local DEPTH = 0.003      -- distance between stacked layers of one widget

-- ── Widget visuals ─────────────────────────────────────────────────────

local function textLen(s)
    s = tostring(s):gsub("\194\167.", "")
    return #(s:gsub("[\128-\191]", ""))
end

local function hex(argb)
    return string.format("#%06x", argb % 0x1000000)
end

--- Width in blocks of a line of text parts (strings and icon descriptors) at text size `size` (line height).
function ui.partsWidth(parts, size)
    local w = 0
    for _, part in ipairs(parts) do
        if type(part) == "table" then w = w + ICON_W else w = w + textLen(part) * CHAR end
    end
    return w * size / LINE
end

-- Text component of a widget label. A single string is plain text; parts with icons become one component whose
-- `extra` holds the strings and icons.
local function component(parts, argb, theme)
    if #parts == 1 and type(parts[1]) ~= "table" then return { text = tostring(parts[1]), color = hex(argb) } end
    local extra = {}
    for i, part in ipairs(parts) do
        if type(part) == "table" then
            local spec = styles.resolveIcon(part, theme)
            if spec.model then error("ui3d: an icon inside text cannot be a model", 0) end
            local c = styles.iconComponent(spec)
            if c.type == "object" then c.color = "#ffffff" end
            extra[i] = c
        else
            extra[i] = { text = tostring(part) }
        end
    end
    return { text = "", color = hex(argb), extra = extra }
end

local function sizeOf(node) return node.p.size or 0.2 end

local function partsOf(node) return node.p.parts or { node.p.text or "" } end

local function labelWidth(node, parts)
    return ui.partsWidth(parts, sizeOf(node))
end

local function spawn(node, kind, props)
    local ctx = node.ctx
    props.interp, props.teleport, props.brightness = 0, 0, 15
    props.viewers = ctx.viewers
    local h = display.wrap(ctx.world:display(kind, ctx.at, props))
    node.handles[#node.handles + 1] = h
    return h
end

local function quad(node, argb)
    return spawn(node, "text", { text = " ", background = argb, billboard = "fixed", transform = { s = 0 } })
end

local function label(node)
    return spawn(node, "text", {
        text = "", background = 0, billboard = "fixed", lineWidth = 1000, align = "center",
        textShadow = false, transform = { s = 0 },
    })
end

-- Centre (u, v) of the node's rectangle in panel-local coordinates (right, up from the panel centre).
local function centre(node, frame)
    local r = node.rect
    return r.x + r.w / 2 - frame.w / 2, frame.h / 2 - (r.y + r.h / 2)
end

-- Draws the rectangle of `w` x `hh` blocks centred on (u, v): the quad's origin is the bottom centre of that rectangle.
local function quadSet(h, frame, u, v, z, w, hh, argb, interp)
    w, hh = math.max(w, 1e-4), math.max(hh, 1e-4)
    h:set {
        interp = interp, background = argb,
        transform = {
            t = geometry.offset(frame, u - QUAD_SKEW * w, v - hh / 2, z), l = frame.q,
            s = { x = QUAD_X * w, y = QUAD_Y * hh, z = 1 },
        },
    }
end

local function labelSet(node, h, frame, u, v, z, parts, argb, k, interp)
    local s = sizeOf(node) / LINE * k
    h:set {
        interp = interp, text = component(parts, argb, node.ctx.theme),
        transform = { t = geometry.offset(frame, u, v - LINE * s / 2, z), l = frame.q, s = { x = s, y = s, z = 1 } },
    }
end

local KINDS = {}

-- An empty spacer. Its style's `bg` (the `scrollbar` track, the `scrollbar_thumb`) paints its rectangle; without one it
-- draws nothing.
KINDS.box = {
    measure = function() return 0, 0 end,
    render = function(node, frame, st, interp)
        if not st.bg and not node.vis then return end
        if not node.vis then node.vis = { quad(node, 0) } end
        local r, k, z = node.rect, st.scale or 1, st.z or 0
        local u, v = centre(node, frame)
        quadSet(node.vis[1], frame, u, v, z, r.w * k, r.h * k, st.bg or 0, interp)
    end,
}

KINDS.text = {
    measure = function(node)
        return labelWidth(node, partsOf(node)), sizeOf(node)
    end,
    render = function(node, frame, st, interp)
        if not node.vis then node.vis = { label(node) } end
        local r = node.rect
        local parts = partsOf(node)
        local tw = labelWidth(node, parts)
        local u, v = centre(node, frame)
        local al = node.p.align
        if al == "left" then u = r.x + tw / 2 - frame.w / 2
        elseif al == "right" then u = r.x + r.w - tw / 2 - frame.w / 2 end
        labelSet(node, node.vis[1], frame, u, v, st.z or 0, parts, node.p.fg or st.fg, st.scale or 1, interp)
    end,
}

KINDS.button = {
    interactive = true,
    measure = function(node)
        return labelWidth(node, partsOf(node)) + 0.24, sizeOf(node) + 0.14
    end,
    render = function(node, frame, st, interp)
        if not node.vis then node.vis = { quad(node, 0), label(node) } end
        local r, k, z = node.rect, st.scale or 1, st.z or 0
        local u, v = centre(node, frame)
        quadSet(node.vis[1], frame, u, v, z, r.w * k, r.h * k, node.p.bg or st.bg, interp)
        labelSet(node, node.vis[2], frame, u, v, z + DEPTH, partsOf(node), node.p.fg or st.fg, k, interp)
    end,
}

KINDS.bar = {
    measure = function() return 1, 0.12 end,
    render = function(node, frame, st, interp)
        if not node.vis then node.vis = { quad(node, 0), quad(node, 0) } end
        local r, k, z = node.rect, st.scale or 1, st.z or 0
        local u, v = centre(node, frame)
        local frac = math.max(0, math.min(1, tonumber(node.p.value) or 0))
        quadSet(node.vis[1], frame, u, v, z, r.w * k, r.h * k, node.p.bg or st.bg, interp)
        local fw = r.w * k * frac
        quadSet(node.vis[2], frame, u - r.w * k / 2 + fw / 2, v, z + DEPTH, fw, r.h * k, node.p.fg or st.fg, interp)
    end,
}

KINDS.toggle = {
    interactive = true,
    measure = function() return 0.4, 0.2 end,
    render = function(node, frame, st, interp)
        if not node.vis then node.vis = { quad(node, 0), quad(node, 0) } end
        local r, k, z = node.rect, st.scale or 1, st.z or 0
        local u, v = centre(node, frame)
        local on = node.p.value and true or false
        quadSet(node.vis[1], frame, u, v, z, r.w * k, r.h * k, on and (node.p.on or st.on) or (node.p.bg or st.bg), interp)
        local knob = math.min(r.w, r.h) * 0.8 * k
        local ku = on and (u + r.w * k / 2 - knob / 2 - r.h * k * 0.1) or (u - r.w * k / 2 + knob / 2 + r.h * k * 0.1)
        quadSet(node.vis[2], frame, ku, v, z + DEPTH, knob, knob, node.p.fg or st.fg, interp)
    end,
}

-- An icon is a text display holding one object (or glyph) component, `model = true` an item display. The layout box is
-- the glyph box at the text size; `size` is the line height like for text.
KINDS.icon = {
    measure = function(node)
        local s = sizeOf(node)
        if node.p.model then return s, s end
        return ICON_W * s / LINE, ICON_H * s / LINE
    end,
    render = function(node, frame, st, interp)
        local r, k = node.rect, st.scale or 1
        local spec = styles.resolveIcon(node.p, node.ctx.theme)
        local u, v = centre(node, frame)
        if spec.model then
            if not node.vis then
                node.vis = { spawn(node, "item", { item = spec.item or "minecraft:air", mode = "gui", billboard = "fixed", transform = { s = 0 } }) }
            end
            local sz = math.min(r.w, r.h) * k
            node.vis[1]:set {
                interp = interp, item = spec.item or "minecraft:air",
                transform = { t = geometry.offset(frame, u, v, st.z or 0), l = frame.q, s = { x = sz, y = sz, z = 0.01 } },
            }
            return
        end
        if not node.vis then node.vis = { label(node) } end
        local s = math.min(r.w / ICON_W, r.h / ICON_H) * k
        local c = styles.iconComponent(spec)
        if c.text and not c.type then c.color = hex(node.p.fg or st.fg or 0xFFFFFFFF) end
        node.vis[1]:set {
            interp = interp, text = c,
            transform = { t = geometry.offset(frame, u, v - LINE * s / 2, st.z or 0), l = frame.q, s = { x = s, y = s, z = 1 } },
        }
    end,
}

-- Props whose change alters the layout.
local LAYOUT = {
    w = true, h = true, gap = true, pad = true, grow = true, align = true, text = true, size = true, model = true,
}

ui.KINDS, ui.LAYOUT = KINDS, LAYOUT

return ui
