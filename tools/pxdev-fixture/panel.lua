-- pxdev acceptance fixture: shared core:ui3d score panel, caller-only chest menu,
-- and caller-only player commands. Place in the disposable pxdev scripts root.
-- All commands are permission = false; no OP or console is needed.
--   /pxdev_setup  build a clear platform and panel, reset the score, teleport to a free view spot
--   /pxdev_tp     teleport to a free view spot
--   /pxdev_menu   open the 3-row chest menu; its button replies only to the clicker
--   /pxdev_ping   PXDEV_PONG <name> <n>
--   /pxdev_state  PXDEV_STATE score=<n> menu_clicks=<n> pings=<n> panel=<up|down> setup=<...> world=<...>
-- Stable replies: PXDEV_SETUP base=... panel=... view1=... view2=... view=<n>
--                  PXDEV_TP view=<n> at=... yaw=<deg>;  PXDEV_MENU <name> clicks=<n>
-- Reload rebuilds the panel from mc.data when a setup exists; the platform persists.

local ref = require "core:ref"
local ui = require "core:ui3d"
local chestgui = require "core:chestgui"

local score = ref.new(0)
local activePanel = nil

-- Scene metrics relative to the block the setup caller stands in.
local FLOOR_DY = 2
local CLEAR_DY = 4
local VIEW_DZ = 0.5
local VIEW_DIST = 2.5 -- under the vanilla ~3 block entity interaction reach
local PANEL_DZ = VIEW_DZ + VIEW_DIST
local SPOT_DX = 0.7
local AIM_YAW = math.deg(math.atan(SPOT_DX / VIEW_DIST))

local function feetY(base) return base.y + FLOOR_DY + 1 end
local function panelCentre(base) return base.x + 0.5, feetY(base) + 1.8, base.z + PANEL_DZ end

-- Two nearby spots, both aiming level at the panel.
local function spotAt(base, index)
    local sign = index == 1 and -1 or 1
    return {
        x = base.x + 0.5 + sign * SPOT_DX,
        y = feetY(base),
        z = base.z + VIEW_DZ,
        yaw = sign * AIM_YAW,
    }
end

local function removePanel()
    if activePanel then
        activePanel:remove()
        activePanel = nil
    end
end

local function buildPlatform(base, world)
    local y = base.y + FLOOR_DY
    local x1, x2 = base.x - 3, base.x + 3
    local z1, z2 = base.z - 2, base.z + 4
    world:fill(vec(x1, y + 1, z1), vec(x2, y + CLEAR_DY, z2), "minecraft:air")
    world:fill(vec(x1, y, z1), vec(x2, y, z2), "minecraft:stone")
    for _, corner in ipairs({ { x1, z1 }, { x1, z2 }, { x2, z1 }, { x2, z2 } }) do
        world:setBlock(vec(corner[1], y, corner[2]), "minecraft:glowstone")
    end
end

local function buildPanel(base, world)
    activePanel = ui.panel {
        at = vec(panelCentre(base)),
        facing = "north",
        width = 4.0,
        height = 2.0,
        reach = 4,
        world = world,
    } {
        ui.col { gap = 0.1, pad = 0.1, align = "center",
            ui.text { "score {score}", args = { score = score }, id = "score", size = 0.3 },
            ui.button { "+1 (use or attack)", id = "plus", w = 3.6, h = 0.8,
                onClick = function() score:inc(); mc.data.pxdev_fixture_score = score:get() end },
        },
    }
end

local function chooseSpot(base, player, worldName)
    for index = 1, 2 do
        local spot = spotAt(base, index)
        local taken = false
        for _, other in ipairs(mc.players) do
            if other.uuid ~= player.uuid and other.world.name == worldName then
                local pos = other.pos
                local dx, dz = pos.x - spot.x, pos.z - spot.z
                if dx * dx + dz * dz < 1.0 then
                    taken = true
                    break
                end
            end
        end
        if not taken then return index, spot end
    end
    return 1, spotAt(base, 1)
end

local function teleportToSpot(player, spot, worldName)
    player:teleport(spot.x, spot.y, spot.z, worldName)
    player.yaw = spot.yaw
    player.pitch = 0
