-- core:ui3d.nodes — internal part of core:ui3d (not public API): nodes built from descriptors, their bindings, overlays
-- and disposal, the keyed children of `ui.each`, and tree walks.

local ref = require "core:ref"
local widgets = require "core:ui3d.widgets"
local styles = require "core:ui3d.theme"
local scrolling = require "core:ui3d.scroll"

local KINDS, LAYOUT = widgets.KINDS, widgets.LAYOUT

local ui = {}

local OVERLAY_LIFT = 0.01 -- overlays sit this far in front of the widget

-- A prop value as it binds or changes. A style must name the widget kind or a theme style; the check runs here, once
-- per bind or change, not in every render.
local function checked(node, k, value)
    if k == "style" and value ~= nil and value ~= node.kind
        and (value == "icons" or type(node.ctx.theme[value]) ~= "table") then
        error("ui3d: unknown style '" .. tostring(value) .. "'", 0)
    end
    return value
end

-- ── Nodes ──────────────────────────────────────────────────────────────

local Node = {}
Node.__index = Node

local function stateOf(node)
    if node.p.disabled then return "disabled" end
    if node.pressed then return "press" end
    if node.hovered then return "hover" end
end

--- Updates the displays of this node from its props, rectangle and state. `interp`: client-side animation ticks.
function Node:render(interp)
    local kind = KINDS[self.kind]
    if not kind or not kind.render or not self.rect or self.removed then return end
    local inst = self.ctx.inst
    local style = styles.resolveStyle(self.ctx.theme, self.p.style or self.kind, stateOf(self))
    self.placed = { self.rect.x, self.rect.y, self.rect.w, self.rect.h }
    kind.render(self, inst.frame, style, interp or 0)
    if self.overlays then
        for which in pairs(self.overlays) do self:renderOverlay(which, interp) end
    end
end

-- Per-viewer looks of a widget on a shared panel: an overlay is a second set of displays in the hover (`"hover"`) or
-- press (`"press"`) style on top of the widget, with manual viewers, shown only to the players it concerns. It is a
-- view of the node (`__index`) with its own displays; the kind's render function draws into it unchanged.
function Node:renderOverlay(which, interp)
    local style = styles.resolveStyle(self.ctx.theme, self.p.style or self.kind, which)
    style.z = (style.z or 0) + OVERLAY_LIFT
    KINDS[self.kind].render(self.overlays[which], self.ctx.inst.frame, style, interp or 0)
end

function Node:ensureOverlay(which)
    self.overlays = self.overlays or {}
    if self.overlays[which] then return self.overlays[which] end
    local ctx = setmetatable({ viewers = "manual" }, { __index = self.ctx })
    self.overlays[which] = setmetatable({ vis = false, handles = {}, ctx = ctx }, { __index = self })
    self:renderOverlay(which, 0)
    return self.overlays[which]
end

function Node:overlayShow(which, player)
    for _, h in ipairs(self:ensureOverlay(which).handles) do h:show(player) end
end

function Node:overlayHide(which, player)
    local o = self.overlays and self.overlays[which]
    if not o then return end
    for _, h in ipairs(o.handles) do h:hide(player) end
end

--- Sets props (plain values) and refreshes.
function Node:set(props)
    local relayout = false
    for k, v in pairs(props) do
        self.p[k] = checked(self, k, v)
        if LAYOUT[k] then relayout = true end
    end
    if relayout then self.ctx.inst:relayout() end
    self:render(0)
end

function Node:dispose()
    if self.removed then return end
    self.removed = true
    for _, c in ipairs(self.children) do c:dispose() end
    self.children = {}
    for _, off in ipairs(self.disposers) do off() end
    self.disposers = {}
    for _, h in ipairs(self.handles) do
        if h.h.valid then h:remove() end
    end
    self.handles = {}
    for _, o in pairs(self.overlays or {}) do
        for _, h in ipairs(o.handles) do
            if h.h.valid then h:remove() end
        end
    end
    self.overlays = nil
end

local function truthy(v) return v ~= nil and v ~= false end

