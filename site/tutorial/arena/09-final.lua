-- config/ignis/arena.lua: a last-player-standing PvP arena.
local async = require "async"
local ref = require "core:ref"
local format = require "core:format"
local chestgui = require "core:chestgui"

local ADMIN = "arena.admin"
local MIN_PLAYERS = 2
local COUNTDOWN = 10   -- seconds before a round starts
local ROUND_TIME = 300 -- seconds before a round ends in a draw

-- Corners, spawn points and lobby, kept across restarts by mc.data.
mc.data.arena = mc.data.arena or {}
local config = mc.data.arena
config.spawns = config.spawns or {}

-- Where a player stands, as a plain table that can be saved.
local function here(player)
    local p = player.pos
    return { x = p.x, y = p.y, z = p.z, world = player.world.name }
end

local function teleport(player, point)
    player:teleport(point.x, point.y, point.z, point.world)
end

local region -- Region|nil, created by buildRegion() below

local function isReady()
    return region ~= nil and config.lobby ~= nil and #config.spawns > 0
end

local function count(t)
    local n = 0
    for _ in pairs(t) do n = n + 1 end
    return n
end

-- Game state. It lives only in memory: a reload starts from scratch.
local game = {
    phase = ref.new("waiting"), -- waiting -> countdown -> playing -> ending
    players = {},      -- uuid -> Player: everyone who joined
    alive = {},        -- uuid -> true: still fighting (playing phase only)
    kills = {},        -- uuid -> kills this round
    timer = ref.new(0), -- seconds left in the current phase
}

-- What the boss bar and the sidebars show. Each value is a ref, so they follow it without being rebuilt.
local playerCount = ref.new(0)
local aliveCount = ref.new(0)
local view = {} -- uuid -> { fighting, kills, wins, kit }: that player's refs

local function tell(text)
    for _, player in pairs(game.players) do
        player:sendMessage(text)
    end
end

-- ── Statistics ─────────────────────────────────────────────────────────────

local function stats(player)
    if not player.data.arenaStats then
        player.data.arenaStats = { wins = 0, kills = 0, deaths = 0, games = 0 }
    end
    return player.data.arenaStats
end

-- Wins of every player who ever won, for the leaderboard (offline players too).
mc.data.arenaWins = mc.data.arenaWins or {}
local wins = mc.data.arenaWins

local leaderboard -- Hologram|nil

