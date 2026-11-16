-- core:ui3d.panel — internal part of core:ui3d (not public API): the panel (`ui.panel`), its instances (one per player
-- for a per-player tree, else one shared), hover, clicks and sounds.

local ref = require "core:ref"
local display = require "core:display"
local geometry = require "core:ui3d.geometry"
local styles = require "core:ui3d.theme"
local nodes = require "core:ui3d.nodes"
local scrolling = require "core:ui3d.scroll"
local dsl = require "core:ui3d.dsl"

local FACING = geometry.FACING
local truthy, instantiate, walk, find = nodes.truthy, nodes.instantiate, nodes.walk, nodes.find

local ui = {}

local DEFAULT_REACH = 8
local DEFAULT_RANGE = 24
local PRESS_TICKS = 4
local HOVER_INTERP = 3

-- The panels alive in this Lua state, in creation order: the wheel looks through them. `wheelHooked`: the held-slot
-- handler is registered. A reload drops handlers and loads this module afresh, so both are per state.
local panels, wheelHooked = {}, false

-- ── Panel ──────────────────────────────────────────────────────────────

local Instance = {}
Instance.__index = Instance

function Instance:relayout()
    local panel = self.panel
    local w, h = geometry.layout(self.root, panel.width, panel.height)
    local oldFrame = self.frame
    local frame = geometry.frame(panel.at, panel.facing, w, h)
    self.frame = frame
    local full = not oldFrame or oldFrame.w ~= w or oldFrame.h ~= h
    if full then
        self.shield:set { hitbox = { w = math.max(w, 0.1), h = h, responsive = true } }
        self.shield:moveTo({ x = panel.at.x, y = panel.at.y - h / 2, z = panel.at.z })
    end
    walk(self.root, function(node)
        local r = node.rect
        local pl = node.placed
        if not node.dyn and r and (full or not pl or pl[1] ~= r.x or pl[2] ~= r.y or pl[3] ~= r.w or pl[4] ~= r.h) then
            node:render(0)
        end
    end)
end


function Instance:activate(node, player)
    local p = node.p
    if p.disabled then
        self:sound(node, "disabled", player)
        return
    end
    self:sound(node, "press", player)
    if node.kind == "toggle" then
        local src, new = node.desc.value, not truthy(p.value)
        if ref.isRef(src) then
            src:set(new)
        else
            p.value = new
            node:render(HOVER_INTERP)
        end
        if node.handlers.change then node.handlers.change(new, player) end
        return
    end
    if self.viewers then
        node.pressed = true
        node:render(HOVER_INTERP)
        mc.schedule(PRESS_TICKS, function()
            if node.removed then return end
            node.pressed = false
            node:render(HOVER_INTERP)
        end)
    else
        self:pressFor(node, player)
    end
    if node.handlers.click then node.handlers.click(player) end
end

-- Plays the style's `sound[which]` ("hover", "press", "disabled") for a widget, to the player concerned.
function Instance:sound(node, which, player)
    if which == "hover" and node.p.disabled then return end
    local snd = styles.resolveStyle(self.panel.theme, node.p.style or node.kind).sound
    local id = snd and snd[which]
    if not id then return end
    local volume, pitch = snd.volume or 1, snd.pitch or 1
    (self.player or player):playSound(id, volume, pitch)
end

-- Press look for one player of a shared panel; their hover overlay on that widget gives way meanwhile.
function Instance:pressFor(node, player)
    local key = player.uuid
    if self.shown[key] == node then
        node:overlayHide("hover", player)
        self.shown[key] = nil
    end
    local token = { node = node }
    self.pressing[key] = token
    node:overlayShow("press", player)
    mc.schedule(PRESS_TICKS, function()
        if self.pressing[key] == token then self.pressing[key] = nil end
        if node.removed or self.removed then return end
        node:overlayHide("press", player)
    end)
end

--- The interactive node a player's view ray points at (no occlusion check).
function Instance:pick(player, reach)
    local x, y = geometry.project(self.frame, player.eyePos, player.dir, reach)
    if not x then return nil end
    return geometry.hit(self.root, x, y)
end

