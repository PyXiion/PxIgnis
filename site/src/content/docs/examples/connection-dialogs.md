---
title: Connection Dialogs
description: Use pre-join dialogs for applications, join challenges, character creation, staff mode, invites, and season resets.
---

Use [`player.connect`](/reference/events#event-reference) to ask for a decision before a player enters the world.
To try an example, save it as `config/ignis/join.lua`, run `/ignis reload`, and reconnect.

To combine examples, choose the first dialog in one handler and open the next one from a button callback.

## Whitelist applications

Let players apply from the connection screen and approve them while they’re offline. Disable the vanilla whitelist
so applicants can reach the form. Minecraft checks that list before `player.connect` runs. Use online mode to tie
approvals to authenticated accounts.

```lua
local dialog = require "core:dialog"

mc.data.applications = mc.data.applications or {}
local applications = mc.data.applications

mc.on("player.connect", function(e)
    local conn = e.connection
    local entry = applications[conn.uuid]
    if entry and entry.approved then return end
    if entry then
        e:cancel("Your application is awaiting review.")
        return
    end

    dialog.show(conn, {
        title = "Apply to join",
        inputs = { dialog.text("intro", "Tell us about yourself", { max = 200, lines = 3 }) },
        buttons = {
            dialog.button("Submit", function(conn, values)
                applications[conn.uuid] = { name = conn.name, intro = values.intro }
                conn:kick("Application submitted. Reconnect after approval.")
            end),
        },
    })
end)

local review = register {
    "applications",
    permission = "px.applications.review",
}

review:sub {
    "pending",
    anySource = true,
    run = function(ctx)
        for uuid, entry in pairs(applications) do
            if not entry.approved then
                ctx:reply(entry.name .. " (" .. uuid .. "): " .. entry.intro)
            end
        end
    end,
}

local function suggestApplicants(ctx)
    local prefix = ctx.typed:lower()
    local matches = {}
    for uuid, entry in pairs(applications) do
        if not entry.approved and
            (uuid:sub(1, #prefix) == prefix or entry.name:lower():sub(1, #prefix) == prefix) then
            matches[#matches + 1] = uuid
        end
    end
    table.sort(matches)
    return matches
end

review:sub {
    "approve <applicant:uuid>",
    anySource = true,
    suggest = { applicant = suggestApplicants },
    run = function(ctx)
        local entry = applications[ctx.args.applicant]
        if not entry then ctx:fail("Application not found.") end
        entry.approved = true
        ctx:reply("Approved " .. entry.name)
    end,
}
-- An approved applicant reconnects and enters the world without seeing the form.
```

Run `applications pending` from the server console or `/applications pending` as an operator. Use Tab after
`/applications approve` to complete a pending UUID. Start typing the applicant's name or UUID to narrow the list.
Staff can review and approve while the applicant is offline.

For UUID-only completion, pass a list or a `Ref` of UUIDs as the suggestion source. PxIgnis filters those sources
by the typed prefix automatically. This example uses a function to match player names as well as UUIDs.
See [command suggestions](/reference/commands-api#suggestions).

## CAPTCHA-style join challenge

Show a fresh arithmetic question each time someone connects. This is a lightweight interaction check that automated
clients can solve.

```lua
local dialog = require "core:dialog"
local format = require "core:format"
local question = format("What is {a} + {b}?")

mc.on("player.connect", function(e)
    local a, b = math.random(2, 9), math.random(2, 9)

    dialog.show(e.connection, {
        title = "Quick join check",
        body = { question({ a = a, b = b }) },
        inputs = { dialog.text("answer", "Answer", { max = 2 }) },
        buttons = {
            dialog.button("Check", function(conn, values)
                if tonumber(values.answer) ~= a + b then
                    conn:kick("Incorrect answer. Reconnect to try another question.")
                end
            end),
        },
    })
end)
-- A correct answer continues into the world.
```

## First-join RPG race selection

Store the chosen race before world entry. Give the player their starter item in `player.join`, when the inventory is
available.

```lua
local dialog = require "core:dialog"

local races = {
    { "dwarf", "Dwarf — stone pickaxe" },
    { "elf", "Elf — bow" },
    { "human", "Human — shield" },
}
local starterItems = {
    dwarf = "minecraft:stone_pickaxe",
    elf = "minecraft:bow",
    human = "minecraft:shield",
}

mc.on("player.connect", function(e)
    local conn = e.connection
    if conn.data.race then return end

    dialog.show(conn, {
        title = "Choose your race",
        inputs = { dialog.option("race", "Race", races) },
        buttons = {
            dialog.button("Confirm", function(conn, values)
                conn.data.race = values.race
            end),
        },
    })
end)

mc.on("player.join", function(e)
    local player = e.player
    local race = player.data.race
    if not race or player.data.raceKitGranted then return end

    player:give(starterItems[race])
    player.data.raceKitGranted = true
end)
-- The player keeps their race and receives the starter item once.
```

## Staff mode

Let moderators choose between playing in Survival and watching in Spectator each time they join. Put their account UUIDs
in `moderators` and run the server in online mode. Other players join without a prompt.

```lua
local dialog = require "core:dialog"

local moderators = { ["12345678-1234-4234-8234-123456789abc"] = true }
local selectedMode = {}

mc.on("player.connect", function(e)
    local conn = e.connection
    if not moderators[conn.uuid] then return end
    selectedMode[conn.uuid] = nil

    dialog.show(conn, {
        title = "Join as staff?",
        buttons = {
            dialog.button("Play", function(conn)
                selectedMode[conn.uuid] = "survival"
            end),
            dialog.button("Spectate", function(conn)
                selectedMode[conn.uuid] = "spectator"
            end),
        },
    })
end)

mc.on("player.join", function(e)
    local player = e.player
    local mode = selectedMode[player.uuid]
    selectedMode[player.uuid] = nil
    if mode then player.gamemode = mode end
end)
-- Moderators select their game mode on each connection.
```

## One-use invites

Give each invitee a long, random code of up to 64 ASCII characters. Run `issuejoininvite <code>` in the server console
to issue it. Keep online mode enabled and the vanilla whitelist disabled so invitees can reach the prompt.

The first account to redeem a code can rejoin without entering it again.

```lua
local dialog = require "core:dialog"

mc.data.joinInvites = mc.data.joinInvites or {}
local invites = mc.data.joinInvites

register {
    "issuejoininvite <code:word>",
    permission = "px.invites.issue",
    anySource = true,
    run = function(ctx)
        local code = ctx.args.code
        if #code > 64 then ctx:fail("Use a code of at most 64 characters.") end
        local key = "invite:" .. code
        if invites[key] then ctx:fail("This code already exists.") end
        invites[key] = true
        ctx:reply("Invite issued.")
    end,
}

mc.on("player.connect", function(e)
    for _, redeemedBy in pairs(invites) do
        if redeemedBy == e.connection.uuid then return end
    end

    dialog.show(e.connection, {
        title = "Redeem an invite",
        inputs = { dialog.text("code", "Invite code", { max = 64 }) },
        buttons = {
            dialog.button("Join", function(conn, values)
                local key = "invite:" .. values.code
                if invites[key] ~= true then
                    conn:kick("This invite is invalid or has already been used.")
                    return
                end
                invites[key] = conn.uuid
            end),
        },
    })
end)
-- Redeeming admits this account on future connections and consumes the code.
```

## Choose a town after a world reset

After a world reset, let players choose where to start. Set `arrivals` to safe coordinates in the replacement overworld.
Keep PxIgnis storage across resets and increase `season` each time. Players choose a town once per season and keep their
saved position on later joins.

```lua
local dialog = require "core:dialog"

local season = 2
local townChoices = { { "harbor", "Harbor" }, { "ridge", "Ridge" } }
local arrivals = { harbor = { 32, 66, 16 }, ridge = { -92, 75, 40 } }

mc.on("player.connect", function(e)
    local arrival = e.connection.data.seasonArrival
    if arrival and arrival.season == season then return end

    dialog.show(e.connection, {
        title = "Choose a starting town",
        inputs = { dialog.option("town", "Town", townChoices) },
        buttons = {
            dialog.button("Set out", function(conn, values)
                conn.data.seasonArrival = { season = season, town = values.town }
            end),
        },
    })
end)

mc.on("player.join", function(e)
    local player = e.player
    local arrival = player.data.seasonArrival
    if not arrival or arrival.season ~= season or arrival.placed then return end

    local pos = arrivals[arrival.town]
    player:teleport(pos[1], pos[2], pos[3], "minecraft:overworld")
    arrival.placed = true
end)
-- Subsequent joins keep the player's normal saved position.
```

## More ideas

- **Rules by revision.** Save the revision a player accepts and show the rules when it differs from the server's current revision.
- **Language selection.** Offer the client's `connection.locale` as a starting choice and save the player's preferred language.
- **Faction invites.** Show a dialogue only when the UUID has a pending invite, then save the choice before `player.join` builds the player's faction UI.