local function updateLeaderboard()
    if not leaderboard then return end
    local rows = {}
    for _, entry in pairs(wins) do
        rows[#rows + 1] = entry
    end
    table.sort(rows, function(a, b) return a.wins > b.wins end)

    local lines = { "§6§lArena: top players" }
    for i = 1, math.min(5, #rows) do
        lines[#lines + 1] = string.format("§e%d. §f%s §7- %d", i, rows[i].name, rows[i].wins)
    end
    if #rows == 0 then
        lines[#lines + 1] = "§7no winners yet"
    end
    leaderboard.lines = lines
end

local function spawnLeaderboard()
    if leaderboard then leaderboard:destroy() end
    leaderboard = nil
    local point = config.leaderboard
    if not point then return end
    leaderboard = mc.world(point.world):spawnHologram(vec(point.x, point.y, point.z), "Arena")
    updateLeaderboard()
end

-- ── Inventory ──────────────────────────────────────────────────────────────

-- Player inventory slots (1-based): 1-36 main and hotbar, 37-40 armor, 41 offhand.
local LAST_SLOT = 41

-- Saves the player's items in player.data and empties the inventory.
local function stash(player)
    local saved = {}
    for slot = 1, LAST_SLOT do
        local item = player:getItem(slot)
        if item then
            saved[tostring(slot)] = item:serialise()
        end
    end
    player.data.arenaStash = saved
    player:clear()
end

local function restore(player)
    local saved = player.data.arenaStash
    if not saved then return end
    player:clear()
    for slot, json in pairs(saved) do
        player:setItem(tonumber(slot), mc.deserialise("item", json))
    end
    player.data.arenaStash = nil
end

-- ── Kits ───────────────────────────────────────────────────────────────────

local KITS = {
    {
        id = "warrior", name = "§cWarrior", icon = "minecraft:iron_sword",
        items = {
            { "minecraft:iron_sword", 1 }, { "minecraft:shield", 1 }, { "minecraft:cooked_beef", 8 },
        },
        chest = "minecraft:iron_chestplate",
    },
    {
        id = "archer", name = "§aArcher", icon = "minecraft:bow",
        items = {
            { "minecraft:bow", 1 }, { "minecraft:arrow", 32 },
            { "minecraft:stone_sword", 1 }, { "minecraft:cooked_beef", 8 },
        },
        chest = "minecraft:leather_chestplate",
    },
    {
        id = "tank", name = "§9Tank", icon = "minecraft:diamond_chestplate",
        items = {
            { "minecraft:wooden_sword", 1 }, { "minecraft:golden_apple", 2 },
        },
        chest = "minecraft:diamond_chestplate",
    },
}

local function findKit(id)
    for _, kit in ipairs(KITS) do
        if kit.id == id then return kit end
    end
    return KITS[1]
end

local function giveKit(player)
    local kit = findKit(player.data.arenaKit)
    for _, entry in ipairs(kit.items) do
        player:give(entry[1], entry[2])
    end
    player.chest = mc.createItem(kit.chest)
end

local kitMenu = chestgui.create(1, "Choose a kit")
for i, kit in ipairs(KITS) do
    local icon = mc.createItem(kit.icon, { name = kit.name, lore = { "§7Click to choose" } })
    kitMenu:set(1, i * 2 + 1, icon, function(player)
        player.data.arenaKit = kit.id
        if view[player.uuid] then view[player.uuid].kit:set(kit.name) end
        player:sendMessage("Kit: " .. kit.name)
        player:playSound("minecraft:ui.button.click")
        return false
    end)
end

-- ── Scoreboard and boss bar ────────────────────────────────────────────────

local bar = mc.createBossBar("Arena", "yellow", "progress")

bar.title = function()
    local phase = game.phase:get()
    if phase == "waiting" then
        return string.format("Waiting for players: %d/%d", playerCount:get(), MIN_PLAYERS)
    elseif phase == "countdown" then
        return string.format("Starting in %d s", game.timer:get())
    elseif phase == "playing" then
        local seconds = game.timer:get()
        return string.format("Alive: %d · %d:%02d", aliveCount:get(), math.floor(seconds / 60), seconds % 60)
    end
    return "Round over"
end

bar.progress = function()
    local phase = game.phase:get()
    if phase == "waiting" then
        return math.min(1, playerCount:get() / MIN_PLAYERS)
    elseif phase == "countdown" then
        return game.timer:get() / COUNTDOWN
    elseif phase == "playing" then
        return game.timer:get() / ROUND_TIME
    end
    return 1
end

-- Assigned once per player: the lines follow their refs from then on.
local function showUI(player)
    local mine = {
        fighting = ref.new(false),
        kills = ref.new(0),
        wins = ref.new(stats(player).wins),
        kit = ref.new(findKit(player.data.arenaKit).name),
    }
    view[player.uuid] = mine
    player.sidebar = {
        title = "§6§lArena",
        lines = {
            function() return mine.fighting:get() and "§aYou are fighting" or "§7You are watching" end,
            format.computed("Players: §e{}", { playerCount }),
            "",
            format.computed("Kills this round: §e{}", { mine.kills }),
            format.computed("Wins: §e{}", { mine.wins }),
            format.computed("Kit: {}", { mine.kit }),
        },
    }
end

local function hideUI(player)
    bar:removePlayer(player)
    view[player.uuid] = nil
    player.sidebar = nil
end

-- ── Rounds ─────────────────────────────────────────────────────────────────

local function finish(winner)
    game.phase:set("ending")

    if winner then
        stats(winner).wins = stats(winner).wins + 1
        wins[winner.uuid] = { name = winner.name, wins = stats(winner).wins }
        view[winner.uuid].wins:set(stats(winner).wins)
        updateLeaderboard()
        for _, player in pairs(game.players) do
            player:sendTitle("§6" .. winner.name, "wins the round!")
        end
    else
        tell("§eThe round ended in a draw.")
    end

    -- Celebrate for five seconds, then send everyone back to the lobby.
    mc.schedule(0, function()
        for _ = 1, 5 do
            if winner and game.alive[winner.uuid] then
                local pos = winner.pos + vec(0, 1, 0)
                winner.world:emit(particle("totem_of_undying"), pos, { count = 40, spread = 0.5 })
                winner.world:playSound("minecraft:entity.firework_rocket.launch", winner.pos)
            end
            async.sleep(20)
        end
        for uuid in pairs(game.alive) do
            local player = game.players[uuid]
            view[uuid].fighting:set(false)
            restore(player)
            teleport(player, config.lobby)
        end
        game.alive = {}
        aliveCount:set(0)
        game.phase:set("waiting")

        -- Tell other scripts, now that the winner has their own items back.
        if winner and game.players[winner.uuid] then
            mc.emit("arena:win", winner, game.kills[winner.uuid] or 0)
        end
    end)
end

local function checkWinner()
    if game.phase:get() ~= "playing" then return end
    local left = count(game.alive)
    if left == 1 then
        finish(game.players[next(game.alive)])
    elseif left == 0 then
        finish(nil)
    end
end

local function eliminate(player, killer)
    game.alive[player.uuid] = nil
    aliveCount:set(count(game.alive))
    view[player.uuid].fighting:set(false)
    stats(player).deaths = stats(player).deaths + 1
    restore(player)
    teleport(player, config.lobby)

    if killer and game.alive[killer.uuid] then
        game.kills[killer.uuid] = (game.kills[killer.uuid] or 0) + 1
        view[killer.uuid].kills:inc()
        stats(killer).kills = stats(killer).kills + 1
        tell("§c" .. player.name .. " §7was eliminated by §a" .. killer.name)
    else
        tell("§c" .. player.name .. " §7was eliminated")
    end
    checkWinner()
end

local function startRound()
    if not isReady() then
        game.phase:set("waiting")
        tell("§cThe arena setup is incomplete, the round cannot start.")
        return
    end
    game.phase:set("playing")
    game.timer:set(ROUND_TIME)
    game.alive = {}
    game.kills = {}

    local i = 0
    for uuid, player in pairs(game.players) do
        i = i + 1
        local spawn = config.spawns[(i - 1) % #config.spawns + 1]
        game.alive[uuid] = true
        view[uuid].fighting:set(true)
        view[uuid].kills:set(0)
        stash(player)
        giveKit(player)
        player.health = player.maxHealth
        player.food = 20
        teleport(player, spawn)
        stats(player).games = stats(player).games + 1
    end
    aliveCount:set(count(game.alive))
    tell("§aFight!")
end

-- Runs once per second and moves the game from phase to phase.
local function tick()
    if game.phase:get() == "waiting" then
        if count(game.players) >= MIN_PLAYERS then
            game.phase:set("countdown")
            game.timer:set(COUNTDOWN)
        end
    elseif game.phase:get() == "countdown" then
        if count(game.players) < MIN_PLAYERS then
            game.phase:set("waiting")
            tell("§eNot enough players, the countdown stopped.")
        else
            game.timer:dec()
            if game.timer:get() <= 0 then
                startRound()
            elseif game.timer:get() <= 3 then
                tell("§e" .. game.timer:get() .. "...")
            end
        end
    elseif game.phase:get() == "playing" then
        game.timer:dec()
        if game.timer:get() <= 0 then finish(nil) end
    end
end

mc.scheduleRepeating(20, 20, tick)

-- ── Joining and leaving ────────────────────────────────────────────────────

local function join(player)
    if not isReady() then
        player:sendMessage("§cThe arena is not set up yet.")
    elseif game.players[player.uuid] then
        player:sendMessage("§eYou have already joined.")
    elseif game.phase:get() == "playing" or game.phase:get() == "ending" then
        player:sendMessage("§eA round is in progress, try again in a moment.")
    else
        game.players[player.uuid] = player
        bar:addPlayer(player)
        teleport(player, config.lobby)
        tell("§a" .. player.name .. " §7joined the arena (" .. count(game.players) .. ")")
        playerCount:set(count(game.players))
        showUI(player)
    end
end

local function leave(player)
    local uuid = player.uuid
    if not game.players[uuid] then return end
    if game.alive[uuid] then
        eliminate(player, nil)
    end
    game.players[uuid] = nil
    playerCount:set(count(game.players))
    game.kills[uuid] = nil
    hideUI(player)
    player:sendMessage("§7You left the arena.")
end

mc.on("player.leave", function(e)
    leave(e.player)
end)

-- Came back after a crash in the middle of a round: return their items.
mc.on("player.join", function(e)
    if e.player.data.arenaStash then
        restore(e.player)
        if config.lobby then teleport(e.player, config.lobby) end
        e.player:sendMessage("§eYour items from the last arena round were returned.")
    end
end)

-- Before a reload the game state is thrown away: put everyone back first.
mc.on("uninit", function()
    for uuid, player in pairs(game.players) do
        if game.alive[uuid] then
            restore(player)
            teleport(player, config.lobby)
        end
        player.sidebar = nil
        player:sendMessage("§eThe arena was reloaded, join again with /arena join.")
    end
end)

-- ── Fights ─────────────────────────────────────────────────────────────────

-- A fatal hit knocks the player out of the round instead of killing them.
mc.on("entity.death", function(e)
    local player = e.player
    if not player or not game.alive[player.uuid] then return end
    e:cancel()
    player.health = player.maxHealth
    player.fireTicks = 0
    if game.phase:get() == "playing" then
        eliminate(player, e.attacker and game.players[e.attacker.uuid])
    end
end, { priority = "high" })

-- No friendly hits before the round starts.
mc.on("player.attack", function(e)
    if game.players[e.player.uuid] and not game.alive[e.player.uuid] then
        e:cancel()
    end
end)

-- ── The arena region ───────────────────────────────────────────────────────

local function isProtected(player, pos)
    return region ~= nil and region:contains(pos) and not player:hasPermission(ADMIN)
end

mc.on("block.break", function(e)
    if isProtected(e.player, e.pos) then e:cancel() end
end, { priority = "high" })

mc.on("block.place", function(e)
    if isProtected(e.player, e.pos) then e:cancel() end
end, { priority = "high" })

local function buildRegion()
    if region then region:destroy() end
    region = nil
    local a, b = config.pos1, config.pos2
    if not (a and b) then return end

    -- A region is a box from its min corner up to (but not including) its max
    -- corner, so +1 makes the max block part of it.
    region = mc.world(a.world):createRegion(
        vec(math.min(a.x, b.x), math.min(a.y, b.y), math.min(a.z, b.z)),
        vec(math.max(a.x, b.x) + 1, math.max(a.y, b.y) + 1, math.max(a.z, b.z) + 1)
    )

    -- Walking (or being knocked) out of the arena counts as losing.
    region:on("leave", function(e)
        if e.player and game.phase:get() == "playing" and game.alive[e.player.uuid] then
            e.player:sendMessage("§cYou left the arena!")
            eliminate(e.player, nil)
        end
    end)

    -- Nobody else walks in during a round.
    region:on("enter", function(e)
        local player = e.player
        if player and game.phase:get() == "playing" and not game.alive[player.uuid]
            and not player:hasPermission(ADMIN) then
            teleport(player, config.lobby)
            player:sendMessage("§eA round is in progress.")
        end
    end)
end

buildRegion()
spawnLeaderboard()

-- ── Commands ───────────────────────────────────────────────────────────────

local function corner(ctx, key)
    local pos = ctx.player.pos
    config[key] = {
        x = math.floor(pos.x), y = math.floor(pos.y), z = math.floor(pos.z),
        world = ctx.player.world.name,
    }
    buildRegion()
    local ready = region and ", the arena region is ready." or "."
    ctx.player:sendMessage("Corner " .. key .. " set" .. ready)
end

local arena = register { "arena" }

arena:sub { "pos1", permission = ADMIN, run = function(ctx) corner(ctx, "pos1") end }
arena:sub { "pos2", permission = ADMIN, run = function(ctx) corner(ctx, "pos2") end }

arena:sub { "addspawn", permission = ADMIN, run = function(ctx)
    local spawns = config.spawns
    spawns[#spawns + 1] = here(ctx.player)
    ctx.player:sendMessage("Spawn point #" .. #spawns .. " added.")
end }

arena:sub { "clearspawns", permission = ADMIN, run = function(ctx)
    config.spawns = {}
    ctx.player:sendMessage("All spawn points removed.")
end }

arena:sub { "setlobby", permission = ADMIN, run = function(ctx)
    config.lobby = here(ctx.player)
    ctx.player:sendMessage("Lobby set.")
end }

arena:sub { "setleaderboard", permission = ADMIN, run = function(ctx)
    config.leaderboard = here(ctx.player)
    spawnLeaderboard()
    ctx.player:sendMessage("Leaderboard placed.")
end }

arena:sub { "join", run = function(ctx) join(ctx.player) end }
arena:sub { "leave", run = function(ctx) leave(ctx.player) end }
arena:sub { "kit", run = function(ctx) kitMenu:open(ctx.player) end }

arena:sub { "stats [<target:player>]", run = function(ctx)
    local player = ctx.args.target or ctx.player
    local s = stats(player)
    ctx.player:sendMessage(string.format(
        "§6%s§7: %d wins, %d kills, %d deaths in %d games",
        player.name, s.wins, s.kills, s.deaths, s.games))
end }
