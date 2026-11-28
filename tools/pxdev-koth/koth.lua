-- King of the Hill: a compact marked arena plus a short, participant-only round.
-- Loading this script changes no world. Build explicitly with /koth build; the
-- arena is then permanent and the round state is intentionally in-memory only.
--
--   /koth build   build the arena at your block position, reset the round, and step onto the north pad
--   /koth join    join the two-player round; teleports you to your pad
--   /koth leave   leave the round
--   /koth status  caller-only snapshot: scores, hill occupancy, round state
--   /koth reset   clear scores and send participants back to their pads
--
-- Scoring: every half second, exactly one participant standing on the 3x3 hill
-- scores one point. Two or more participants on the hill pause scoring. First to
-- 8 wins; the winner is announced in chat and by title to everyone online.

local SCORE_INTERVAL = 10
local SCORE_LIMIT = 8
local ARENA_RADIUS = 7
local PAD_OFFSET = 3
local FLOOR_BLOCK = "minecraft:smooth_stone"
local HILL_BLOCK = "minecraft:gold_block"
local RING_BLOCK = "minecraft:red_concrete"
local CORNER_BLOCK = "minecraft:glowstone"
local PAD_BLOCK = "minecraft:lime_concrete"

local round = {
    state = "idle", -- idle | open | running | over
    arena = nil,
    entries = {},
    winner = nil,
}

local function findEntry(uuid)
    for _, entry in ipairs(round.entries) do
        if entry.uuid == uuid then return entry end
    end
    return nil
end