end

-- Rebuild the panel after a reload when a setup was already made in this world.
do
    local saved = mc.data.pxdevFixture
    if saved then
        local ok, world = pcall(mc.world, saved.world)
        if ok and world then buildPanel(saved, world) end
    end
end

local menu = chestgui.create(3, "PXDEV MENU")
local glass = mc.createItem("minecraft:black_stained_glass_pane", { name = " " })
for col = 1, 9 do
    menu:decorate(1, col, glass)
    menu:decorate(3, col, glass)
end
menu:set(2, 5, mc.createItem("minecraft:paper", {
    name = "Click for a caller-only reply",
    lore = { "PXDEV_MENU <you> clicks=<n>" },
}), function(player)
    local clicks = (player.data.pxdevMenuClicks or 0) + 1
    player.data.pxdevMenuClicks = clicks
    player:sendMessage("PXDEV_MENU " .. player.name .. " clicks=" .. clicks)
    return false
end)

register {
    "pxdev_setup",
    permission = false,
    description = "Build the pxdev scene at your block position",
    run = function(ctx)
        local player = ctx.player
        local pos = player.pos
        local base = { x = math.floor(pos.x), y = math.floor(pos.y), z = math.floor(pos.z) }
        local worldName = player.world.name

        removePanel()
        buildPlatform(base, player.world)
        score:set(0)
        mc.data.pxdev_fixture_score = 0
        buildPanel(base, player.world)
        mc.data.pxdevFixture = { x = base.x, y = base.y, z = base.z, world = worldName }

        local index, spot = chooseSpot(base, player, worldName)
        teleportToSpot(player, spot, worldName)
        local px, py, pz = panelCentre(base)
        local view1, view2 = spotAt(base, 1), spotAt(base, 2)
        ctx:reply(string.format(
            "PXDEV_SETUP base=%d,%d,%d panel=%.1f,%.1f,%.1f view1=%.1f,%.1f,%.1f view2=%.1f,%.1f,%.1f view=%d",
            base.x, base.y, base.z,
            px, py, pz,
            view1.x, view1.y, view1.z,
            view2.x, view2.y, view2.z,
            index))
    end,
}

register {
    "pxdev_tp",
    permission = false,
    description = "Teleport to a free pxdev view spot",
    run = function(ctx)
        local fixture = mc.data.pxdevFixture
        if not fixture then
            ctx:fail("PXDEV_ERR no_setup")
            return
        end
        local player = ctx.player
        local index, spot = chooseSpot(fixture, player, fixture.world)
        teleportToSpot(player, spot, fixture.world)
        ctx:reply(string.format("PXDEV_TP view=%d at=%.1f,%.1f,%.1f yaw=%.2f",
            index, spot.x, spot.y, spot.z, spot.yaw))
    end,
}

register {
    "pxdev_menu",
    permission = false,
    description = "Open the pxdev chest menu",
    run = function(ctx)
        local player = ctx.player
        menu:close(player)
        if not menu:open(player) then
            ctx:fail("PXDEV_ERR menu_open")
            return
        end
        ctx:reply("PXDEV_MENU_OPEN " .. player.name)
    end,
}

register {
    "pxdev_ping",
    permission = false,
    description = "Caller-only reply and per-player counter",
    run = function(ctx)
        local player = ctx.player
        local pings = (player.data.pxdevPings or 0) + 1
        player.data.pxdevPings = pings
        ctx:reply("PXDEV_PONG " .. player.name .. " " .. pings)
    end,
}

register {
    "pxdev_state",
    permission = false,
    description = "Report the pxdev fixture state to the caller",
    run = function(ctx)
        local player = ctx.player
        local fixture = mc.data.pxdevFixture
        ctx:reply(string.format(
            "PXDEV_STATE score=%d menu_clicks=%d pings=%d panel=%s setup=%s world=%s",
            score:get(),
            player.data.pxdevMenuClicks or 0,
            player.data.pxdevPings or 0,
            activePanel and "up" or "down",
            fixture and string.format("%d,%d,%d", fixture.x, fixture.y, fixture.z) or "none",
            fixture and fixture.world or "none"))
    end,
}