function Instance:click(player, hand)
    if hand == "off" or self.removed then return end
    local node = self:pick(player, self.panel.reach)
    if node then self:activate(node, player) end
end

local function dist(a, b)
    local dx, dy, dz = a.x - b.x, a.y - b.y, a.z - b.z
    return math.sqrt(dx * dx + dy * dy + dz * dz)
end

--- The node of this panel that `player`'s view ray points at, found by `find(root, x, y)`: nil off the panel, out of
--- reach, or with a block in between.
function Instance:aimed(player, find)
    local panel = self.panel
    if not panel:inWorld(player) then return nil end
    local eye, dir = player.eyePos, player.dir
    local x, y, t = geometry.project(self.frame, eye, dir, panel.reach)
    if not x then return nil end
    local node = find(self.root, x, y)
    if not node then return nil end
    local block = panel.world:raycast(eye, dir, t, false, false)
    if block and block.hit and dist(block.hit, eye) < t - 0.05 then return nil end
    return node
end

--- The node `player` hovers: on the panel, under the ray, with no block in between.
function Instance:hovered(player) return self:aimed(player, geometry.hit) end

--- The list `player` points at.
function Instance:scrollableAt(player) return self:aimed(player, geometry.scrollable) end

-- Shared panel: each player sees the hover overlay of the widget they point at and hears its hover sound.
function Instance:tickShared()
    local shown, pressing, seen = self.shown, self.pressing, {}
    for _, player in ipairs(mc.players) do
        local key = player.uuid
        seen[key] = true
        local want = self:hovered(player)
        if want and want.p.disabled then want = nil end
        if want and pressing[key] and pressing[key].node == want then want = nil end
        local cur = shown[key]
        if cur and cur.removed then cur = nil end
        if cur ~= want then
            if cur then cur:overlayHide("hover", player) end
            if want then
                want:overlayShow("hover", player)
                self:sound(want, "hover", player)
            end
            shown[key] = want
        end
    end
    -- players that left, died or changed world lose their overlay viewers with the display manager
    for key in pairs(shown) do
        if not seen[key] then shown[key] = nil end
    end
    for key in pairs(pressing) do
        if not seen[key] then pressing[key] = nil end
    end
end

function Instance:tick()
    if not self.viewers then return self:tickShared() end
    local hovered = {}
    for _, player in ipairs(self.viewers or mc.players) do
        local node = self:hovered(player)
        if node then hovered[node] = true end
    end
    walk(self.root, function(node)
        if node.interactive then
            local now = hovered[node] == true
            if (node.hovered or false) ~= now then
                node.hovered = now
                node:render(HOVER_INTERP)
                if now then self:sound(node, "hover") end
            end
        end
    end)
end

function Instance:dispose()
    if self.removed then return end
    self.removed = true
    if self.root then self.root:dispose() end
    if self.shield.h.valid then self.shield:remove() end
end

local Panel = {}
Panel.__index = Panel

local function newInstance(panel, tree, player)
    local viewers = player and { player } or nil
    local inst = setmetatable({ panel = panel, viewers = viewers, player = player, shown = {}, pressing = {} }, Instance)
    local made = {}
    local ctx = {
        inst = inst, world = panel.world, at = panel.at, theme = panel.theme,
        viewers = viewers or "auto", made = made,
    }
    local desc = type(tree) == "function" and tree(player) or tree
    if desc.kind == nil then desc = dsl.stack(desc) end -- `{ node, node }`: layers on top of each other
    inst.shield = display.wrap(panel.world:display("interaction", panel.at, {
        hitbox = { w = 0.1, h = 0.1, responsive = true }, viewers = ctx.viewers,
    }))
    inst.shield:onClick(function(p, hand) inst:click(p, hand) end)
    inst.shield:onAttack(function(p) inst:click(p) end)
    local ok, err = pcall(function()
        inst.root = instantiate({ kind = "stack", children = { desc } }, ctx, nil)
        ctx.made = nil
        inst:relayout()
    end)
    if not ok then
        -- nothing of a failed build stays: bindings and displays of the nodes made so far, then the shield
        for _, node in ipairs(made) do node:dispose() end
        inst:dispose()
        error(err, 0)
    end
    return inst