local function liveParticipants()
    local live = {}
    for _, player in ipairs(mc.players) do
        local entry = findEntry(player.uuid)
        if entry then
            entry.name = player.name
            live[#live + 1] = { entry = entry, player = player }
        end
    end
    return live
end

local function padAt(arena, index)
    local north = index == 1
    local z = arena.z + 0.5 + (north and -PAD_OFFSET or PAD_OFFSET)
    return {
        name = north and "north" or "south",
        x = arena.x + 0.5,
        y = arena.y + 1,
        z = z,
        yaw = north and 0 or 180,
    }
end

local function putOnPad(player, arena, index)
    local pad = padAt(arena, index)
    player:teleport(pad.x, pad.y, pad.z, arena.world)
    player.yaw = pad.yaw
    player.pitch = 0
    return pad
end

local function vacantPad()
    for index = 1, 2 do
        local taken = false
        for _, entry in ipairs(round.entries) do
            if entry.pad == index then
                taken = true
                break
            end
        end
        if not taken then return index end
    end
    return nil
end

local function onHill(arena, player)
    if player.world.name ~= arena.world then return false end
    local pos = player.pos
    if math.abs(pos.x - (arena.x + 0.5)) > 1.5 then return false end
    if math.abs(pos.z - (arena.z + 0.5)) > 1.5 then return false end
    local feet = arena.y + 1
    return pos.y >= feet - 0.3 and pos.y <= feet + 0.5
end

local function scoresText()
    if #round.entries == 0 then return "-" end
    local parts = {}
    for _, entry in ipairs(round.entries) do
        parts[#parts + 1] = entry.name .. ":" .. entry.score
    end
    return table.concat(parts, ",")
end

local function buildArena(player)
    local pos = player.pos
    local x = math.floor(pos.x)
    local y = math.floor(pos.y)
    local z = math.floor(pos.z)
    local world = player.world
    local r = ARENA_RADIUS

    world:fill(vec(x - r, y + 1, z - r), vec(x + r, y + 5, z + r), "minecraft:air")
    world:fill(vec(x - r, y, z - r), vec(x + r, y, z + r), FLOOR_BLOCK)
    world:fill(vec(x - 1, y, z - 1), vec(x + 1, y, z + 1), HILL_BLOCK)

    for dx = -2, 2 do
        for dz = -2, 2 do
            if math.max(math.abs(dx), math.abs(dz)) == 2 then
                world:setBlock(vec(x + dx, y, z + dz), RING_BLOCK)
            end
        end
    end

    for _, sx in ipairs({ -1, 1 }) do
        for _, sz in ipairs({ -1, 1 }) do
            world:setBlock(vec(x + sx * r, y, z + sz * r), CORNER_BLOCK)
            world:setBlock(vec(x + sx * r, y + 1, z + sz * r), CORNER_BLOCK)
        end
    end

    world:setBlock(vec(x, y, z - PAD_OFFSET), PAD_BLOCK)
    world:setBlock(vec(x, y, z + PAD_OFFSET), PAD_BLOCK)

    return { x = x, y = y, z = z, world = world.name }
end

local function announceWinner(arena, winner)
    local line = string.format("KOTH_WIN %s score=%d/%d on=%s",
        winner.name, winner.score, SCORE_LIMIT, arena.world)
    mc.broadcast(line)
    for _, player in ipairs(mc.players) do
        player:sendTitle({
            title = "KOTH: " .. winner.name .. " wins",
            subtitle = string.format("%d / %d", winner.score, SCORE_LIMIT),
            fadeIn = 5,
            stay = 80,
            fadeOut = 20,
        })
        player:playSound("minecraft:entity.player.levelup", 0.8, 1.0)
    end
end

local function runScoreTick()
    local arena = round.arena
    if not arena or round.state ~= "running" then return end

    local live = liveParticipants()
    if #live == 0 then
        round.state = "open"
        round.entries = {}
        round.winner = nil
        return
    end

    local hill = {}
    for _, item in ipairs(live) do
        if onHill(arena, item.player) then hill[#hill + 1] = item end
    end

    local label
    if #hill == 1 then
        local item = hill[1]
        item.entry.score = item.entry.score + 1
        label = item.entry.name
        if item.entry.score >= SCORE_LIMIT then
            round.state = "over"
            round.winner = item.entry
            announceWinner(arena, item.entry)
            return
        end
    elseif #hill == 0 then
        label = "clear"
    else
        label = "contested"
    end

    for _, item in ipairs(live) do
        item.player:sendActionBar(string.format("KOTH %d/%d | hill: %s",
            item.entry.score, SCORE_LIMIT, label))
    end
end

mc.scheduleRepeating(0, SCORE_INTERVAL, runScoreTick)

local koth = register {
    "koth",
    description = "King of the Hill",
    permission = false,
}

koth:sub {
    "build",
    description = "Build the arena at your position and reset the round",
    run = function(ctx)
        local player = ctx.player
        local arena = buildArena(player)
        round.arena = arena
        round.entries = {}
        round.winner = nil
        round.state = "open"

        putOnPad(player, arena, 1)
        local north, south = padAt(arena, 1), padAt(arena, 2)
        ctx:reply(string.format(
            "KOTH_BUILD center=%d,%d,%d hill=%d..%d,%d..%d pads=north:%.1f,%.1f,%.1f south:%.1f,%.1f,%.1f world=%s",
            arena.x, arena.y + 1, arena.z,
            arena.x - 1, arena.x + 1, arena.z - 1, arena.z + 1,
            north.x, north.y, north.z, south.x, south.y, south.z,
            arena.world))
    end,
}

koth:sub {
    "join",
    description = "Join the two-player round and stand on your pad",
    run = function(ctx)
        local player = ctx.player
        if round.state == "idle" then
            ctx:fail("KOTH_ERR no_arena: run /koth build first")
            return
        end
        if round.state == "over" then
            ctx:fail("KOTH_ERR round_over: run /koth reset")
            return
        end

        local entry = findEntry(player.uuid)
        if entry then
            round.state = "running"
            local pad = putOnPad(player, round.arena, entry.pad)
            ctx:reply(string.format("KOTH_JOIN %s pad=%s score=%d/%d",
                player.name, pad.name, entry.score, SCORE_LIMIT))
            return
        end

        local padIndex = vacantPad()
        if not padIndex then
            ctx:fail("KOTH_ERR arena_full: both pads are taken")
            return
        end
        entry = { uuid = player.uuid, name = player.name, score = 0, pad = padIndex }
        round.entries[#round.entries + 1] = entry
        round.state = "running"
        local pad = putOnPad(player, round.arena, entry.pad)
        player:sendTitle({
            title = "KOTH",
            subtitle = string.format("First to %d — stand alone on the gold hill", SCORE_LIMIT),
            fadeIn = 5,
            stay = 50,
            fadeOut = 15,
        })
        ctx:reply(string.format("KOTH_JOIN %s pad=%s score=%d/%d",
            player.name, pad.name, entry.score, SCORE_LIMIT))
    end,
}

koth:sub {
    "leave",
    description = "Leave the round",
    run = function(ctx)
        local player = ctx.player
        local entry = findEntry(player.uuid)
        if not entry then
            ctx:fail("KOTH_ERR not_joined")
            return
        end
        for index, value in ipairs(round.entries) do
            if value == entry then
                table.remove(round.entries, index)
                break
            end
        end
        if round.state == "running" and #round.entries == 0 then
            round.state = "open"
        end
        ctx:reply("KOTH_LEFT " .. player.name)
    end,
}

koth:sub {
    "status",
    description = "Show the caller's round snapshot",
    run = function(ctx)
        local player = ctx.player
        local entry = findEntry(player.uuid)
        local arena = round.arena

        local onHillNames = {}
        if arena then
            for _, item in ipairs(liveParticipants()) do
                if onHill(arena, item.player) then
                    onHillNames[#onHillNames + 1] = item.entry.name
                end
            end
        end

        ctx:reply(string.format(
            "KOTH_STATUS state=%s you=%s joined=%s score=%d/%d winner=%s on_hill=%s contested=%s scores=%s",
            round.state,
            player.name,
            entry and "yes" or "no",
            entry and entry.score or 0,
            SCORE_LIMIT,
            round.winner and round.winner.name or "-",
            #onHillNames > 0 and table.concat(onHillNames, ",") or "none",
            #onHillNames > 1 and "yes" or "no",
            scoresText()))
    end,
}

koth:sub {
    "reset",
    description = "Clear scores and return participants to their pads",
    run = function(ctx)
        if round.state == "idle" then
            ctx:fail("KOTH_ERR no_arena: run /koth build first")
            return
        end
        for _, entry in ipairs(round.entries) do entry.score = 0 end
        round.winner = nil
        round.state = #round.entries > 0 and "running" or "open"

        for _, entry in ipairs(round.entries) do
            for _, player in ipairs(mc.players) do
                if player.uuid == entry.uuid then
                    putOnPad(player, round.arena, entry.pad)
                    break
                end
            end
        end
        ctx:reply(string.format("KOTH_RESET state=%s scores=%s", round.state, scoresText()))
    end,
}