--- Calls `apply(value)` now and on every change of `source` (plain value, Ref or function); returns the first value.
local function bindSource(node, source, apply)
    if ref.isRef(source) then
        node.disposers[#node.disposers + 1] = source:watch(function(new) apply(new) end)
        return source:peek()
    elseif type(source) == "function" then
        local c = ref.computed(source)
        node.disposers[#node.disposers + 1] = c:watch(function(new) apply(new) end)
        node.disposers[#node.disposers + 1] = function() c:dispose() end
        return c:peek()
    end
    return source
end

local instantiate

local function newNode(desc, ctx, parent)
    local node = setmetatable({
        kind = desc.kind, desc = desc, ctx = ctx, parent = parent, p = {}, children = {}, disposers = {}, handles = {},
        id = desc.id, interactive = KINDS[desc.kind] and KINDS[desc.kind].interactive,
        measure = KINDS[desc.kind] and KINDS[desc.kind].measure,
    }, Node)
    if ctx.made then ctx.made[#ctx.made + 1] = node end
    return node
end

local function buildChildren(node, descs)
    for _, d in ipairs(descs) do
        node.children[#node.children + 1] = instantiate(d, node.ctx, node)
    end
end

-- The keys of `list` under `keyFn`, in order. A repeated key is a script error.
local function keysOf(list, keyFn)
    local keys, seen = {}, {}
    for i, item in ipairs(list) do
        local key = keyFn(item, i)
        if seen[key] then error("ui3d: duplicate key '" .. tostring(key) .. "' in ui.each", 0) end
        seen[key] = true
        keys[i] = key
    end
    return keys
end

-- `ui.each`: one node per key. A key that stays keeps its node (displays, bindings, hover state); a new key gets
-- `desc.fn(item, index)`; a key that left is disposed. The children follow the order of the list.
local function syncEach(node, desc, list)
    local keys = keysOf(list or {}, desc.key)
    local old, keyed, children = node.keyed or {}, {}, {}
    for i, key in ipairs(keys) do
        local child = old[key] or instantiate(desc.fn(list[i], i), node.ctx, node)
        keyed[key], children[i] = child, child
    end
    for key, child in pairs(old) do
        if not keyed[key] then child:dispose() end
    end
    node.keyed, node.children = keyed, children
end

local function instantiateDyn(desc, ctx, parent)
    local node = newNode(desc, ctx, parent)
    node.dyn = true
    local built = false
    local function rebuild(v)
        if desc.kind == "show" then
            for _, c in ipairs(node.children) do c:dispose() end
            node.children = {}
            buildChildren(node, truthy(v) and { desc.node } or {})
        else
            syncEach(node, desc, v)
        end
        if built then ctx.inst:relayout() end
    end
    local first = bindSource(node, desc.source, rebuild)
    rebuild(first)
    built = true
    return node
end

-- `ui.list`: the window of the items as the keyed children of one `ui.each`, the rows. The node is `scrollable` and
-- its scroll Ref is clamped to the items whenever either changes.
local function listRows(node, spec, ctx)
    local rows, items, scroll = spec.rows, spec.items, spec.scroll
    local function count() return #(scrolling.valueOf(items) or {}) end
    node.list = { scroll = scroll, rows = rows, count = count }
    node.scrollable = true
    -- a duplicate key fails the build here, as it does in ui.each (a computed source would only report it)
    if spec.key then keysOf(scrolling.valueOf(items) or {}, spec.key) end

    -- the offset is written back to the Ref whenever the Ref or the items change, so the rows, a scrollbar on the same
    -- Ref and the caller agree
    node.disposers[#node.disposers + 1] = ref.effect(function()
        local v = scrolling.clamp(scrolling.valueOf(scroll), count(), rows)
        if scroll:peek() ~= v then scroll:set(v) end
    end)

    -- The key of each entry of the window: the script's `key` of its item, else its absolute index, where a row is
    -- kept only while the item at that index is the one it was built with (rawequal). A scroll keeps the rows still
    -- shown; an item replaced at an index gets a new key, so its row is built again. `shown` holds the rows of the
    -- last window by absolute index.
    local shown, lastKey = {}, 0
    local function window()
        local list = scrolling.valueOf(items) or {}
        local keys = spec.key and keysOf(list, spec.key) -- every item is checked, so a repeated key fails here
        local entries = scrolling.window(list, scrolling.clamp(scrolling.valueOf(scroll), #list, rows), rows)
        local now = {}
        for _, e in ipairs(entries) do
            if keys then
                e.key = keys[e.index]
            else
                local row = shown[e.index]
                if not (row and rawequal(row.item, e.item)) then
                    lastKey = lastKey + 1
                    row = { item = e.item, key = lastKey }
                end
                now[e.index], e.key = row, row.key
            end
        end
        shown = now
        return entries
    end
    node.children[#node.children + 1] = instantiateDyn({
        kind = "each", dyn = true, source = window,
        key = function(e) return e.key end,
        fn = function(e) return spec.render(e.item, e.index) end,
    }, ctx, node)
    ctx.inst:listBuilt()
end

function instantiate(desc, ctx, parent)
    if desc.dyn then return instantiateDyn(desc, ctx, parent) end
    local node = newNode(desc, ctx, parent)
    for k, v in pairs(desc) do
        if type(k) == "string" and k ~= "kind" and k ~= "id" and k ~= "children" and k ~= "parts" and k ~= "list"
            and not k:match("^on%u") then
            node.p[k] = checked(node, k, bindSource(node, v, function(new)
                node.p[k] = checked(node, k, new)
                if LAYOUT[k] then ctx.inst:relayout() end
                node:render(0)
            end))
        end
    end
    if desc.parts then
        node.p.parts = {}
        for i, part in ipairs(desc.parts) do
            if type(part) == "table" and not ref.isRef(part) then
                node.p.parts[i] = part -- an inline icon descriptor
            else
                node.p.parts[i] = bindSource(node, part, function(new)
                    node.p.parts[i] = new
                    ctx.inst:relayout()
                    node:render(0)
                end)
            end
        end
    end
    node.handlers = { click = desc.onClick, change = desc.onChange }
    buildChildren(node, desc.children or {})
    if desc.list then listRows(node, desc.list, ctx) end
    return node
end

local function walk(node, fn)
    fn(node)
    for _, c in ipairs(node.children) do walk(c, fn) end
end

local function find(root, id)
    local found
    walk(root, function(n) if not found and n.id == id then found = n end end)
    return found
end

ui.truthy, ui.instantiate, ui.walk, ui.find = truthy, instantiate, walk, find

return ui