end

local function sameWorld(panel, player)
    local w = player.world
    return w == nil or w.name == panel.world.name
end

local function near(panel, player)
    return sameWorld(panel, player) and dist(player.pos, panel.at) <= panel.range
end

function Panel:inWorld(player)
    return sameWorld(self, player)
end

-- Per-player panels: one instance per player within range; a player who left, moved away or changed world loses it.
function Panel:sync()
    local seen = {}
    for _, player in ipairs(mc.players) do
        local key = player.uuid
        if near(self, player) then
            seen[key] = true
            if not self.instances[key] then self.instances[key] = newInstance(self, self.tree, player) end
        end
    end
    for key, inst in pairs(self.instances) do
        if not seen[key] then
            inst:dispose()
            self.instances[key] = nil
        end
    end
end

function Panel:update()
    if self.perPlayer then self:sync() end
    for _, inst in pairs(self.instances) do inst:tick() end
end

--- The widget with `id`. Per-player panels need the `player` whose tree to search.
function Panel:get(id, player)
    if self.perPlayer then
        local inst = player and self.instances[player.uuid]
        return inst and find(inst.root, id)
    end
    return find(self.instances.shared.root, id)
end

function Panel:remove()
    if self.removed then return end
    self.removed = true
    mc.cancelTask(self.task)
    for _, inst in pairs(self.instances) do inst:dispose() end
    self.instances = {}
    for i, p in ipairs(panels) do
        if p == self then
            table.remove(panels, i)
            break
        end
    end
end

-- ── Hotbar wheel ───────────────────────────────────────────────────────

--- The instance `player` sees: their own on a per-player panel, else the shared one while they are near it.
function Panel:instanceFor(player)
    if self.perPlayer then return self.instances[player.uuid] end
    return near(self, player) and self.instances.shared or nil
end

-- A one-slot change of the held hotbar slot (the wheel) over a list scrolls the list under the view ray of the first
-- panel that has one, and is cancelled. Any other change, a number-key jump included, is vanilla.
local function onHeldSlot(e)
    if #panels == 0 then return end
    local step = scrolling.slotDelta(e.from, e.to)
    if step ~= 1 and step ~= -1 then return end
    for _, panel in ipairs(panels) do
        local inst = panel:instanceFor(e.player)
        local node = inst and inst:scrollableAt(e.player)
        if node then
            e:cancel()
            local l = node.list
            l.scroll:set(scrolling.clamp(l.scroll:peek() + step, l.count(), l.rows))
            return
        end
    end
end

-- The first list built in a Lua state registers the handler; later lists find it registered.
function Instance:listBuilt()
    if wheelHooked then return end
    wheelHooked = true
    mc.on("player.held_slot", onHeldSlot)
end

--- `ui.panel { at =, facing =, width =, height =, world =, theme =, reach =, range = } (tree)`.
--- `tree` is a descriptor, or `function(player)` returning one (a separate tree per player within `range`).
function ui.panel(opts)
    if type(opts) ~= "table" or opts.at == nil then error("ui3d.panel: `at` is required", 2) end
    if not FACING[opts.facing or "south"] then
        error("ui3d.panel: unknown facing '" .. tostring(opts.facing) .. "' (north, south, east, west)", 2)
    end
    return function(tree)
        local panel = setmetatable({
            at = { x = opts.at.x, y = opts.at.y, z = opts.at.z },
            facing = opts.facing or "south", width = opts.width, height = opts.height,
            world = opts.world or mc.world("minecraft.overworld"),
            theme = styles.theme(opts.theme), reach = opts.reach or DEFAULT_REACH, range = opts.range or DEFAULT_RANGE,
            tree = tree, perPlayer = type(tree) == "function", instances = {},
        }, Panel)
        local ok, err = pcall(function()
            if panel.perPlayer then panel:sync() else panel.instances.shared = newInstance(panel, tree, nil) end
        end)
        if not ok then
            for _, inst in pairs(panel.instances) do inst:dispose() end
            error(err, 0)
        end
        panel.task = mc.scheduleRepeating(1, 1, function() panel:update() end)
        panels[#panels + 1] = panel
        return panel
    end
end

return ui
