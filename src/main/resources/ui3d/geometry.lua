-- core:ui3d.geometry — internal part of core:ui3d (not public API): panel frame, ray mapping, layout and hit-test.
-- Pure: no Minecraft objects, so it is unit tested without a server.
local display = require "core:display"

local ui = {}

-- ── Geometry (pure) ────────────────────────────────────────────────────

-- facing: the direction the panel front faces (towards its viewers). theta: rotation about Y taking +Z to it.
local FACING = {
    south = { n = { x = 0, y = 0, z = 1 }, theta = 0 },
    west = { n = { x = -1, y = 0, z = 0 }, theta = -math.pi / 2 },
    north = { n = { x = 0, y = 0, z = -1 }, theta = math.pi },
    east = { n = { x = 1, y = 0, z = 0 }, theta = math.pi / 2 },
}

--- Frame of a panel of `w` x `h` blocks centred at `at`, front facing `facing`: origin `o`, unit axes `r` (to the
--- viewer's right), `u` (up), `n` (front normal), and `q` (rotation of the displays).
function ui.frame(at, facing, w, h)
    local f = FACING[facing or "south"]
    if not f then error("ui3d: unknown facing '" .. tostring(facing) .. "' (north, south, east, west)", 2) end
    local c, s = math.cos(f.theta), math.sin(f.theta)
    return {
        o = { x = at.x, y = at.y, z = at.z },
        r = { x = c, y = 0, z = -s }, u = { x = 0, y = 1, z = 0 }, n = f.n,
        w = w, h = h, q = display.quat.axis({ 0, 1, 0 }, f.theta),
    }
end

--- Offset from the panel centre of the point `u` right, `v` up, `z` in front.
function ui.offset(frame, u, v, z)
    local r, n = frame.r, frame.n
    return { x = r.x * u + n.x * z, y = v + n.y * z, z = r.z * u + n.z * z }
end

--- Intersects the ray `eye + t * dir` with the panel. Returns layout coordinates `x, y` (blocks from the top-left
--- corner, y down) and the ray distance `t`; nil when the ray is parallel, hits the back, is beyond `range` or misses.
function ui.project(frame, eye, dir, range)
    local n, o = frame.n, frame.o
    local denom = dir.x * n.x + dir.y * n.y + dir.z * n.z
    if denom > -1e-6 then return nil end
    local t = ((o.x - eye.x) * n.x + (o.y - eye.y) * n.y + (o.z - eye.z) * n.z) / denom
    if t <= 0 or (range and t > range) then return nil end
    local px, py, pz = eye.x + dir.x * t - o.x, eye.y + dir.y * t - o.y, eye.z + dir.z * t - o.z
    local r = frame.r
    local u = px * r.x + pz * r.z
    local x, y = u + frame.w / 2, frame.h / 2 - py
    if x < 0 or x > frame.w or y < 0 or y > frame.h then return nil end
    return x, y, t
end

-- ── Layout (pure) ──────────────────────────────────────────────────────

-- A node: { kind, p = props, children = {...}, rect }. Dynamic nodes (`dyn = true`: show/each) are transparent:
-- their children count as children of the parent.
local function flat(node, out)
    out = out or {}
    for _, c in ipairs(node.children or {}) do
        if c.dyn then flat(c, out) else out[#out + 1] = c end
    end
    return out
end

ui.flat = flat

local function growOf(node)
    local g = node.p.grow
    if g == true then return 1 end
    return type(g) == "number" and g or 0
end

local measure

local function intrinsic(node, avail)
    local m = node.measure
    if m then return m(node, avail) end
    return 0, 0
end

-- A wrapped text or a growing child (a `ui.list` that wraps its rows) takes the width its row parent has left after the
-- other children. A growing `box` is a spacer: it measures 0 and only receives the leftover on arrange, so it must not
-- take a share of the width from a wrapped text next to it.
local function wraps(node) return node.kind == "text" and node.p.wrap and not node.p.parts end
local function sharesWidth(node) return wraps(node) or (growOf(node) > 0 and node.kind ~= "box") end

-- Size of `node`. `avail`: the width its parent can give it (nil: unbounded); only wrapping text reads it.
function measure(node, avail)
    local p, kind = node.p, node.kind
    local w, h = 0, 0
    avail = p.w or avail
    if kind == "col" or kind == "row" or kind == "stack" then
        local kids = flat(node)
        local gap, pad = p.gap or 0, p.pad or 0
        local main, cross = 0, 0
        local inner = avail and math.max(avail - 2 * pad, 0)
        local sizes, flexible, used = {}, 0, gap * math.max(#kids - 1, 0)
        for i, c in ipairs(kids) do
            if kind == "row" and sharesWidth(c) then
                flexible = flexible + 1
            else
                local cw, ch = measure(c, inner)
                sizes[i] = { cw, ch }
                used = used + cw
            end
        end
        if flexible > 0 then
            local share = inner and math.max(inner - used, 0) / flexible
            for i, c in ipairs(kids) do
                if not sizes[i] then
                    local cw, ch = measure(c, share)
                    sizes[i] = { cw, ch }
                end
            end
        end
        for i in ipairs(kids) do
            local cw, ch = sizes[i][1], sizes[i][2]
            if kind == "col" then main, cross = main + ch, math.max(cross, cw)
            elseif kind == "row" then main, cross = main + cw, math.max(cross, ch)
            else w, h = math.max(w, cw), math.max(h, ch) end
        end
        if kind == "stack" then
            w, h = w + 2 * pad, h + 2 * pad
        else
            main = main + gap * math.max(#kids - 1, 0)
            if kind == "col" then w, h = cross + 2 * pad, main + 2 * pad
            else w, h = main + 2 * pad, cross + 2 * pad end
        end
    else
        w, h = intrinsic(node, avail)
    end
    if p.w then w = p.w end
    if p.h then h = p.h end
    node.nw, node.nh = w, h
    return w, h
end

local function place(align, pos, size, natural)
    if align == "center" then return pos + (size - natural) / 2 end
    if align == "end" then return pos + size - natural end
    return pos
end

local arrange

-- Size of a child along the cross axis: its fixed size, else the whole space (`stretch`) or its natural size.
local function crossSize(fixed, natural, space, align)
    if fixed then return fixed end
    if align == "stretch" or align == nil then return space end
    return natural
end

function arrange(node, x, y, w, h)
    node.rect = { x = x, y = y, w = w, h = h }
    local kind, p = node.kind, node.p
    if kind ~= "col" and kind ~= "row" and kind ~= "stack" then return end
    local kids = flat(node)
    local pad, gap, align = p.pad or 0, p.gap or 0, p.align or "stretch"
    local ix, iy, iw, ih = x + pad, y + pad, w - 2 * pad, h - 2 * pad
    if kind == "stack" then
        for _, c in ipairs(kids) do
            local cw = crossSize(c.p.w, c.nw, iw, align)
            local ch = crossSize(c.p.h, c.nh, ih, align)
            arrange(c, place(align, ix, iw, cw), place(align, iy, ih, ch), cw, ch)
        end
        return
    end
    local vertical = kind == "col"
    local space = vertical and ih or iw
    local used, weights = gap * math.max(#kids - 1, 0), 0
    for _, c in ipairs(kids) do
        used = used + (vertical and c.nh or c.nw)
        weights = weights + growOf(c)
    end
    local free = math.max(space - used, 0)
    local cursor = vertical and iy or ix
    for _, c in ipairs(kids) do
        local main = (vertical and c.nh or c.nw)
        if weights > 0 then main = main + free * growOf(c) / weights end
        if vertical then
            local cw = crossSize(c.p.w, c.nw, iw, align)
            arrange(c, place(align, ix, iw, cw), cursor, cw, main)
        else
            local ch = crossSize(c.p.h, c.nh, ih, align)
            arrange(c, cursor, place(align, iy, ih, ch), main, ch)
        end
        cursor = cursor + main + gap
    end
end

--- Lays `root` out in a `w` x `h` box (either may be nil: the natural size). Sets `rect` on every node; returns the
--- size used.
function ui.layout(root, w, h)
    measure(root, w)
    w, h = w or root.nw, h or root.nh
    arrange(root, 0, 0, w, h)
    return w, h
end

-- The innermost node whose flag `key` is set and whose rectangle holds layout point `x, y`; later siblings (drawn on
-- top) win.
local function nodeAt(node, key, x, y)
    local kids = flat(node)
    for i = #kids, 1, -1 do
        local found = nodeAt(kids[i], key, x, y)
        if found then return found end
    end
    local r = node.rect
    if node[key] and r and x >= r.x and x <= r.x + r.w and y >= r.y and y <= r.y + r.h then return node end
end

--- The interactive node under layout point `x, y`; later siblings (drawn on top) win.
function ui.hit(node, x, y) return nodeAt(node, "interactive", x, y) end

--- The list (a `scrollable` node) under layout point `x, y`; a list inside a list is the inner one.
function ui.scrollable(node, x, y) return nodeAt(node, "scrollable", x, y) end

ui.FACING = FACING

return ui
