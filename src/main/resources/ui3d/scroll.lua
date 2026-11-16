-- core:ui3d.scroll — internal part of core:ui3d (not public API): the window of a list, its clamped offset, the parts of a
-- scrollbar, and the hotbar steps of the wheel. Pure: no Minecraft objects, so it is unit tested without a server.
local ref = require "core:ref"

local ui = {}

--- A prop value that is plain, a Ref or a function. Read inside a computed or effect, it is tracked.
function ui.valueOf(v)
    if ref.isRef(v) then return v:get() end
    if type(v) == "function" then return v() end
    return v
end

--- `offset` (floored) clamped to 0 .. max(0, count - rows): the first visible index of a window of `rows` over `count`.
function ui.clamp(offset, count, rows)
    local last = math.max(0, count - rows)
    return math.max(0, math.min(math.floor(offset), last))
end

--- The entries `{ item =, index = }` of the window: the items at the 1-based indexes `offset + 1` .. `offset + rows`,
--- fewer at the end of the list.
function ui.window(items, offset, rows)
    local out = {}
    for i = offset + 1, math.min(offset + rows, #items) do
        out[#out + 1] = { item = items[i], index = i }
    end
    return out
end

--- Scrollbar spacers for `total` items with `rows` shown from `offset` (clamped): the items above the thumb and below
--- it. The thumb spans `rows`; with no more items than rows the spacers are empty and the thumb fills the track.
function ui.bar(total, rows, offset)
    local above = ui.clamp(offset, total, rows)
    return above, math.max(0, total - rows - above)
end

--- The signed step from hotbar slot `from` to `to` (0-8): `to - from` modulo 9, mapped to -4 .. 4, so a move past
--- slot 8 wraps to slot 0 as +1. Only +1 and -1 are one wheel step; larger jumps (number keys) are not.
function ui.slotDelta(from, to)
    local d = (to - from) % 9
    if d > 4 then d = d - 9 end
    return d
end

return ui
